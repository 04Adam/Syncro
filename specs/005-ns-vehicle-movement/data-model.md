# Data Model: NS Model Vehicle Movement and Rendering

**Branch**: `005-ns-vehicle-movement` | **Date**: 2026-05-25

---

## Domain Layer Changes (`domain/`)

### VehicleState — Modified

```kotlin
// Before (spec 004):
sealed interface VehicleState {
    data class Parked(val buildingId: BuildingId, val dwellRemainingTicks: Int) : VehicleState
    data class Moving(val position: CellPos, val velocity: Int = 1) : VehicleState
    data object Gridlocked : VehicleState  // REMOVED by spec 005
}

// After (spec 005):
sealed interface VehicleState {
    data class Parked(val buildingId: BuildingId, val dwellRemainingTicks: Int) : VehicleState
    data class Moving(
        val position: CellPos,
        val velocity: Int = 1,
        val stationaryTicks: Int = 0,
        val remainingRoute: List<EdgeId>,
    ) : VehicleState
    // Gridlocked removed — velocity = 0 in Moving represents a gridlocked vehicle
}
```

**Invariants enforced by VehicleMovementEngine**:
- `velocity` ∈ [0, BalanceConfig.vMax.toInt()]
- `remainingRoute` is non-empty; `remainingRoute[0] == position.edgeId`
- `stationaryTicks ≥ 0`; reset to 0 on any forward movement; incremented by 1 when blocked

### VehicleMovementEngine — New (domain interface)

```kotlin
// domain/src/commonMain/kotlin/syncro/domain/simulation/VehicleMovementEngine.kt
interface VehicleMovementEngine {
    fun tick(
        state: SessionState,
        topology: TopologyGraph,
        random: Random,
    ): SessionState
}
```

**Responsibilities**:
- Execute the 4-step NS pass atomically for all Moving vehicles (FR-007)
- Compute cross-edge gap using `remainingRoute` and `topology.cellPosIndex` (FR-003)
- Apply intersection admission by NS cell-occupancy only; place TODO comments for signal checks (FR-004)
- Resolve output-node conflicts by deterministic round-robin on `VehicleId` (FR-006)
- Transition arriving vehicles to `Parked` via `topology.entranceMap` (FR-012)
- Maintain `stationaryTicks`; check `gridlockVehicleThresholdTicks` / `gridlockCityThresholdPercent` (FR-014)

**Test entry point**: `./gradlew :domain:check` — no UI or platform dependencies (FR-032)

---

## App Layer Changes (`app/`)

### SimulationEngineImpl — Expanded

```kotlin
// app/src/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt
class SimulationEngineImpl(
    private val clock: GameClock,
    private val orchestrator: DayCycleOrchestrator,   // NEW dependency
    private val movementEngine: VehicleMovementEngine, // NEW dependency
    private val topology: TopologyGraph,               // NEW dependency
    private val random: Random,                        // NEW dependency
) : SimulationEngine {
    override fun tick(current: SessionState): SessionState {
        val newTime = clock.tick()
        var state = current.copy(time = newTime)

        // FR-035: orchestrator runs before movement engine
        val orchestratorResult = orchestrator.onTick(state.time, state.vehicles)
        state = applyOrchestratorResult(state, orchestratorResult)

        // NS pass — newly created vehicles participate with velocity = 1 (FR-013)
        state = movementEngine.tick(state, topology, random)

        return state
    }

    override fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean {
        val active = state.vehicles.filter { it.state is VehicleState.Moving }
        if (active.isEmpty()) return false
        val gridlocked = active.count {
            (it.state as VehicleState.Moving).stationaryTicks >= config.gridlockVehicleThresholdTicks
        }
        return gridlocked.toFloat() / active.size >= config.gridlockCityThresholdPercent
    }
}
```

