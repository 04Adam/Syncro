# Feature: FixedTime cycle-length control

Branch: `FixedTime-Intersections`

## Goal

Let the player read and adjust the cycle length of a **FixedTime** intersection directly on the
map: a small clock affordance is drawn over every FixedTime intersection, and tapping it opens a
floating bubble with a slider. The slider edits the intersection's `cycleLength`; its label shows
the resulting real-time cycle duration in seconds.

This implements the `PlayerAction.SetCycleLength(intersectionId)` control that the `traffic-lights`
feature spec deferred ("standalone" cycle-length slider — see that spec's *Player controls* table).

## Delta from current state

### domain

- **`PlayerAction.SetCycleLength(intersectionId, newCycleLengthTicks)`** — new additive case.
  Additive only; no existing call-site changes.
- **`BalanceConfig`** — two new tuning fields:
  - `minCycleLengthTicks: Int = 20`
  - `maxCycleLengthTicks: Int = 120`
  At `GameLoop.NORMAL_TICKS_PER_SEC = 2` these map to ≈ 10–60 real seconds per cycle.

No change to `IntersectionControl` — `cycleLength` already exists and is already authoritative for
non-greenway intersections (see `core_architecture.md` → Signal Control).

### app

- **`PlayerActionReducer.applySetCycleLength`** — clamps `newCycleLengthTicks` to the config bounds
  and writes it into `intersectionControl[id].cycleLength`. **Skips greenway members** (their
  `cycleLength` is owned by `Greenway.cycleLength` and may only change via the future
  `SetGreenwayCycleLength`). No `PhaseSchedulerState` remap is needed because `cyclePhase` is
  scale-independent (signal-control.md).
- **`NORMAL_TICKS_PER_SEC`** — moved to an `internal` top-level constant in `GameLoop.kt` (stays
  app-module-confined). **`GameViewModel.normalTicksPerSecond`** re-exports it as the single bridge
  the UI reads to convert ticks → real seconds for the slider label. The UI never imports `GameLoop`:
  the real-world tick cadence is an app-layer concern (the domain `GameClock` is wall-clock-agnostic),
  and `ui` consumes `app` only through `GameViewModel` (Principle I).

### ui (composeApp)

The interaction mirrors the manual phase-advance architecture: the clock is a **world-canvas
rendering** and the tap is handled by `GameScreen`'s existing `detectTapGestures`, not a separate
overlay of clickable widgets.

- **`drawCycleClock` (DrawScope helper)** — `GameScreen` draws a clock for every
  `signalTier is SignalTier.FixedTime` intersection inside the same `withTransform` used for the city
  tiles, in the **lower half of the tile** (`CLOCK_CENTER_Y_TILES`). It sits under the junction
  graphic so the intersection *type* (`drawIntersectionX/T`) stays fully visible.
- **`GameScreen` tap handler** — extends the manual-phase branch: a tap on a `ManualControl` tile
  dispatches `AdvancePhase` (unchanged); a tap on a `FixedTime` tile toggles a `cycleTarget:
  IntersectionId?` state; a tap elsewhere clears it. This is the same coordinate→tile→per-intersection
  pattern as the manual phase change.
- **`CycleLengthBubble`** — shown only when `cycleTarget != null`, anchored beside that intersection's
  clock (world→screen via `ViewportTransform`), above the vehicle layer and below the vignette/HUD.
  The slider's `onValueChange` dispatches `SetCycleLength`; a local thumb value keeps the drag smooth
  while the optimistic snapshot catches up. The bubble (Material `Slider`) consumes its own drag, so
  pan/zoom elsewhere is unaffected.

## Decisions

1. **Editable, not read-only** — the slider writes `cycleLength` via `SetCycleLength`.
2. **FixedTime only** — the affordance appears only for `SignalTier.FixedTime`. `InductiveLoop` and
   `TrafficCamera` also use `cycleLength` but are out of scope for this branch.
3. **Floating bubble anchored to the tile** — not a fixed HUD panel. The clock is rendered on the
   world canvas under the junction graphic; the tap is handled in `GameScreen` like manual
   phase-advance (no per-intersection clickable overlay).
4. **Slider range 20–120 ticks, label in seconds** — `seconds = ticks / NORMAL_TICKS_PER_SEC`.

## Constitution Check

- **Principle I (layers)**: domain owns the action + bounds; app owns the reducer; ui only reads
  `intersectionControl` and dispatches the action. No cross-layer shortcut.
- **Principle IV (≤ 2 modules)**: this vertical slice touches **three** modules (domain, app,
  composeApp). Justification: a player-facing control requires its domain action contract, its app
  reducer, and its UI in one coherent change; the domain delta is a single additive sealed-interface
  case plus two config constants with **zero** existing call-site churn, and the app delta is one new
  private reducer branch. Splitting would create an unused-scaffold PR, which Principle IV also forbids.
- **Principle V (testability)**: reducer behaviour is covered by unit tests in `:app` (below).

## Test specification

`PlayerActionReducer` (app, `./gradlew :app:check`):

1. `SetCycleLength` on a FixedTime intersection sets `intersectionControl[id].cycleLength` to the
   requested value when within bounds.
2. A value below `minCycleLengthTicks` is clamped up; a value above `maxCycleLengthTicks` is clamped
   down.
3. `SetCycleLength` on an unknown intersection id returns the state unchanged (identity).
4. `SetCycleLength` on a greenway member returns the state unchanged (greenway cycleLength is
   authoritative).

## Out of scope / follow-ups

- `InductiveLoop` / `TrafficCamera` cycle-length editing.
- `SetGreenwayCycleLength` (per-greenway slider that propagates to all members).
- Split (per-phase share) editing for FixedTime (`SetFixedSplit`).
