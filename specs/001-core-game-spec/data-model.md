# Data Model: Core Game — Syncro

**Branch**: `001-core-game-spec` | **Date**: 2026-05-22
**Module**: `domain/src/commonMain/kotlin/syncro/domain/`

All entities are immutable (`data class` / `sealed interface`). Mutable state lives only in
`GameViewModel` (app layer) via `MutableStateFlow<GameState>`. ID types are `@JvmInline
value class` wrappers over `String` to prevent accidental mixing.

---

## Identity Types

```kotlin
@JvmInline value class NodeId(val value: String)         // topology graph node (intersection port)
@JvmInline value class EdgeId(val value: String)         // topology graph edge (lane or path)
@JvmInline value class IntersectionId(val tilePos: TilePos)
@JvmInline value class BuildingId(val value: String)
@JvmInline value class VehicleId(val value: String)
@JvmInline value class GreenwayId(val value: String)
@JvmInline value class EventId(val value: String)
```

---

## Tile Grid

### TilePos

```kotlin
data class TilePos(val col: Int, val row: Int)
```

### CardinalDir

```kotlin
enum class CardinalDir { N, S, E, W }
```

### TileType

The city is a rectangular grid of tiles. Each tile has exactly one type.

```kotlin
sealed interface TileType {
    data object StraightH : TileType  // horizontal straight road (E↔W)
    data object StraightV : TileType  // vertical straight road (N↔S)
    data object TurnNE : TileType     // curve connecting N and E sides
    data object TurnNW : TileType     // curve connecting N and W sides
    data object TurnSE : TileType     // curve connecting S and E sides
    data object TurnSW : TileType     // curve connecting S and W sides
    data object IntersectionX : TileType
    data class IntersectionT(val missingArm: CardinalDir) : TileType
    data object Roundabout : TileType
    data object BuildingPart : TileType  // visual only; no topology contribution
    data object Empty : TileType
    // TODO: river and other non-road blocked tiles
}
```

---

## Topology Graph

The topology graph is derived from the tile grid whenever the city changes. It is the
structure used for A* routing and Nagel–Schreckenberg simulation.

### Nodes

Nodes are the input and output ports of intersection tiles. An X intersection has 4 inputs
and 4 outputs (one per cardinal side). A T intersection has 3 of each. Road tiles
(straight, turn) are not nodes — they contribute cells to the edges that span between
intersection nodes.

```kotlin
data class TopologyNode(
    val id: NodeId,
    val intersectionId: IntersectionId,  // which intersection this port belongs to
    val direction: CardinalDir,          // which side of the tile
    val isInput: Boolean,                // true = arriving traffic; false = departing traffic
)
```

### Edges

Every directed edge is a sequence of Nagel–Schreckenberg cells. The cell count is
hard-coded per tile type and direction (e.g., a turn tile has fewer cells on the inner
lane than the outer lane). Cell 0 is adjacent to the edge's source node.

```kotlin
data class TopologyEdge(
    val id: EdgeId,
    val from: NodeId,
    val to: NodeId,
    val cellCount: Int,
    val isIntersectionPath: Boolean,  // true = internal path; false = road lane between intersections
)
```

Two kinds of edges exist:
- **Road lane**: spans one or more road tiles between two intersection nodes. Its cell count
  is the sum of per-tile cell counts for that direction.
- **Intersection path**: a path within a single intersection tile (e.g., one of 12 paths
  through an X intersection). These have their own cell counts.

Because both road lanes and intersection paths are edges, vehicle position is uniformly
`CellPos(edgeId, cell)` everywhere in the simulation.

### Intersections

```kotlin
data class TopologyIntersection(
    val id: IntersectionId,
    val inputs: Map<CardinalDir, NodeId>,
    val outputs: Map<CardinalDir, NodeId>,
    val internalPaths: Set<EdgeId>,
    // Hard-coded by tile type at graph derivation time; never changes regardless of upgrade tier.
    // Roundabouts have exactly one phase with all internalPaths in greenPaths.
    val phases: List<SignalPhase>,
    // Pairs of internal paths that cannot be simultaneously active. Empty for roundabouts.
    val conflicts: Set<Pair<EdgeId, EdgeId>>,
    val signalTier: SignalTier,            // controls how currentPhaseIndex advances
    val automations: Set<IntersectionAutomation>,
    val currentPhaseIndex: Int = 0,
    val phaseElapsedTicks: Int = 0,
)
```

