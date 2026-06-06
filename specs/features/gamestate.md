# Feature: feat/gamestate — GameState / SessionState Boundary Enforcement

> **Status**: Graduated — implemented and merged-pending. Stable contracts promoted to
> `core_architecture.md`; delete this file after the branch merges to `main`.
>
> **Delta from**: `core_architecture.md` + current `app/` and `composeApp/` implementation

---

## Goal

Establish and enforce a clean boundary between:

- **`SessionState`** — the serialisable, domain-only root of all simulation data. The correct and complete input to `SimulationEngine.tick()` and `SessionRepository.save()`. `composeApp` composables must **never** import or read it directly.
- **`GameState`** — the UI-facing projection of session data, derived from `SessionState` and app-layer control state. The **only** type the composable layer is permitted to read as simulation data.

The rendering pipeline already uses `RenderFrame` for snapshot interpolation. This feature makes `RenderFrame` carry `GameState` instead of `SessionState`, eliminating the boundary violation at its root and making `GameState` the single authoritative contract between the `app` and `ui` layers.

---

## Current Violations

| Location | Violation |
|---|---|
| `RenderFrame.prevSnapshot / nextSnapshot` | Typed as `SessionState` → `composeApp` reads `SessionState` fields directly |
| `SignalPhaseLayer` | Reads `renderFrame.nextSnapshot.signalOutput` — a `SessionState` field |
| `VehicleLayer` | Reads `renderFrame.nextSnapshot.vehicles`, `.city` — `SessionState` fields |
| `GameScreen` | Reads `renderFrame.nextSnapshot.city`, `.config`, `.intersectionControl` — `SessionState` fields |
| `Clock` | Reads `viewModel.gameState` — the only consumer; `GameState` is otherwise abandoned |
| `SessionState.isPaused` | Domain-state violation: pause is an app-layer flow-control concern, not a simulation state |
| `GameState` definition (current) | Incomplete: missing `intersectionControl`, `signalOutput`, `config`; has `phase` with unclear derivation path |
| `GameState` location (current) | Defined in `domain/src/commonMain/kotlin/syncro/domain/simulation/` — wrong layer: `GameState` is an app-layer UI projection, never produced or consumed by domain code; `GamePhase.Paused` and `GamePhase.SkippingToMorning` encode app-layer flow-control state inside the domain |

---

## Single Flow Contract

`GameViewModel` exposes **one data flow** to `composeApp`:

```kotlin
class GameViewModel(...) {
    val renderFrame: StateFlow<RenderFrame>   // sole data channel; nextSnapshot is GameState
    val feedback: SharedFlow<UserFeedback>    // one-shot notifications; replay=0
    fun dispatch(action: PlayerAction)
    // Retained internals (not part of the UI contract): epochMark (interpolation epoch shared with
    // GameLoop), internal onTick(), internal tryReceiveAction(), internal isPaused().
}
```

**Remove** `gameState: StateFlow<GameState>`. The separate `gameState` flow is redundant once `RenderFrame.nextSnapshot` is `GameState`. Composables that currently read `viewModel.gameState` (e.g. `Clock`) migrate to `viewModel.renderFrame.collectAsState()` and read `.nextSnapshot` — reading `renderFrame.value` directly would not recompose.

Rationale: the UI needs interpolation data (`prevSnapshot`, `nextSnapshot`, timing) for smooth rendering. Providing a second, non-interpolating `GameState` flow duplicates data with no benefit and creates two sources that can momentarily disagree during a tick.

---

## Redesigned `GameState`

`GameState` contains **exactly** what the composable layer needs — no more, no less.

```kotlin
data class GameState(
    val city: City,
    val vehicles: List<Vehicle>,
    val greenways: List<Greenway>,
    val activeEvents: List<TrafficEvent>,
    val time: GameTime,
    val inventory: UpgradeInventory,
    val latestMetrics: PerformanceSnapshot,
    val metricsHistory: List<PerformanceSnapshot>,
    val score: ScoreSummary,
    val phase: GamePhase,                                              // derived from AppControlState.isPaused and SessionState; see Resolved Decisions
    val intersectionControl: Map<IntersectionId, IntersectionControl>, // for tap handler (isManual check) and future signal panels
    val signalOutput: Map<IntersectionId, SignalOutput>,               // for SignalPhaseLayer green-path overlay
    val config: BalanceConfig,                                         // for LaneGeometryBuilder; stable within a session
)
```

**Why these fields**:

| Field | Current consumer |
|---|---|
| `city` | `GameScreen` (tile rendering, building rects, tap geometry), `VehicleLayer`, `SignalPhaseLayer` |
| `vehicles` | `VehicleLayer` (interpolation, path cache) |
| `greenways` | Future greenway overlay |
| `activeEvents` | Future event HUD |
| `time` | `Clock` HUD |
| `inventory` | Future economy HUD |
| `latestMetrics`, `metricsHistory` | Future metrics HUD and graph |
| `score` | Game-over screen |
| `phase` | UI branching (paused overlay, night screens) |
| `intersectionControl` | `GameScreen` tap handler (`isManual` check), future signal-config panels |
| `signalOutput` | `SignalPhaseLayer` green-path and stop-line overlay |
| `config` | `LaneGeometryBuilder.build()` — needed once per city; `remember(city, config)` |

