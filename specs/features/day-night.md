# feat/day-night

## What this feature adds

1. **`GameTourPhase` removed** — `DayPhase.NIGHT` (00:00–06:00) becomes the sole signal for "upgrade time". The clock runs continuously; nothing pauses the simulation.
2. **Auto-endNight** — `DayCycleOrchestrator.onTick()` detects the `NIGHT → EARLY_MORNING` crossing and calls `endNight()` automatically.
3. **"Skip to Morning" button** — a subtle HUD button below the clock (top-left) that triggers 4× speed while `phase == NIGHT`. Toggleable; pressing again cancels back to 1×.

---

## Architectural change: drop `GameTourPhase`

> References `core_architecture.md` §Time and Day Cycle — amends the `GameTourPhase` contract.

### What changes

`GameTourPhase` is removed from the codebase. Its role collapses into `DayPhase`:

| Old state | New equivalent |
|---|---|
| `GameTourPhase.DaySimulation(dayPhase)` | `time.phase == dayPhase` (any phase except `NIGHT`) |
| `GameTourPhase.NightUpgrade` | `time.phase == DayPhase.NIGHT` |
| `GameTourPhase.NightGeneration` | UI-only animation hook; no domain state |

**`DayPhase.NIGHT`** is promoted from "retained for backward compatibility" to a first-class phase meaning *"the clock is in the 00:00–06:00 window; player is managing infrastructure"*. The `// retained for backward compat` comment is removed.

### Why Option B (keep DayPhase.NIGHT) over Option A (GameTourPhase in GameTime)

Option A would require `GameClock.tick()` to produce a `GameTourPhase` — but the clock has no knowledge of whether midnight has been crossed and upgrade mode triggered. The orchestrator would need to patch `GameTime.phase` after each tick, making `GameTime` inconsistent mid-pipeline. Option B keeps `DayPhase.of(hourOfDay)` a pure function with no external state, and `GameClock` untouched.

### Files affected by this removal

| File | Change |
|---|---|
| `domain/.../simulation/GameTourPhase.kt` | Delete |
| `domain/.../simulation/DayPhase.kt` | Remove `// retained for backward compat` comment from `NIGHT` |
| `app/.../game/DayCycleOrchestrator.kt` | Remove `_tourPhase` / `tourPhase` StateFlow; remove `GameTourPhase` references from `onTick()` and `endNight()` |
| `app/.../game/OrchestratorResult` | Remove `newTourPhase: GameTourPhase` field |
| `app/.../game/SimulationEngineImpl.kt` | `scheduleDepartures()`: replace `(result.newTourPhase as? GameTourPhase.DaySimulation)?.dayPhase` with `if (state.time.phase == DayPhase.NIGHT) return emptyList() else state.time.phase` |
| `app/.../game/AppControlState.kt` | Add `isSkippingToMorning: Boolean = false` |
| `app/.../game/GameState.kt` | `GamePhase.SkippingToMorning` already exists; `toGameState()` must set it when `appControl.isSkippingToMorning && time.phase == DayPhase.NIGHT` |
| `specs/core_architecture.md` | Amend §Time and Day Cycle on graduation |

---

## Auto-endNight: `DayCycleOrchestrator` changes

### Decision

`DayCycleOrchestrator.onTick()` is modified to handle two new transition cases, replacing the early-return guard for non-`DaySimulation` phases.

### New `onTick()` logic (pseudocode)

