# Feature Spec: Signal Placement ("+" to place an automatic signal)

**Branch**: `feat/signal-placement`
**Created**: 2026-06-09
**Status**: In progress
**Scope**: `domain/` (`VehicleMovementEngine`, `SimulationEngine`) + `app/` (`PlayerActionReducer`,
`GameViewModel`, `GameLoop`) + `composeApp/` (placement affordance + tap handling).

> Scope expanded from original: `domain/` changes are required by the architectural fix in § 0.

> Builds on `feat/basic-economy` (income via `baseTripReward`), so paid upgrades are actually
> affordable. Merge order: economy first, then this branch.

---

## Context

The signal-control domain (`SignalTier`, `SplitProvider`, `PhaseScheduler`, `IntersectionControl`)
is already implemented and graduated (`core_architecture.md` → "Signal Control"). A `FixedTime`
intersection already cycles its phases automatically every tick from
`IntersectionControl.cycleLength` and the tier's split. What was missing is the player-facing way to
*place* such an automatic signal: every intersection starts in `ManualControl` and there was no
action to convert it.

This feature adds the "+" affordance and wires `PlayerAction.UpgradeSignalTier` (previously a
`NotImplementedError`) so clicking it converts a manual intersection into an automatic
(`FixedTime`) one, paying the tier cost.

"cycleLength" and "split" are **not** new concepts: `cycleLength` lives in `IntersectionControl`
(default `BalanceConfig.defaultCycleLengthTicks`); split is the tier's `playerSplit` (empty = equal
share per phase). A future feature exposes both for editing; this branch only places the signal with
defaults.

---

## § 0 — Architectural fix: trip-arrival feedback (FeedbackGameLogger removal)

### Flaw

`FeedbackGameLogger` is an `app`-layer decorator of the `domain` `GameLogger` interface. It
intercepts `GameLogEvent.DestinationReached` and `GameLogEvent.CurrencyEarned` emitted by
`VehicleMovementEngineImpl.parkArrivals()` and pairs them into `UserFeedback.TripReward`, which it
pushes to a mutable `sink` lambda wired by `GameViewModel`.

This is an architectural violation on two counts:

1. **GameLogger is diagnostic-only**. The project invariant is that no game logic may depend on
   `VehicleMovementEngineImpl` emitting correct `GameLogEvent`s in the right order. Using the
   logger as a feedback side-channel breaks that invariant silently — no type enforces it.
2. **Race condition in `pendingBuilding`**. `FeedbackGameLogger` maps `VehicleId → BuildingId`
   across two separate `log()` calls. Nothing guarantees that the `CurrencyEarned` event paired
   with a given `pendingBuilding` entry belongs to that vehicle's arrival rather than an unrelated
   subsequent event. In the current sequential loop the pairing happens to hold, but any future
   batching or reordering of log calls silently produces wrong popups or drops rewards.

### Solution: richer result types (Option 1)

`parkArrivals` already computes every arrival. The fix is to surface what it computed through the
return chain rather than leaking it through a diagnostic side-channel.

**New domain types** (added to `domain/src/commonMain/kotlin/syncro/domain/simulation/`):

```kotlin
data class TripArrival(val vehicleId: VehicleId, val buildingId: BuildingId, val reward: Float)

data class VehicleMovementResult(val state: SessionState, val arrivals: List<TripArrival>)

data class SimulationResult(val state: SessionState, val arrivals: List<TripArrival>)
```

**Interface changes**:

- `VehicleMovementEngine.tick(…): SessionState` → returns `VehicleMovementResult`
- `SimulationEngine.tick(current: SessionState): SessionState` → returns `SimulationResult`

`SimulationResult.arrivals` is the pass-through of `VehicleMovementResult.arrivals`; future
simulation events that need to surface feedback can be appended here.

**`VehicleMovementEngineImpl`**: `parkArrivals()` accumulates `TripArrival` objects and returns
them alongside the updated `SessionState`; `tick()` wraps both in `VehicleMovementResult`. The
`GameLogger` constructor parameter is removed — the impl becomes side-effect free. The two
`logger.log()` calls in `parkArrivals` (`DestinationReached`, `CurrencyEarned`) move to
`SimulationEngineImpl`, which already holds a `GameLogger` and can log them diagnostically after
receiving the `VehicleMovementResult`.

**`SimulationEngineImpl`**: receives `VehicleMovementResult` from `movementEngine.tick()`, logs
arrivals diagnostically, and returns `SimulationResult(state, arrivals)` from its own `tick()`.

**`GameLoop`**: after `val result = engine.tick(session)`, maps each `TripArrival` to
`UserFeedback.TripReward(it.buildingId, it.reward)` and emits via a new
`GameViewModel.emitFeedback(f: UserFeedback)` method before calling `onTick()`.