The `conflicts` set encodes the intersection's conflict matrix. A vehicle that wants to enter
path A is blocked if any vehicle currently occupies a path B that conflicts with A.
Roundabouts have an empty `conflicts` set; the NS model's cell-occupancy rule handles all
vehicle conflicts at roundabout entry.

### TopologyGraph

```kotlin
data class TopologyGraph(
    val nodes: Map<NodeId, TopologyNode>,
    val edges: Map<EdgeId, TopologyEdge>,
    val intersections: Map<IntersectionId, TopologyIntersection>,
)
```

---

## Vehicle Position

```kotlin
// A discrete cell on a directed topology edge.
data class CellPos(val edgeId: EdgeId, val cell: Int)
```

Every vehicle position — on a road lane or inside an intersection — is a `CellPos`.
The topology graph encodes which cells are road lanes and which are intersection paths
via `TopologyEdge.isIntersectionPath`. A* operates on the topology graph directly.

---

## City

```kotlin
data class City(
    val tiles: Map<TilePos, TileType>,
    val topology: TopologyGraph,
    val buildings: Map<BuildingId, Building>,
    val day: Int,
)
```

The bounding box is derived on demand from `tiles.keys` — e.g. `tiles.keys.minOf { it.col }`.
Keeping it out of the domain model keeps `City` correct under expansion in any direction,
including toward negative coordinates.

---

## Buildings

### BuildingType

```kotlin
sealed interface BuildingType {
    data object Residential : BuildingType
    data object Office : BuildingType
    data object ShoppingMall : BuildingType
    data object MultiLevelGarage : BuildingType
    data object CarDealership : BuildingType
}
```

### Building

Buildings occupy `BuildingPart` tiles on the grid (visual sizing is a procedural-generator
concern). For traffic logic, only the building's entrance tiles matter.

```kotlin
data class Building(
    val id: BuildingId,
    val type: BuildingType,
    // neighbouring road tiles where vehicles enter or exit this building;
    // stored as TilePos so CityGenerator can produce them before the topology graph exists.
    // The corresponding CellPos values are derived from these TilePos values after
    // TopologyGraph construction and used by the simulation layer.
    val entrances: List<TilePos>,
)
```

Invariant: A building MUST NOT release a vehicle if there are no vehicles parked there (determined from the live vehicle list, not a cached field).

---

## Vehicles

### VehicleState

```kotlin
sealed interface VehicleState {
    data class Parked(
        val buildingId: BuildingId,
        val dwellRemainingTicks: Int,
    ) : VehicleState

    data class Moving(val position: CellPos) : VehicleState

    data object Gridlocked : VehicleState
}
```

State transitions:
```
Parked(dwell=0)  → Moving    (morning departure or dwell expires)
Moving           → Parked    (vehicle reaches its currentDestination CellPos)
Moving           → Gridlocked (position unchanged for BalanceConfig.gridlockVehicleThresholdTicks)
Gridlocked       → (game-over check)
```

"Queued" is not a separate state — a vehicle that cannot advance simply stays in its
current cell. The Nagel–Schreckenberg model handles this naturally.

### Vehicle

```kotlin
data class Vehicle(
    val id: VehicleId,
    val homeBuilding: BuildingId,
    val currentDestination: CellPos,  // entrance cell (CellPos derived from destination building's entrance TilePos via TopologyGraph); vehicle disappears on arrival
    val state: VehicleState,
    val isEmergency: Boolean = false,
)
```

---

## Signal Control

### SignalTier

Controls how the active phase is selected. The available phase set is **hard-coded by
tile type** and is stored in `TopologyIntersection.phases`; it never changes regardless
of automation tier. `SignalTier.Uncontrolled` does not exist — intersections always have
at least one phase.