```
fun onTick(time: GameTime, vehicles: List<Vehicle>): OrchestratorResult
    val newPhase = time.phase   // DayPhase; derived from hourOfDay by GameClock

    when:
        // Case 1 — midnight crossing: enter NIGHT
        newPhase == NIGHT && currentPhase != NIGHT:
            force-park all Moving vehicles → vehiclesToPark
            _pendingEvolution = generateEvolution(...)
            currentPhase = NIGHT
            return OrchestratorResult(vehiclesToPark, emptyList())

        // Case 2 — dawn crossing: auto-endNight
        newPhase == EARLY_MORNING && currentPhase == NIGHT:
            endNight()  // applies evolution, increments day, prepares morning vehicles
            return OrchestratorResult(emptyList(), pendingMorningVehicles.also { pendingMorningVehicles = emptyList() })

        // Case 3 — any other phase change during daytime
        newPhase != currentPhase:
            log DayPhaseChange
            currentPhase = newPhase
            return OrchestratorResult(emptyList(), drain pendingMorningVehicles)

        // Case 4 — no change (also covers mid-NIGHT ticks while player does upgrades)
        else:
            return OrchestratorResult(emptyList(), drain pendingMorningVehicles)
```

Key invariant: `onTick()` during `NIGHT` (Case 4) is no longer a no-op — it runs every tick, but produces no vehicles or parks unless the dawn crossing triggers Case 2.

### `endNight()` visibility

`endNight()` remains `fun` (public) for test access, but in production it is **only called from `onTick()` Case 2**. It must not be called from outside the orchestrator in this branch.

---

## "Skip to Morning" button

### Behaviour

- Visible only when `time.phase == DayPhase.NIGHT`.
- Acts as a toggle: first press → `isSkippingToMorning = true` (GameLoop runs at 4×); second press → `isSkippingToMorning = false` (returns to 1×).
- When the clock crosses into `EARLY_MORNING` (auto-endNight), `GameViewModel.onTick()` clears `isSkippingToMorning` automatically (Question 3, option a).

### `PlayerAction.SkipToMorning` implementation

Currently throws `NotImplementedError` in `PlayerActionReducer`. This branch implements it:

```kotlin
PlayerAction.SkipToMorning -> {
    // Toggles isSkippingToMorning in AppControlState.
    // SessionState is unchanged — this is app-layer flow control only.
    state  // reducer returns state unchanged; flag lives in AppControlState
}
```

`GameViewModel.dispatch()` handles `SkipToMorning` specially (like Pause/Resume) before forwarding to the action channel:

```kotlin
PlayerAction.SkipToMorning -> {
    val nowSkipping = !_appControl.value.isSkippingToMorning
    _appControl.update { it.copy(isSkippingToMorning = nowSkipping) }
    // update renderFrame so GameLoop sees the new phase immediately
}
```

### Clearing `isSkippingToMorning` on dawn

In `GameViewModel.onTick()`, after updating `_currentSession`:

```kotlin
if (_appControl.value.isSkippingToMorning && session.time.phase != DayPhase.NIGHT) {
    _appControl.update { it.copy(isSkippingToMorning = false) }
}
```

### `GameLoop` — already wired

`GameLoop` already reads `GamePhase.SkippingToMorning` and runs at `speedMultiplier * 4f`. No changes needed to `GameLoop.kt`.

### `toGameState()` — add SkippingToMorning case

```kotlin
val phase = when {
    appControl.isPaused -> GamePhase.Paused
    appControl.isSkippingToMorning && session.time.phase == DayPhase.NIGHT -> GamePhase.SkippingToMorning
    engine.isGridlocked(session, session.config) -> GamePhase.GameOver(score)
    else -> GamePhase.Playing
}
```

---

## HUD: "Skip to Morning" button

### Placement

Inside `HUDLayer.kt`, in the existing `Column` that already contains `Clock`. The button is added directly below the clock composable, inside the same column.

### Visibility

The button is shown/hidden based on `gameState.time.phase == DayPhase.NIGHT`. It is not rendered outside of night.

### Style

Matches the existing HUD aesthetic: semi-transparent, `HudPalette` colours, `rememberHudTypography()`, `RoundedCornerShape`, no opaque backgrounds. Two visual states:
- **Idle** (phase == NIGHT, not skipping): `alpha = 0.75f`, label "Skip to Morning →"
- **Active** (SkippingToMorning): `alpha = 0.55f` (dimmer), label "Skipping…" or a subtle tint change