**Excluded from `GameState`** (domain-internal; UI never needs them):

- `phaseSchedulerState` — internal scheduler bookkeeping
- `randomSeed`, `savedAt`, `totalPenaltyTicks` — serialisation / end-of-session scoring internals
- `isPaused` (raw boolean) — collapsed into `phase: GamePhase` derivation

---

## Redesigned `RenderFrame`

```kotlin
// app/game/RenderFrame.kt
data class RenderFrame(
    val prevSnapshot: GameState,   // was SessionState
    val nextSnapshot: GameState,   // was SessionState
    // GameLoop-owned timing fields — measure tick-cadence, NOT RenderFrame publication time.
    // ONLY GameLoop.onTick() MAY write these fields.
    // dispatch() and any other optimistic-update path MUST preserve existing values.
    val lastTickNs: Long,
    val tickIntervalNs: Long,
)
```

The semantics of `lastTickNs` and `tickIntervalNs` are unchanged. The comment must make clear that they describe **GameLoop progression timing**, not the wall-clock moment at which a `RenderFrame` object was published. This distinction matters because `dispatch()` publishes a new `RenderFrame` (replacing `nextSnapshot`) while the timing fields still refer to the last GameLoop tick.

---

## `GameViewModel` Internal Design

To support optimistic updates, `GameViewModel` maintains an internal `SessionState` shadow and an `AppControlState`. Both are private implementation details — **never exposed to `composeApp`**.

```kotlin
// app/game/AppControlState.kt
data class AppControlState(
    val isPaused: Boolean = false,
    // Future additions: speedMultiplier, etc.
)
```

```
private var _currentSession: SessionState                        // updated by GameLoop.onTick() and optimistic dispatch()
private val _appControl = MutableStateFlow(AppControlState())   // updated by intercepted Pause/Resume dispatch
```

`Pause` and `Resume` actions are intercepted in `dispatch()` **before** `PlayerActionReducer`. They toggle `_appControl.isPaused` directly and recompute `renderFrame.nextSnapshot` via `toGameState(_currentSession, _appControl.value)`. They are never forwarded to `GameLoop`.

`GamePhase` is derived inside `toGameState()` from `appControl.isPaused` and `SessionState` fields only (`GameTourPhase` is not needed):

- `appControl.isPaused == true` → `GamePhase.Paused`
- `SimulationEngine.isGridlocked(session, session.config)` → `GamePhase.GameOver(score)` — where `score` is the same `ScoreSummary` placed in `GameState.score`
- Otherwise → `GamePhase.Playing`

(`GamePhase.SkippingToMorning` is deferred to the day-cycle feature branch.)

### dispatch() optimistic-update path

1. Intercept `Pause`/`Resume` — toggle `_appControl`, recompute `nextSnapshot`, return. Do not proceed.
2. Apply `PlayerActionReducer` to `_currentSession` → `updatedSession: SessionState`
   - `PlayerActionReducer` MAY eagerly update `signalOutput` for actions where the consequence is deterministic without a full scheduler tick (e.g. `AdvancePhase` on `ManualControl` sets `signalOutput[id].currentPhase = phases[newActivePhaseIndex]` directly).
3. `toGameState(updatedSession, _appControl.value)` → `updatedGameState: GameState`
4. `_renderFrame.update { it.copy(nextSnapshot = updatedGameState) }` — timing fields preserved
5. `_currentSession = updatedSession`
6. Enqueue action to `GameLoop` channel (unchanged from current design)

### GameLoop.onTick() path

1. `GameLoop` calls `viewModel.onTick(authoritative: SessionState, tickNs: Long, intervalNs: Long)`
2. `toGameState(authoritative, _appControl.value)` → `GameState`
3. `_renderFrame.value = RenderFrame(prev = old.nextSnapshot, next = derived, lastTickNs = tickNs, tickIntervalNs = intervalNs)`
4. `_currentSession = authoritative` — discards optimistic delta, authoritative state wins

**Permitted writers of `renderFrame.nextSnapshot`**:
- `GameLoop.onTick()` — authoritative tick result (writes all four `RenderFrame` fields)
- `dispatch()` — optimistic update (writes `nextSnapshot` only; preserves timing fields)

No other code path may update `renderFrame`.

---

## Resolved Decisions

### `GameState` and `GamePhase` module placement

`GameState` (and `GamePhase`) move from `domain/src/commonMain/kotlin/syncro/domain/simulation/` to `app/src/commonMain/kotlin/syncro/app/game/`.

Reasons:
- `GameState` is produced exclusively by `toGameState()` inside `GameViewModel` and consumed exclusively by `composeApp`. No domain component produces or reads it.
- `GamePhase.Paused` and `GamePhase.SkippingToMorning` represent app-layer loop orchestration (whether `GameLoop` is issuing ticks), not simulation state. Placing them in `domain` embeds app-layer concerns in a layer meant to be pure game logic.
- `core_architecture.md` states the invariant: "GameState is the only simulation-data type crossing the `app → ui` boundary." A boundary contract belongs at the layer that defines the seam — `app`.
- `RenderFrame` (also in `app/game/`) carries `GameState`; keeping them in the same layer makes their relationship explicit.

