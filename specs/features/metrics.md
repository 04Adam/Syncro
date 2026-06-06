# Feature: Live Traffic Statistics Graph (`feat/metrics`)

**Branch**: `feat/metrics`
**Created**: 2026-06-07
**Status**: §1–§4 implemented; §5 (rolling chart redesign) pending
**Scope**: `domain/` (PerformanceSnapshot, GameLogEvent), `app/` (SimulationEngineImpl), `composeApp/` (StatisticsGraph, HUDLayer, GameScreen)

## Implementation Progress

| § | Description | Status |
|---|---|---|
| 1 | `PerformanceSnapshot` rework: three concrete fields replacing four zero-returning stubs | ✅ Done |
| 2 | `computeMetrics()` implementation in `SimulationEngineImpl`; `logger: GameLogger` constructor param | ✅ Done |
| 3 | `GameLogEvent.MetricsRecorded` emission; domain + app tests | ✅ Done |
| 4 | `StatisticsGraph` composable using `compose-charts` `LineChart` | ✅ Done |
| 5 | Replace `LineChart` with custom `Canvas` rolling chart; remove `compose-charts`; pass `frameNs` through `HUDLayer` | ⬜ Pending |

**Notes on §4**: the compose-charts implementation renders a static chart that visually jumps on every new `RenderFrame`. §5 replaces it entirely with a native-refresh-rate rolling chart. The `Animatable(1f)` workaround and the progress-pinning logic added in §4 are not carried forward.

---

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
| Chart renderer | Custom `Canvas` composable — no chart library. `compose-charts` is removed. |
| Normalisation | Each series is normalised independently to `[0, 1]` over the visible window in the UI; raw latest values are shown in the legend. Keeps disparate magnitudes readable on one plot. |
| Logging | One `GameLogEvent.MetricsRecorded(snapshot)` emitted per tick — all three metric values printed on a single line by the desktop logger. |
| UI | Bottom-left, behind a minimal `STATS` toggle; default view stays uncluttered. No axes/grid/dots/popups. Smooth rolling scroll at display refresh rate. |
| Scroll sync | `frameNs` flows `GameScreen → HUDLayer → StatisticsGraph`. No second `withFrameNanos` loop — shares the existing vehicle-rendering loop. |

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

---

## StatisticsGraph rendering design

The chart is a native-refresh-rate rolling window, driven by the same `frameNs` source as `VehicleLayer`. No chart library is involved — rendering is a single `Canvas` composable.

### Data selection

