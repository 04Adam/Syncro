# Feature: Live Traffic Statistics Graph (`feat/metrics`)

> Delta against `core_architecture.md` and the current codebase. Does not restate stable contracts.

## Goal

A toggleable HUD overlay that graphs live, per-tick traffic statistics as an overlaid
multi-line chart, to help the player read and manage congestion. v1 ships three metrics:
car count, average velocity, and average queue length.

## Decisions

| # | Decision |
|---|---|
| Data source | Rework `PerformanceSnapshot` — replace the four zero-returning stub fields with three concrete metrics. `SimulationEngine.computeMetrics()` already exists and is already called each tick in `SimulationEngineImpl.tick()`; only the implementation body needs filling in. |
| History | `SessionState.performanceHistory` is the rolling window (bounded to `config.performanceHistorySize`, default 480 = one in-game day). `GameState.latestMetrics` and `GameState.metricsHistory` surface it to the UI via `toGameState()` — both already exist. No new data fields needed anywhere. |
| Shape | `PerformanceSnapshot` has hard-coded fields, one per metric. No registry, no `sealed interface TrafficStatistic`, no `StatisticsHistory`. The exact labels, colours, and axis behaviour are the UI's concern. |
| Layering | `PerformanceSnapshot` is a pure **domain** type. `computeMetrics()` is implemented in the **app** `SimulationEngineImpl` (where `topology: TopologyGraph` is already available). Rendering is **composeApp** only. Three modules — see Constitution Check. |
| Chart library | `io.github.ehsannarmani:compose-charts` (`0.2.5`) — Compose Multiplatform (jvm + android). New dependency; see Constitution Check. |
| Normalisation | Each series is normalised independently to `[0, 1]` over the visible window in the UI; raw latest values are shown in the legend. Keeps disparate magnitudes readable on one plot. |
| Logging | One `GameLogEvent.MetricsRecorded(snapshot)` emitted per tick — all three metric values printed on a single line by the desktop logger. |
| UI | Bottom-right, behind a minimal `STATS` toggle; default view stays uncluttered. No axes/grid/dots/popups. |

## Draft contracts

> Draft: not yet promoted to `core_architecture.md`.

### PerformanceSnapshot (reworked)