**`GameViewModel`**: add `fun emitFeedback(f: UserFeedback) { _feedback.tryEmit(f) }`. Remove the
`feedbackLogger: FeedbackGameLogger?` constructor parameter and the `init { feedbackLogger?.sink =
… }` block. For spend logging, replace `feedbackLogger` with a plain injected `GameLogger` used
only in `dispatch()` when the outcome carries `UpgradePurchased`.

**Delete** `FeedbackGameLogger.kt` entirely.

### Implementation plan

Ordered — each step must compile and not break existing tests before moving to the next.

1. **Add domain types** — `TripArrival`, `VehicleMovementResult`, `SimulationResult` to
   `domain/.../simulation/`. No interface changes yet; just data classes.

2. **Change `VehicleMovementEngine.tick()`** signature to return `VehicleMovementResult`. Update
   `VehicleMovementEngineImpl`:
   - `parkArrivals()` accumulates `TripArrival` list; returns `Pair<SessionState, List<TripArrival>>`
     internally.
   - `tick()` wraps in `VehicleMovementResult` and removes `GameLogger` constructor arg.
   - Update `VehicleMovementEngineTest` — all call sites now unwrap `.state` or pattern-match
     `VehicleMovementResult`.

3. **Change `SimulationEngine.tick()`** signature to return `SimulationResult`. Update
   `SimulationEngineImpl.tick()`:
   - Receives `VehicleMovementResult`; logs arrivals diagnostically (`DestinationReached` +
     `CurrencyEarned` via existing `logger`).
   - Returns `SimulationResult(state, arrivals)`.
   - Update `SimulationEngineImplTest` and any `SimulationEngine` stub/fake that exists.

4. **Update `GameLoop`** — unwrap `SimulationResult`; emit per-arrival feedback before `onTick()`:
   ```kotlin
   val result = engine.tick(session)
   session = result.state
   result.arrivals.forEach { viewModel.emitFeedback(UserFeedback.TripReward(it.buildingId, it.reward)) }
   viewModel.onTick(session, currentTickNs, tickIntervalNs)
   ```

5. **Update `GameViewModel`**:
   - Add `fun emitFeedback(f: UserFeedback) { _feedback.tryEmit(f) }`.
   - Replace `feedbackLogger: FeedbackGameLogger?` with `private val logger: GameLogger` (plain,
     injected for spend diagnostics only).
   - Remove `init { feedbackLogger?.sink = … }` block.
   - In `dispatch()`, replace `feedbackLogger?.log(CurrencySpent(…))` with `logger.log(CurrencySpent(…))`.

6. **Delete `FeedbackGameLogger.kt`**. Update composition roots (`Main.kt`, `MainActivity.kt`) —
   remove `FeedbackGameLogger` construction; pass `StderrGameLogger` directly to `GameViewModel`
   as the plain `GameLogger`.

7. **Update `GameViewModelTest`** and any test that constructed `FeedbackGameLogger` or relied on
   its `sink` mechanism.

### Additional test specifications

`domain/.../simulation/VehicleMovementEngineTest`:
- Tick with one arriving vehicle → `result.arrivals` contains exactly one `TripArrival` with
  correct `buildingId` and `reward` proportional to `baseTripReward * efficiency`.
- Tick with no arrivals → `result.arrivals` is empty.
- Tick where two vehicles arrive simultaneously → both appear in `result.arrivals`.

`app/.../game/SimulationEngineImplTest`:
- `tick()` result carries `arrivals` from the movement engine pass-through.

`app/.../game/GameViewModelTest`:
- After `GameLoop` emits a `TripArrival`, the `feedback` flow carries the corresponding
  `UserFeedback.TripReward` (use a fake `SimulationEngine` that returns a non-empty `arrivals`
  list).

---

## § 1 — `PlayerActionReducer.UpgradeSignalTier`

`applyPlayerAction` now returns `ActionOutcome(state, feedback)` instead of bare `SessionState`, so
business-rule violations can surface a one-shot `UserFeedback`. Both call sites updated:
`GameViewModel.dispatch()` emits `outcome.feedback` (once, optimistically); `GameLoop` reads
`outcome.state` and ignores feedback (no double emission).

`UpgradeSignalTier(intersectionId, targetTier)` follows the `core_architecture.md` precondition
table:

- Target must be exactly one step up the ladder
  (`ManualControl → FIXED_TIME → INDUCTIVE_LOOP → CAMERA`); otherwise unchanged + `ValidationError`.
- `inventory.currency >= tierCost`; otherwise unchanged + `ValidationError`.
- On success: set `signalTier` (FIXED_TIME → `FixedTime()` equal split), deduct cost, emit
  `UpgradePurchased`. `cycleLength` is preserved; `signalOutput`/`phaseSchedulerState` are recomputed
  by the next engine tick.

Costs: `costFixedTimeSignal` / `costInductiveLoop` / `costTrafficCamera`.