`nextSnapshot.metricsHistory` is used as the sole data source. Because `metricsHistory` is already a series of completed-tick samples, the freshest element (`last()`) cannot be rendered with a correct Catmull-Rom tangent — its lookahead (the next tick's value) is unknown. The curve is therefore drawn over `dropLast(1)` with `last()` used only as the lookahead for the final tangent:

```
curve points  = nextSnapshot.metricsHistory.dropLast(1)   // P[0..N-1]
CR lookahead  = nextSnapshot.metricsHistory.last()         // P[N] — tangent only, not plotted
```

**Stability guarantee**: when the next tick fires, P[N] becomes an interior point and its tangent is recomputed as `0.5 * (P[N+1] – P[N-1])`. The segment P[N-2]→P[N-1] used `T[N-1] = 0.5 * (P[N] – P[N-2])` before the tick and keeps the same value after — P[N] has not changed. No previously rendered segment ever changes shape.

### Smoothing

Raw per-tick samples are noisy. A trailing simple moving average (SMA) is applied to each series independently, after data selection and before normalisation:

```
smoothed[i] = mean(raw[max(0, i – W + 1) .. i])
```

Window size `W = METRICS_SMOOTHING_WINDOW` — a `composeApp`-local UI constant (not in `BalanceConfig`; smoothing is a display concern, not a simulation parameter). Starting value: `10` (= 5 in-game seconds at 2 ticks/sec).

The lookahead point P[N] used for the final Catmull-Rom tangent is also smoothed using the same window, treating it as the (N+1)-th element:

```
smoothedLookahead = mean(raw[max(0, N – W + 1) .. N])
```

The legend always shows the raw `nextSnapshot.metricsHistory.last()` value — not the smoothed value — so the readout reflects the most recent measurement rather than the average.

### Catmull-Rom curve

Standard centripetal Catmull-Rom, drawn as a `Path` on the `Canvas`:

- Interior tangent: `T[i] = 0.5 * (P[i+1] – P[i-1])`
- First-point tangent: `T[0] = 0.5 * (P[1] – P[0])` (half-step — minimises shape change if points are ever prepended)
- Last-point tangent: `T[N-1] = 0.5 * (smoothedLookahead – P[N-2])` using the smoothed lookahead above

Each series is normalised to `[0, 1]` independently after smoothing and before curve construction (flat series → 0.5).

### Scroll

The curve is translated left by `t × tickWidthPx` on every display frame, where `t = (frameNs – renderFrame.lastTickNs) / renderFrame.tickIntervalNs` clamped to `[0, 1]`. The canvas clips the right edge; the trailing gap (up to `tickWidthPx` wide at `t ≈ 1`) is background colour and is by design — the chart is one completed tick behind.

### `frameNs` wiring

`GameScreen` already drives a `withFrameNanos` loop (T023). `frameNs` is passed as a new parameter:

```
GameScreen(frameNs) → HUDLayer(frameNs) → StatisticsGraph(renderFrame, frameNs)
```

`StatisticsGraph` computes `t` locally; no second loop is created.

### Minimum data requirement

`dropLast(1)` must leave at least 2 points to form one curve segment, so the chart requires `metricsHistory.size ≥ 3`. Fewer samples → "Collecting data…" fallback (unchanged behaviour).

---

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
- **IV. ≤2 modules / new dependency**: touches domain + app + composeApp. Justification — a live metrics feature is inherently full-stack; the three modules map directly to the three architecture layers. No new dependencies — `compose-charts` is removed; the renderer is a plain `Canvas` composable.
- **V. Testability**: `computeMetrics()` is a pure function; domain tests run without UI or emulator.
- **VI. 60 FPS**: chart renders on every display frame via the existing `withFrameNanos` loop in `GameScreen` — no second loop, no library animation overhead. Curve construction is O(history window) per frame, bounded by `performanceHistorySize`.

## Edge cases handled

- No moving vehicles → `avgVelocity = 0f`, `carCount = 0`.
- No intersection input nodes → `avgQueueLength = 0f`.
- Empty queues at all approaches → `avgQueueLength = 0f`.
- Constant series (min == max over visible window) → drawn as flat mid-height line (avoids ÷0 in normalisation).
- Fewer than 3 samples in `metricsHistory` (fewer than 2 after `dropLast(1)`) → no curve possible; graph shows "Collecting data…".

---

## Files Changed

| File | Change | Status |
|---|---|---|
| `domain/src/commonMain/kotlin/syncro/domain/metrics/PerformanceSnapshot.kt` | Three concrete fields replacing four zero-returning stubs | ✅ |
| `domain/src/commonMain/kotlin/syncro/domain/simulation/GameLogEvent.kt` | Add `MetricsRecorded(snapshot: PerformanceSnapshot)` | ✅ |
| `domain/src/commonTest/kotlin/syncro/domain/metrics/PerformanceSnapshotTest.kt` | `carCount`, `avgVelocity`, `avgQueueLength` unit tests | ✅ |
| `app/src/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt` | `computeMetrics()` implementation; `logger: GameLogger` constructor param; emit `MetricsRecorded` | ✅ |
| `app/src/commonTest/kotlin/syncro/app/game/SimulationEngineImplTest.kt` | History growth, cap, and `MetricsRecorded` emission tests | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/hud/StatisticsGraph.kt` | Initial compose-charts implementation (§4); rewrite to Canvas rolling chart (§5) | ✅ → ⬜ |
| `composeApp/src/commonMain/kotlin/syncro/ui/hud/HUDLayer.kt` | Add `frameNs: Long` parameter; pass through to `StatisticsGraph` | ⬜ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt` | Pass `frameNs` to `HUDLayer` | ⬜ |
| `gradle/libs.versions.toml` | Remove `compose-charts` version entry | ⬜ |
| `composeApp/build.gradle.kts` | Remove `compose-charts` dependency | ⬜ |