**`applyDepartures` contract**: when transitioning a vehicle from `Parked` to `Moving`, `Vehicle.currentDestination` must be set to `decision.destinationCellPos` — the exact cell returned by `shortestPath` and stored in the `DepartureDecision`. It must **not** be re-derived from `topology.buildingEntrancesMap[decision.destinationBuildingId].firstOrNull()`, which may return a different entrance cell than the one Dijkstra chose, causing the vehicle to miss its destination.

---

## UI Layer Changes (`composeApp/commonMain`)

### LaneGeometry — New

```kotlin
// composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometry.kt
data class PathPoint(val progression: Float, val x: Float, val y: Float, val heading: Float)

data class LaneGeometry(
    val edgeId: EdgeId,
    val points: List<PathPoint>,  // sorted by progression ascending
) {
    fun interpolate(progression: Float): PathPoint  // linear interp between surrounding points
}
```

**Per tile type**:
| Tile type | Path shape | Implementation |
|---|---|---|
| StraightH / StraightV | Straight line | 2 PathPoints (t=0, t=1) |
| TurnNE/NW/SE/SW (outer lane) | 90° circular arc, large radius | Sampled points |
| TurnNE/NW/SE/SW (inner lane) | 90° circular arc, small radius | Sampled points |
| IntersectionX/T straight-through | Straight line | 2 PathPoints |
| IntersectionX/T right-turn | 90° arc (inner radius) | Sampled points |
| IntersectionX/T left-turn | 90° arc (outer radius) | Sampled points |
| Roundabout | Circular arc | Sampled points |

**Internal path cells** (return `null` from `cellPosToTileLocation`): renderer derives
`TilePos` from the edge's intersection and progression from `cell / edge.cellCount`.

### BuildingSideDirection — New

```kotlin
// composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometry.kt
enum class BuildingSideDirection { LEFT, RIGHT }

// Precomputed map: CellPos (entrance cell) → BuildingSideDirection
// Built during LaneGeometry construction; used only by arrival/departure animations
```

### VehicleRenderConfig — New

```kotlin
// composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleRenderConfig.kt
object VehicleRenderConfig {
    const val ASPECT_RATIO = 2.0f
    const val CORNER_RADIUS_FRACTION = 0.2f   // fraction of vehicle width
    const val SHADOW_OFFSET_FRACTION = 0.08f
    const val SHADOW_OPACITY = 0.35f
    const val HEADLIGHT_RADIUS_FRACTION = 0.10f
    const val SCALE_TILES = 0.40f              // vehicle length = 40% of tile size
    val DEFAULT_COLOR = Color(0xFF_4A90E2.toInt())
    const val VELOCITY_TO_TANGENT_SCALE = 1.0f // tunable; scales NS velocity → Hermite tangent
}
```

---

## BalanceConfig — No Changes

All required fields already present:

| Field | Type | Default | Used by |
|---|---|---|---|
| `vMax` | Float | 5f | NS acceleration cap |
| `dawdlingProbability` | Float | 0.1f | NS dawdling step |
| `gridlockVehicleThresholdTicks` | Int | 300 | Per-vehicle gridlock threshold |
| `gridlockCityThresholdPercent` | Float | 0.6f | City-level game-over fraction |

---

## Existing Types Consumed (no changes)

| Type | Location | Used for |
|---|---|---|
| `CellPos(edgeId, cell)` | domain/city | Vehicle position |
| `EdgeId` | domain/city | Route and edge identity |
| `TileLocation(tilePos, edgeId, progression)` | domain/city | Rendering position lookup |
| `TopologyGraph` | domain/city | Cell occupancy, entrance map, node traversal |
| `TopologyEdge(id, from, to, cellCount, isIntersectionPath)` | domain/city | Gap computation |
| `TopologyIntersection(inputs, outputs, internalPaths, ...)` | domain/city | Node routing |
| `DepartureDecision(vehicleId, ..., destinationCellPos, route)` | domain/vehicle | Route + exact entrance cell at departure |
| `RenderFrame(prevSnapshot, nextSnapshot, lastTickNs, tickIntervalNs)` | app/game | Snapshot pair for renderer |