The button must NOT block pointer input for the game canvas underneath — use `Modifier.pointerInput` scoped to the button only.

---

## `NightGeneration` — UI-only future hook

`GameTourPhase.NightGeneration` is removed from domain. If a construction animation is added later, it is triggered by detecting the `LATE_EVENING → NIGHT` transition in the UI layer and plays concurrently while the clock runs through the NIGHT phase. No domain state change is required.

---

## Test specifications

### `DayCycleOrchestratorTest` — new cases

1. **Auto-endNight on dawn crossing**: tick clock from hour 5.x to 6.0; verify `pendingMorningVehicles` is populated and `currentPhase` is `EARLY_MORNING` after the tick.
2. **Mid-NIGHT ticks are no-ops**: tick 10 times during NIGHT (hours 1–5); verify no vehicles are created or parked, `currentPhase` stays `NIGHT`.
3. **Existing endNight tests** remain valid but must be updated to remove all `GameTourPhase` references — they will assert on `time.phase` instead.

### `GameViewModelTest` — new case

4. **SkipToMorning toggle**: dispatch `SkipToMorning` twice; verify `renderFrame.phase` cycles `Playing → SkippingToMorning → Playing`.
5. **isSkippingToMorning cleared on dawn**: set `isSkippingToMorning = true`, tick the clock past 06:00; verify `renderFrame.phase == Playing`.

### `SimulationEngineImplTest` — update

6. **scheduleDepartures during NIGHT**: verify departure list is empty when `time.phase == NIGHT`.

---

## Edge cases

- **SkipToMorning dispatched when not in NIGHT**: guard in `GameViewModel.dispatch()` — if `time.phase != NIGHT`, `SkipToMorning` is a no-op (do not set flag, do not recompose).
- **Multiple `endNight()` calls**: `endNight()` is only called from `onTick()` Case 2. The `NIGHT → EARLY_MORNING` crossing can only fire once per day. No guard needed beyond the phase-transition check in `onTick()`.
- **`_pendingEvolution` is null when endNight fires**: already handled — `endNight()` falls back to `CityEvolution.empty()`.

---

## Implementation steps

Three PRs, each independently buildable and testable. TDD order within each step: tests first, then implementation.

### Step 1 — `[domain + app]` Drop `GameTourPhase`; wire auto-endNight

The only step that touches two modules. Deleting `GameTourPhase.kt` from `domain` forces every `app` call-site to update in the same commit (Principle IV).

**Files changed:**
- `domain/…/simulation/GameTourPhase.kt` — **delete**
- `domain/…/simulation/DayPhase.kt` — remove the `// retained for backward compat` comment from `NIGHT`
- `app/…/game/DayCycleOrchestrator.kt` — remove `_tourPhase`/`tourPhase` `StateFlow`; replace the early-return guard with the 4-case `when` (midnight crossing, dawn auto-endNight, daytime phase change, mid-NIGHT no-op); `endNight()` guards on `currentPhase != DayPhase.NIGHT`
- `app/…/game/OrchestratorResult` — remove `newTourPhase: GameTourPhase` field
- `app/…/game/SimulationEngineImpl.kt` — `scheduleDepartures()`: replace `(result.newTourPhase as? GameTourPhase.DaySimulation)?.dayPhase ?: return emptyList()` with `if (state.time.phase == DayPhase.NIGHT) return emptyList() else state.time.phase`

**Tests written/updated:**
- `DayCycleOrchestratorTest` — strip all `orch.tourPhase` / `GameTourPhase` assertions (≈8 lines); replace phase-sequence assertions with `OrchestratorResult`-based checks; add: auto-endNight fires on `NIGHT → EARLY_MORNING` crossing (morning vehicles in result); mid-NIGHT ticks produce empty `vehiclesToCreate` and `vehiclesToPark`
- `SimulationEngineImplTest` — add: no vehicle departs when `time.phase == NIGHT`

