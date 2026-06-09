# Feature Spec: Signal Placement ("+" to place an automatic signal)

**Branch**: `feat/signal-placement`
**Created**: 2026-06-09
**Status**: In progress
**Scope**: `app/` (`PlayerActionReducer`, `GameViewModel`, `GameLoop`) + `composeApp/` (placement
affordance + tap handling). No `domain/` changes — the signal-cycling machinery already exists.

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
emits it via its `feedbackLogger` whenever the outcome carries an `UpgradePurchased` feedback (reason
= `upgradeName`, newTotal = post-deduction `inventory.currency`). `StderrGameLogger` renders it as a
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

On merge: the `PlayerAction.UpgradeSignalTier` validation is already specified in
`core_architecture.md`; only confirm the `ActionOutcome` feedback seam is reflected in
`specs/components/game-loop.md`. Delete this spec after graduation.