```kotlin
sealed interface SignalTier {
    // Player directly selects which phase index is active via PlayerAction.SetActivePhase.
    data object ManualControl : SignalTier

    // Simulation cycles through phases automatically on configured tick durations.
    data class FixedTime(val phaseDurationOverrides: Map<String, Int> = emptyMap()) : SignalTier

    // Fixed-time cycling + skips phases with no queued vehicles.
    data class InductiveLoop(val phaseDurationOverrides: Map<String, Int> = emptyMap()) : SignalTier

    // Adaptive timing proportional to measured queue length per approach.
    data class TrafficCamera(val phaseDurationOverrides: Map<String, Int> = emptyMap()) : SignalTier
}

// Used in PlayerAction to identify target upgrade tier (excludes ManualControl — the starting tier).
enum class SignalTierType { FIXED_TIME, INDUCTIVE_LOOP, CAMERA }
```

### SignalPhase

A phase is one state in an intersection's hard-coded phase set. It grants right-of-way
to a subset of internal paths; only paths in `greenPaths` may accept new vehicles during
this phase. Roundabouts have exactly one phase with all internal paths in `greenPaths`.

```kotlin
data class SignalPhase(
    val id: String,
    val greenPaths: Set<EdgeId>,    // internal edges with right-of-way
    val greenDurationTicks: Int,
    val phaseOffset: Int = 0,       // tick offset into shared cycle; set by greenway algorithm
)
```

### IntersectionAutomation

```kotlin
sealed interface IntersectionAutomation {
    data object PhaseSkip : IntersectionAutomation
    data object PriorityMode : IntersectionAutomation
    data class GreenwayNode(
        val greenwayId: GreenwayId,
        val phaseOffset: Int,
    ) : IntersectionAutomation
}
```

---

## Greenways

A greenway is a set of signal-coordination implications. Each implication says: when
`triggerPath` receives green, `consequentPath` should receive green `tickOffset` ticks later.
The set of implications forms a directed acyclic structure across a road corridor.

```kotlin
data class GreenwayImplication(
    val triggerPath: EdgeId,
    val consequentPath: EdgeId,
    val tickOffset: Int,
)

data class Greenway(
    val id: GreenwayId,
    val implications: List<GreenwayImplication>,
    val cycleLength: Int,
)
```

---

## Game Clock & Day Phases

```kotlin
enum class DayPhase {
    MORNING_RUSH,   // 07:00–09:00
    MIDDAY,         // 09:00–14:00 and 16:00–17:00 (off-peak daytime; two non-contiguous windows)
    MIDDAY_RUSH,    // 14:00–16:00
    EVENING_RUSH,   // 17:00–20:00
    NIGHT           // 20:00–07:00
}

// GameTime is a pure domain record of in-game time — no real-world time, no speed multiplier.
// speedMultiplier lives in GameLoop (app layer); domain is speed-agnostic.
data class GameTime(
    val day: Int,
    val tick: Int,             // absolute NS tick within the current day (0 .. ticksPerInGameDay-1)
    val hourOfDay: Float,      // 0.0–24.0; derived from tick / ticksPerInGameDay * 24
    val phase: DayPhase,
)
```

```kotlin
// GameClock advances one NS tick at a time; it has no concept of real-world elapsed time.
// The app-layer GameLoop calls tick() at the configured rate (6–8 times/second at normal speed).
interface GameClock {
    val currentTime: GameTime
    fun tick(): GameTime       // advance by exactly one NS progression
}
```

---

## Events

```kotlin
sealed interface TrafficEvent {
    val id: EventId
    val startTime: GameTime

    data class EmergencyVehicle(
        override val id: EventId,
        override val startTime: GameTime,
        val vehicleId: VehicleId,
        val destination: BuildingId,
        val penaltyAccumulatedTicks: Int,
    ) : TrafficEvent

    data class Accident(
        override val id: EventId,
        override val startTime: GameTime,
        val blockedEdge: EdgeId,
        val durationRemainingTicks: Int,
        val cleanupInProgress: Boolean,
    ) : TrafficEvent
}
```

---

## Metrics

```kotlin
data class PerformanceSnapshot(
    val time: GameTime,
    val controlDelayTicks: Float,       // avg ticks lost per vehicle blocked at intersections
    val avgQueueLength: Float,          // avg vehicles unable to advance across intersections
    val throughputPerHour: Float,       // trips completed per in-game hour
    val avgCellOccupancyRatio: Float,   // avg (occupied cells / total cells) across all edges
)
```

---

## Upgrades & Economy