**Pitfall:** `DayCycleOrchestratorTest` has ~8 lines asserting `orch.tourPhase.value == GameTourPhase.*`. The property is gone — rewrite assertions to use the returned `OrchestratorResult` or side effects (vehicles created/parked). Do not delete the coverage, only the assertion mechanism.

---

### Step 2 — `[app]` SkipToMorning app-layer wiring

Pure app-layer. No `domain` or `composeApp` changes needed.

**Files changed:**
- `app/…/game/AppControlState.kt` — add `val isSkippingToMorning: Boolean = false`
- `app/…/game/PlayerActionReducer.kt` — `SkipToMorning -> state` (was `throw NotImplementedError`; action is flow-control only, no session mutation)
- `app/…/game/GameViewModel.kt`:
  - `dispatch()`: handle `SkipToMorning` before the action channel (like Pause/Resume) — guard `if (time.phase != NIGHT) return`; toggle `isSkippingToMorning`; update `_renderFrame`
  - `onTick()`: after `_currentSession = session`, auto-clear: `if (isSkippingToMorning && session.time.phase != NIGHT) _appControl.update { it.copy(isSkippingToMorning = false) }`
  - `toGameState()`: add `appControl.isSkippingToMorning && session.time.phase == NIGHT -> GamePhase.SkippingToMorning` before the `GameOver` branch

**Tests written:**
- `GameViewModelTest` — add: `SkipToMorning` toggles `Playing → SkippingToMorning → Playing`; `SkipToMorning` is a no-op when `phase != NIGHT`; `isSkippingToMorning` clears when `onTick` delivers an `EARLY_MORNING` session

---

### Step 4 — `[domain + app + composeApp]` Log vehicle fleet creation

**Constitution Check**: touches 3 modules. Justified because `StderrGameLogger.log()` uses an exhaustive `when` expression — adding a new `GameLogEvent` sealed variant without handling it is a compile error in `composeApp`. All three changes are trivial and tightly coupled; splitting would leave the build broken between steps.

**New event** (in `domain/…/simulation/GameLogEvent.kt`):

```kotlin
data class VehiclesCreated(val count: Int, val day: Int) : GameLogEvent()
```

**Firing** (in `app/…/game/DayCycleOrchestrator.kt`):

Fire after `createVehicles()` returns in both the constructor init block and `endNight()`:

```kotlin
pendingMorningVehicles = createVehicles(count, currentCity)
logger.log(GameLogEvent.VehiclesCreated(pendingMorningVehicles.size, currentDay))
```

Logging the actual list size (not the requested `count`) correctly reflects 0 when the city has no dealerships.

**Handler** (in `composeApp/…/StderrGameLogger.kt`):

```kotlin
is GameLogEvent.VehiclesCreated ->
    "${BOLD}FLEET ▲$RST  ${DIM}day ${event.day}$RST  ${GREEN}+${event.count} vehicles$RST"
```

**Tests:** Add to `DayCycleOrchestratorTest` — a `CapturingLogger` verifies `VehiclesCreated(count=vehicleCountBase.roundToInt(), day=1)` is emitted at Day 1 init, and a second assertion checks it fires again with the correct count after `endNight()`.

---

### Step 3 — `[composeApp]` "Skip to Morning" HUD button

Pure UI. Depends on Step 2 (`GamePhase.SkippingToMorning` properly emitted).

**Files changed:**
- `composeApp/…/hud/HUDLayer.kt` — add a private `SkipToMorningButton` composable; render it below `Clock` inside the existing `Column` when `time.phase == NIGHT`; two states: idle (`alpha 0.75f`, label `"Skip to Morning →"`) and active (`alpha 0.55f`, label `"Skipping…"`); dispatches `PlayerAction.SkipToMorning` on click

**No automated tests** — attach a screenshot with the button visible at night and absent during daytime as the PR checklist item. Verify with `./gradlew :composeApp:run`.
