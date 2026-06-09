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

---

## § 2 — Placement affordance (`composeApp`)

`SignalPlacementLayer` draws a "+" disc at the top-right corner of every **manual, controllable**
(X/T) intersection. `signalPlusMarkerCenter()` and `showsSignalPlus()` are shared by the layer and
the `GameScreen` tap hit-test so both agree on marker geometry.

`GameScreen` tap order:
1. If the tap lands within `SIGNAL_PLUS_HIT_RADIUS_TILES` of a "+" marker →
   `dispatch(UpgradeSignalTier(id, FIXED_TIME))` and consume the tap.
2. Otherwise, the existing manual phase-advance behaviour on the tapped tile (unchanged).

After conversion the intersection is no longer `ManualControl`, so its "+" disappears and tapping it
does nothing (parameter-editing UI is future work). Roundabouts/dead-ends never show a "+"
(`isControllableIntersection()` is false).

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