```kotlin
sealed interface GlobalUpgrade {
    data object PatientDrivers : GlobalUpgrade
    data object AccidentCleaning : GlobalUpgrade
}

sealed interface IntersectionUpgrade {
    data class SensorTierUpgrade(val newTier: SignalTier) : IntersectionUpgrade
    data object PhaseSkipAutomation : IntersectionUpgrade
    data object PriorityModeAutomation : IntersectionUpgrade
}

sealed interface RoadUpgrade {
    // TODO: define advancement-rate semantics when NS model parameters are tuned
    data class EdgeUpgrade(val edgeId: EdgeId) : RoadUpgrade
}

data class UpgradeInventory(
    val currency: Float,
    val ownedGlobalUpgrades: Set<GlobalUpgrade>,
    val intersectionUpgrades: Map<IntersectionId, Set<IntersectionUpgrade>>,
    val roadUpgrades: Set<RoadUpgrade>,
)
```

---

## Balance Configuration

```kotlin
@Serializable
data class BalanceConfig(
    // Tick-to-in-game-time mapping (domain-side only; real-world tick rate lives in GameLoop)
    // At 7 ticks/sec normal speed + 180 s/day → 1260 ticks/day
    val ticksPerInGameDay: Int = 1260,

    // Nagel–Schreckenberg physics (global; per-edge overrides deferred to road-upgrade branch)
    val vMax: Float = 5f,                 // max vehicle speed in cells per tick
    val dawdlingProbability: Float = 0.1f, // spontaneous deceleration probability (p)

    // City/vehicle growth rates (vehicle count must grow faster than city tile count)
    // Vehicle count polynomial: f(day) = vehicleCountBase + vehicleCountGrowthPerDay * day
    // Nightly addition = round(f(day) * rng(1 ± vehicleCountRngVariance)); f(0) = initial count
    val vehicleCountBase: Float = 20f,
    val vehicleCountGrowthPerDay: Float = 5f,
    val vehicleCountRngVariance: Float = 0.15f,
    val newTilesPerNight: Int = 2,        // approximate road tiles added per night

    // Economy
    val baseTripValue: Float = 10f,
    val metricEfficiencyWeight: Float = 0.5f,
    val dailyIncomeCap: Float = 500f,
    val escalationDampeningFactor: Float = 0.8f,
    val homeReturnBonus: Float = 5.0f,
    val rushHourSpawnMultiplier: Float = 3.0f,

    // Gridlock detection
    val gridlockCityThresholdPercent: Float = 0.6f,
    val gridlockCityThresholdTicks: Int = 100,
    val gridlockVehicleThresholdTicks: Int = 300,

    // Vehicle behaviour
    val vehicleDwellTimeTicks: Int = 300,
    val rerouteThresholdTicks: Int = 150,

    // Spatial destination probability — Gaussian in tile units
    val gaussianBaseSigmaTiles: Float = 20f,
    val referenceRadiusTiles: Float = 50f,
    val gaussianSigmaToRadiusRatio: Float = 0.4f,

    val buildingTypeWeights: Map<String, Float> = defaultBuildingWeights(),

    // Upgrade costs
    val costFixedTimeSignal: Int = 50,
    val costInductiveLoop: Int = 150,
    val costTrafficCamera: Int = 300,
    val costPhaseSkip: Int = 100,
    val costPriorityMode: Int = 200,
    val costPatientDrivers: Int = 500,
    val costAccidentCleaningPerUse: Int = 75,
    val costEdgeUpgrade: Int = 100,
)
```

---

## Session State (Serialisable Root)

```kotlin
data class SessionState(
    val city: City,
    val vehicles: List<Vehicle>,
    val greenways: List<Greenway>,
    val activeEvents: List<TrafficEvent>,
    val time: GameTime,
    val inventory: UpgradeInventory,
    val performanceHistory: List<PerformanceSnapshot>,
    val config: BalanceConfig,
    val randomSeed: Long,
    val totalPenaltyTicks: Int,
    val savedAt: Long,
)
```

---

## Top-Level Game State (App → UI)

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
    val phase: GamePhase,
)

data class ScoreSummary(
    val survivedHours: Float,
    val metricGrades: Map<String, Grade>,
)

enum class Grade { S, A, B, C, D, F }

sealed interface GamePhase {
    data object Playing : GamePhase
    data object Paused : GamePhase
    data object SkippingToMorning : GamePhase
    data class GameOver(val score: ScoreSummary) : GamePhase
}
```