`composeApp` already depends on `app`, so no new inter-module dependency is introduced.

---

### `isPaused` placement

`SessionState.isPaused` is removed. Pause is an app-layer flow-control switch — it gates whether `GameLoop` issues `SimulationEngine.tick()` calls and does not change simulation state. It belongs in `AppControlState`, owned by `GameViewModel`.

`AppControlState` is not absorbed from anywhere: it is a standalone `GameViewModel`-private aggregate for non-domain session-control state. `DayCycleOrchestrator` retains its own `tourPhase: StateFlow<GameTourPhase>` — `GameViewModel` does **not** mirror it into `AppControlState`. `GameTourPhase` is internal to the game-loop layer and is never needed to derive `GamePhase` or any `GameState` field.

`GameLoop` reads pause state via `GameViewModel.isPaused(): Boolean` (reads `_appControl.value.isPaused` directly), keeping loop logic free of rendering concerns.

On load, the session always resumes un-paused. Pause state is not persisted.

### `toGameState()` signature

```kotlin
fun toGameState(session: SessionState, appControl: AppControlState): GameState
```

`GamePhase` is derived from `appControl.isPaused` and `session` fields only — `GameTourPhase` is not an input. (`GamePhase.SkippingToMorning` is deferred to the day-cycle feature branch.)

### Single `PlayerActionReducer`

One reducer, operating on `SessionState` only. It is permitted to eagerly update `signalOutput` for actions where the consequence is deterministic without a full scheduler tick. `Pause`/`Resume` are intercepted before the reducer and never forwarded to `GameLoop`.

---

## Invariants After This Feature

| Invariant | How enforced |
|---|---|
| No Kotlin file under `composeApp/src/commonMain/` imports `syncro.domain.persistence.SessionState` | CI import check / code review |
| `RenderFrame.prevSnapshot` and `.nextSnapshot` are `GameState` — `SessionState` does not appear in `RenderFrame.kt` | Type system |
| `GameState` is the only simulation-data type crossing the `app` → `ui` boundary | Type system |
| `lastTickNs` and `tickIntervalNs` are written only inside `GameLoop.onTick()` | Doc comment + code review |
| `dispatch()` MUST preserve `lastTickNs` / `tickIntervalNs` when replacing `nextSnapshot` | Doc comment + code review |
| `phaseSchedulerState` MUST NOT appear in `GameState` | Type system |
| `SessionState.isPaused` MUST be removed | Decision recorded — lives in `AppControlState` |
| `GameViewModel` exposes no `gameState: StateFlow<GameState>` property | Type system |

---

## Test Contract

```kotlin
// Required (./gradlew :app:check):

// 1. Optimistic update timing invariant:
//    dispatch(validAction) updates renderFrame.value.nextSnapshot
//    without changing renderFrame.value.lastTickNs or renderFrame.value.tickIntervalNs.

// 2. GameLoop tick timing ownership:
//    After onTick(session, tickNs=100, intervalNs=50),
//    renderFrame.value.lastTickNs == 100 and renderFrame.value.tickIntervalNs == 50.

// 3. Pause state:
//    After dispatch(PlayerAction.Pause),
//    renderFrame.value.nextSnapshot.phase == GamePhase.Paused.
//    _currentSession (SessionState shadow) is unchanged by Pause/Resume.
//    SessionState has no isPaused field.

// 4. toGameState completeness:
//    toGameState(session, appControl) returns a GameState whose intersectionControl
//    and signalOutput maps have the same key sets as session.intersectionControl
//    and session.signalOutput respectively.

// Required (./gradlew :composeApp:check):
// 5. No test file under composeApp/ imports SessionState.
// 6. VehicleLayer, SignalPhaseLayer, GameScreen, Clock compile without
//    referencing any SessionState field (verified by absence of import).
```

---

## Acceptance Criteria

1. `./gradlew check` passes with no new warnings or errors.
2. No Kotlin file under `composeApp/src/commonMain/` imports `syncro.domain.persistence.SessionState`.
3. `app/game/RenderFrame.kt` contains no reference to `SessionState`.
4. `GameViewModel` exposes no `gameState: StateFlow<GameState>` property.
5. `SignalPhaseLayer`, `VehicleLayer`, `GameScreen`, and `Clock` compile and render correctly without reading any `SessionState` field.
6. `SessionState.isPaused` is removed; pause state lives in `GameViewModel._appControl`.
7. The `dispatch()` optimistic-update invariant test (criterion 1 in Test Contract) passes.
8. `GameState` and `GamePhase` are defined in `app/src/commonMain/kotlin/syncro/app/game/GameState.kt`; no file named `GameState.kt` exists under `domain/`.
9. `core_architecture.md` updated to reflect the new `GameState` definition, the revised `RenderFrame` contract, the single-flow `GameViewModel` contract, and the resolved `isPaused` placement.
