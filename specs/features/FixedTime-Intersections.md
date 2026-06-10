# Feature: FixedTime cycle-length control

Delta against `core_architecture.md`. Branch: `FixedTime-Intersections`.

## Goal

Let the player tune the **cycle length** of an automatic-tier intersection in-place, with the same
"tap an affordance on the intersection → action dispatched" feel as advancing a manual intersection's
phase. The affordance is a small clock badge sitting beside the intersection's tier marker.

## Decisions

1. **Affordance scope** — the cycle clock shows for every **non-`ManualControl`** tier
   (`FixedTime`, `InductiveLoop`, `TrafficCamera`), not only `FixedTime`. All three drive
   `PhaseScheduler` from `IntersectionControl.cycleLength` (see `SplitProviderImpl`), so the control is
   meaningful at each. `ManualControl` has no cycle, so no clock is shown. The request named FixedTime;
   this is the consistent superset.
2. **Editor model** — tapping the clock opens a modal `Slider` card (Material3) at the bottom of the
   screen. Dragging dispatches `PlayerAction.SetCycleLength` continuously (optimistic update is enough
   for live feedback); tapping the scrim outside the card dismisses it. No confirm/cancel step — this
   mirrors `AdvancePhase`, which is a direct config change with no feedback event.
3. **Availability** — editable any time of day (unlike the tier-upgrade hold marker, which is
   night-and-affordability gated). Cycle length is configuration, not a purchase.
4. **Bounds** — `BalanceConfig.minCycleLengthTicks = 20`, `maxCycleLengthTicks = 120`. The reducer
   clamps; the slider's range and step count derive from these two constants.

## Contract delta

`PlayerAction.SetCycleLength` was added to the stable `PlayerAction` contract in
`core_architecture.md` (listing + validation table) — see there; not duplicated here.

Reducer: `applySetCycleLength` updates `intersectionControl[id].cycleLength`; no-op on `ManualControl`
or when the clamped value is unchanged. `PhaseSchedulerState` is left untouched — the scale-independent
`cyclePhase` model means `PhaseScheduler` picks up the new length on its next tick with no remapping.

## UI seams (composeApp)

- `CycleLengthLayer.kt` — `cycleClockMarkerCenter`, `showsCycleClock`, `cycleClockMarkerAt` (precise
  circular hit-test; the clock sits at a sub-tile offset below the tile's top-right corner, so
  tile-flooring would misattribute the tap), plus the `CycleLengthLayer` draw layer and the
  `CycleLengthEditor` slider overlay.
- `SignalTierIcons.kt::drawCycleClockMarker` — small teal disc + reused clock glyph; brighter while its
  editor is open.
- `GameScreen.kt` — `cycleEditorTarget` state; the tap branch checks `cycleClockMarkerAt` before the
  manual-phase-advance path.

## Test specification

Covered in `PlayerActionReducerTest`:
- `setCycleLengthUpdatesControlWithoutFeedback` — value applied, no feedback.
- `setCycleLengthClampsToConfiguredBounds` — over/under clamp to max/min.
- `setCycleLengthOnManualIntersectionIsNoOp` — `ManualControl` state unchanged, no feedback.

## Graduation checklist

- [ ] Promote nothing further — `SetCycleLength` is already in `core_architecture.md`.
- [ ] Delete this file on merge to `main`.