**Spend logging**: a successful purchase is mirrored onto the diagnostic log, symmetric to the
domain's `CurrencyEarned` for trip rewards. New domain event `GameLogEvent.CurrencySpent(reason:
String, amount: Int, newTotal: Float)`. The reducer stays pure (no logger), so `GameViewModel.dispatch()`
emits it via its injected plain `GameLogger` (see § 0 — the `FeedbackGameLogger` is replaced with
a plain `GameLogger`) whenever the outcome carries an `UpgradePurchased` feedback (reason =
`upgradeName`, newTotal = post-deduction `inventory.currency`). `StderrGameLogger` renders it as a
red `SPEND` line. Adding the variant forces the new branch via the logger's exhaustive `when`.

---

## § 2 — Tier marker (`composeApp`)

`SignalPlacementLayer` draws a disc at the top-right corner of every **controllable** (X/T)
intersection. The disc shows the glyph of the intersection's **current** tier — what it *is*, not
what it could become: the tap (ManualControl) / clock (FixedTime) / inductive-loop / camera icons
translated from the SignalTiers SVG set (`SignalTierIcons.kt`, `drawTierMarker`). The marker is
present at every tier, including `TrafficCamera`; there it simply stops being holdable. (No rim — an
earlier red border was removed.)

The marker is **hold-to-upgrade**, not tap:
- Pressing an affordable marker starts a fill animation (`HOLD_TO_UPGRADE_MS`, bottom-up liquid
  sweep). Holding until the fill completes → `dispatch(UpgradeSignalTier(id, nextTier))`, which the
  reducer charges and validates. Releasing early — or dragging past touch slop — cancels with no
  charge.
- Upgrading is a **night-only** activity: a marker is holdable only while `time.phase == NIGHT`
  **and** its next tier is affordable. At any other time — all through the day, or at night before
  the player can pay — it is drawn **greyed and ignores presses** (`signalPlusEnabled()` is false) and
  the press falls through to the city canvas. The marker stays visible (just greyed) during the day.

`SignalPlacementLayer` is **purely visual** (no `pointerInput`): it renders the markers from the
snapshot plus the `heldMarker` / `holdProgress` it is handed. All gesture handling stays in
`GameScreen`, which owns the input — overlays must not add competing `pointerInput`s (an earlier
attempt to put the hold handler in the overlay broke phase-advance taps, because two sibling layout
nodes then fought over the same press).

`GameScreen` resolves both intersection gestures in **one** `awaitEachGesture` detector (so hold and
tap never compete for the `down`, which `detectTapGestures` consumes eagerly): on `down` it hit-tests
the press via `signalMarkerAt()`; a hit on an affordable marker runs the hold-to-upgrade fill
(consuming the press), and anything else is a `waitForUpOrCancellation()` tap that advances a manual
intersection's phase. The down is left unconsumed in the tap path so the separate
`detectTransformGestures` can still take over for pan/zoom on movement. The fill animation and
`heldMarker`/`holdProgress` state live in the `GameScreen` composable; on completion it dispatches
`UpgradeSignalTier(id, nextTier)`.

`nextSignalTier()` mirrors the reducer's private ladder so the UI knows the target tier and cost.
Roundabouts/dead-ends never show a marker (`isControllableIntersection()` is false).

---

## § 3 — Wallet HUD

The wallet balance moves to the **top-right** (`Alignment.TopEnd`); the clock and the night-only
skip control stay top-left. The balance (`§` + figure) is rendered in `HudPalette.MoneyGreen` — the
same green as the `+§reward` trip popups, now a shared palette token referenced by both `Wallet` and
`MoneyPopupLayer` instead of a layer-private colour.

---

## Test Specifications

`app/.../game/PlayerActionReducerTest.kt`:
- FIXED_TIME upgrade with sufficient currency → tier becomes `FixedTime`, cost deducted,
  `UpgradePurchased` feedback.
- Insufficient currency → state unchanged (same reference) + `ValidationError`.
- Skipping levels (Manual → CAMERA) → unchanged + `ValidationError`.
- `AdvancePhase` produces no feedback and still rotates the phase.

---

## Out of Scope

- Editing `cycleLength` / split via UI (the `SetCycleLength` / split sliders).
- Upgrading beyond FixedTime from the UI (the action supports the full ladder; only "+" → FIXED_TIME
  is exposed).
- Recording the upgrade in `UpgradeInventory.intersectionUpgrades` (tier order is validated directly
  from `IntersectionControl.signalTier`).
- Any economy HUD / wallet display.

---

## Graduation notes

On merge:
- `PlayerAction.UpgradeSignalTier` validation is already in `core_architecture.md` — no change
  needed there.
- Promote the updated `VehicleMovementEngine` and `SimulationEngine` interface signatures
  (`VehicleMovementResult`, `SimulationResult`, `TripArrival`) into `core_architecture.md` under
  their respective contract entries.
- Confirm the `ActionOutcome` feedback seam and the new `GameViewModel.emitFeedback()` method are
  reflected in `specs/components/game-loop.md`.
- Delete this spec after graduation.