**Layer boundary**: `domain` (defines) → `app` (populates) → `ui` (reads via `GameState`)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/metrics/`

**What**: a single-tick snapshot of the three live traffic metrics.
**Why**: gives the UI a typed, immutable record to graph and display without coupling it to simulation internals.

> **Deep dive**: `specs/components/metrics.md`

```kotlin
// Replaces the four stub fields (controlDelayTicks, throughputPerHour, avgCellOccupancyRatio,
// and the old avgQueueLength that returned 0f). All call-sites return zeros today, so this
// is a breaking rename with no functional regression.
data class PerformanceSnapshot(
    val time: GameTime,
    val carCount: Int,          // vehicles currently in VehicleState.Moving
    val avgVelocity: Float,     // mean NS velocity of moving vehicles; 0f when none moving
    val avgQueueLength: Float,  // total queued vehicles / number of input nodes; 0f when no input nodes
)
```

**Constraints**:
- `avgVelocity` MUST be `0f` when no vehicles are in `VehicleState.Moving`.
- `avgQueueLength` MUST be `0f` when `topology.nodes.values.count { it.isInput } == 0`.
- `PerformanceSnapshot` MUST NOT reference any type outside `domain/`.

**Test contract**:

```kotlin
// PerformanceSnapshotTest (domain):
// - carCount matches the exact number of VehicleState.Moving vehicles in the snapshot.
// - avgVelocity is the arithmetic mean of velocity fields of moving vehicles; 0f when the list is empty.
// - avgQueueLength = queued / inputNodes; 0f when queues are empty or there are no input nodes.
```

---

### GameLogEvent.MetricsRecorded

**Layer boundary**: `domain` (defines) ← `app` (emits via `SimulationEngineImpl`)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

**What**: a log event carrying a complete `PerformanceSnapshot`, emitted once per simulation tick.
**Why**: keeps metric sampling observable via the existing `GameLogger` seam without scattering one event per field.

> **Deep dive**: `specs/components/metrics.md`

```kotlin
data class MetricsRecorded(val snapshot: PerformanceSnapshot) : GameLogEvent()
// desktop logger line: "tick=${snapshot.time.tick} cars=${snapshot.carCount} vel=%.2f queue=%.2f"
```

**Constraints**:
- MUST be emitted exactly once per `SimulationEngine.tick()` call.
- MUST be emitted after the new sample has been appended to `performanceHistory`.

**Test contract**:

```kotlin
// SimulationEngineImplTest (app):
// - tick() emits exactly one MetricsRecorded event per call, via the injected logger.
// - The snapshot carried by MetricsRecorded equals the last entry in the returned SessionState.performanceHistory.
```

---

### SimulationEngineImpl.computeMetrics — implementation notes

`SimulationEngineImpl` already holds `topology: TopologyGraph`. The concrete implementation:

```kotlin
override fun computeMetrics(state: SessionState): PerformanceSnapshot {
    val moving = state.vehicles.filter { it.state is VehicleState.Moving }
    val carCount = moving.size
    val avgVelocity = if (moving.isEmpty()) 0f
        else moving.sumOf { (it.state as VehicleState.Moving).velocity }.toFloat() / carCount
    val queues = computeApproachQueues(topology, state.vehicles)
    val inputNodeCount = topology.nodes.values.count { it.isInput }
    val avgQueueLength = if (inputNodeCount == 0) 0f
        else queues.values.sumOf { it.size }.toFloat() / inputNodeCount
    return PerformanceSnapshot(state.time, carCount, avgVelocity, avgQueueLength)
}
```

`computeApproachQueues` is already called earlier in the same tick (inside `advanceSignals`); the second
call in `computeMetrics` is an accepted redundancy for simplicity in v1.

The `tick()` body already appends and trims the history. Add the logger call immediately after:

```kotlin
val sample = computeMetrics(state)
val history = (state.performanceHistory + sample).takeLast(state.config.performanceHistorySize)
state = state.copy(performanceHistory = history)
logger.log(GameLogEvent.MetricsRecorded(sample))  // ← add this line
```

This requires adding `private val logger: GameLogger` to `SimulationEngineImpl`'s constructor,
defaulting to `NoOpGameLogger`. Same pattern as `VehicleMovementEngineImpl`.

## Touched stable contracts (to promote on graduation)

- `PerformanceSnapshot`: three named fields replace four zero-returning stub fields (breaking rename; no consumer computes anything from the old fields).
- `GameLogEvent` gains `MetricsRecorded(snapshot: PerformanceSnapshot)`.
- `SimulationEngineImpl` constructor gains `logger: GameLogger = NoOpGameLogger`.
- `GameState.latestMetrics`, `GameState.metricsHistory`, `BalanceConfig.performanceHistorySize`: already exist from the gamestate PR; no change.

## Test specifications

Domain (`PerformanceSnapshotTest`, passing):
- `carCount` equals the number of `VehicleState.Moving` vehicles.
- `avgVelocity` is the arithmetic mean of NS velocities; `0f` when no vehicles are moving.
- `avgQueueLength` is total queued / input-node count; `0f` when queues are empty or there are no input nodes.

App (`SimulationEngineImplTest`, passing):
- After `tick()`, `performanceHistory` grows by one; the new sample's `carCount` matches the actual moving-vehicle count in the returned state.
- History is capped at `config.performanceHistorySize` (oldest entry evicted).
- `MetricsRecorded` is emitted exactly once per `tick()` call; its snapshot equals `performanceHistory.last()`.

## Constitution Check

- **I. Layered architecture**: `PerformanceSnapshot` stays in domain; `computeMetrics()` impl stays in app (`SimulationEngineImpl`, which already owns `topology`); chart rendering stays in composeApp; UI reads only via `GameState` (never `SessionState`).
- **III. Kotlin-first**: `data class` with immutable fields; pure computation.
- **IV. ≤2 modules / new dependency**: touches domain + app + composeApp. Justification — a live metrics feature is inherently full-stack; the three modules map directly to the three architecture layers. The new dependency (`compose-charts`) is the charting library explicitly chosen for this feature; Compose MP ships no chart widget.
- **V. Testability**: `computeMetrics()` is a pure function; domain tests run without UI or emulator.
- **VI. 60 FPS**: chart uses `AnimationMode.None` (snaps on update, no per-frame animation); recording is O(vehicles) per tick on `Dispatchers.Default`.

## Edge cases handled

- No moving vehicles → `avgVelocity = 0f`, `carCount = 0`.
- No intersection input nodes → `avgQueueLength = 0f`.
- Empty queues at all approaches → `avgQueueLength = 0f`.
- Constant series (min == max over visible window) → drawn as flat mid-height line (avoids ÷0 in normalisation).
- Fewer than 2 samples → that line is omitted; empty graph shows "Collecting data…".
