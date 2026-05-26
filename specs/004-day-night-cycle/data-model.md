# Data Model: Day-Night Cycle and Tour-Based Gameplay

**Branch**: `004-day-night-cycle` | **Date**: 2026-05-24

## Modified Entities

### DayPhase (extend existing enum)

**File**: `domain/.../simulation/DayPhase.kt`  
**Change**: Add three new values; update `of()` companion.

```kotlin
enum class DayPhase {
    EARLY_MORNING,  // 06:00–07:00
    MORNING_RUSH,   // 07:00–09:00  [existing]
    MIDDAY,         // 09:00–14:00  [existing, now 9–14 only]
    MIDDAY_RUSH,    // 14:00–16:00  [existing]
    AFTERNOON,      // 16:00–17:00  [new]
    EVENING_RUSH,   // 17:00–21:00  [existing, extended to 21:00]
    LATE_EVENING,   // 21:00–00:00  [new]
    NIGHT;          // retained for backward compat — not used in tour flow
}
```

`of()` updated to emit correct values for 6–7 (EARLY_MORNING), 16–17 (AFTERNOON), 17–21 (EVENING_RUSH), 21–0 (LATE_EVENING).

---

### TopologyGraph (extend existing data class)

**File**: `domain/.../city/Topology.kt`  
**Change**: Add one precomputed field.

```kotlin
data class TopologyGraph(
    // ... existing fields unchanged ...
    val buildingEntrancesMap: Map<BuildingId, List<CellPos>> = emptyMap(),  // NEW: inverse of entranceMap
)
```

`TopologyBuilder.build()` populates `buildingEntrancesMap` by inverting `entranceMap`.

---

### VehicleState.Moving (extend existing sealed variant)

**File**: `domain/.../vehicle/VehicleState.kt`  
**Change**: Add `velocity: Int` with default 1.

```kotlin
data class Moving(
    val position: CellPos,
    val velocity: Int = 1,  // NS-model initial velocity when vehicle is placed on graph
) : VehicleState
```

Default of 1 is backward-compatible with all existing construction sites.

---

### BalanceConfig (extend existing data class)

**File**: `domain/.../simulation/BalanceConfig.kt`  
**Changes**:
- Replace `buildingTypeWeights: Map<String, Float>` with `typeWeightsByPhase`
- Add `departureParamsByPhase`

```kotlin
// REMOVE: val buildingTypeWeights: Map<String, Float> = defaultBuildingWeights()

// ADD:
val departureParamsByPhase: Map<DayPhase, DepartureParameters> = defaultDepartureParams(),
val typeWeightsByPhase: Map<DayPhase, Map<BuildingType, Float>> = defaultTypeWeights(),
```

Default departure probabilities satisfy FR-005 (rush ≥ 3× non-rush) and FR-006 (LATE_EVENING = 0.0):

| DayPhase | departureProbabilityPerBuilding |
|---|---|
| EARLY_MORNING | 0.05 |
| MORNING_RUSH | 0.25 |
| MIDDAY | 0.08 |
| MIDDAY_RUSH | 0.24 |
| AFTERNOON | 0.08 |
| EVENING_RUSH | 0.24 |
| LATE_EVENING | 0.00 |
| NIGHT | 0.00 |

Type weights for new phases (EARLY_MORNING, AFTERNOON, LATE_EVENING) added alongside existing ones. EVENING_RUSH weights must satisfy FR-009: Residential + MultiLevelGarage combined > sum of Office + ShoppingMall + CarDealership.

---

### City (extend existing data class)

**File**: `domain/.../city/City.kt`  
**Changes**: Add `gaussianSpatialMap` field; add `revealExpansion()` method.

```kotlin
data class City internal constructor(
    val tiles: Map<TilePos, TileType>,
    val topology: TopologyGraph,
    val buildings: Map<BuildingId, Building>,
    val day: Int,
    val gaussianSpatialMap: GaussianSpatialMap,  // NEW: precomputed at construction
) {
    companion object {
        fun create(
            tiles: Map<TilePos, TileType>,
            buildings: Map<BuildingId, Building>,
            day: Int,
            config: BalanceConfig = BalanceConfig(),
        ): City = City(
            tiles = tiles,
            topology = TopologyBuilder(tiles, buildings, config).build(),
            buildings = buildings,
            day = day,
            gaussianSpatialMap = GaussianSpatialMap.compute(tiles, config),  // NEW
        )
    }

    // NEW: merges expansion, rebuilds topology, returns new immutable City
    fun revealExpansion(expansion: CityExpansion, config: BalanceConfig = BalanceConfig()): City {
        val newTiles = tiles + expansion.newTiles
        val newBuildings = buildings + expansion.newBuildings.associateBy { it.id }
        return create(newTiles, newBuildings, day, config)
    }
}
```

---

### CityGenerator (extend existing interface)

**File**: `domain/.../city/CityGenerator.kt`  
**Change**: Add `generateExpansion()` method with a default empty implementation.

```kotlin
interface CityGenerator {
    fun generate(): City
    fun generateExpansion(current: City): CityExpansion = CityExpansion.empty()  // default: no-op
}
```

The default implementation means existing `HardCodedCityGenerator` (which extends `CityGenerator`) automatically gets the no-op expansion without needing a code change; an explicit override can be added for clarity.

---

## New Entities

### GameTourPhase

**File**: `domain/.../simulation/GameTourPhase.kt`  
**Package**: `syncro.domain.simulation`

```kotlin
sealed class GameTourPhase {
    data class DaySimulation(val dayPhase: DayPhase) : GameTourPhase()
    data object NightGeneration : GameTourPhase()
    data object NightUpgrade : GameTourPhase()
}
```

---

### DepartureParameters

**File**: `domain/.../simulation/DepartureParameters.kt`  
**Package**: `syncro.domain.simulation`

```kotlin
data class DepartureParameters(
    val departureProbabilityPerBuilding: Float,  // Bernoulli trial probability per building per tick
)
```

---

### GaussianSpatialMap

**File**: `domain/.../simulation/GaussianSpatialMap.kt`  
**Package**: `syncro.domain.simulation`

```kotlin
class GaussianSpatialMap private constructor(
    private val weights: Map<TilePos, Float>,
) {
    fun weightAt(pos: TilePos): Float = weights[pos] ?: 0f

    companion object {
        fun compute(tiles: Map<TilePos, TileType>, config: BalanceConfig): GaussianSpatialMap
    }
}
```

`compute()` derives bounding box from tile keys, computes `cityRadius = max(width, height) / 2.0`, derives `sigma = config.gaussianBaseSigmaTiles * (cityRadius / config.referenceRadiusTiles)`, and evaluates the 2D Gaussian at each tile position (centered on the bounding-box center). Values are not normalized — raw Gaussian output is used for weighted random sampling.

---

### GameLogger

**File**: `domain/.../simulation/GameLogger.kt`  
**Package**: `syncro.domain.simulation`

```kotlin
interface GameLogger {
    fun log(event: GameLogEvent)
}
```

Note: distinct from `syncro.app.util.GameLogger` (an object for debug string output). This is a structured event interface in the domain layer.

---

### GameLogEvent

**File**: `domain/.../simulation/GameLogEvent.kt`  
**Package**: `syncro.domain.simulation`

```kotlin
sealed class GameLogEvent {
    data class DestinationSelected(
        val vehicleId: VehicleId,
        val originBuildingId: BuildingId,
        val destinationBuildingId: BuildingId,
        val dayPhase: DayPhase,
    ) : GameLogEvent()

    data class DestinationSelectionFailed(
        val vehicleId: VehicleId,
        val originBuildingId: BuildingId,
        val dayPhase: DayPhase,
        val reason: SelectionFailureReason,
    ) : GameLogEvent()

    data class DeparturePlanned(
        val vehicleId: VehicleId,
        val sourceBuildingId: BuildingId,
        val exitCellPos: CellPos,
        val destinationBuildingId: BuildingId,
        val dayPhase: DayPhase,
    ) : GameLogEvent()

    data class DepartureAborted(
        val buildingId: BuildingId,
        val reason: DepartureAbortReason,
        val dayPhase: DayPhase,
    ) : GameLogEvent()
}
```

---

### DepartureAbortReason

**File**: `domain/.../simulation/DepartureAbortReason.kt`  
**Package**: `syncro.domain.simulation`

```kotlin
enum class DepartureAbortReason {
    NO_EXIT_CELL,    // all exit cells for the building are occupied
    NO_DESTINATION,  // VehicleDestinationSelector returned null
    NO_ROUTE,        // TopologyGraph.shortestPath returned null
}
```

---

### SelectionFailureReason

**File**: `domain/.../simulation/SelectionFailureReason.kt`  
**Package**: `syncro.domain.simulation`

```kotlin
enum class SelectionFailureReason {
    NO_VALID_CANDIDATES,  // city has no buildings other than the origin
}
```

---

### NoOpGameLogger

**File**: `domain/.../simulation/NoOpGameLogger.kt`  
**Package**: `syncro.domain.simulation`

```kotlin
object NoOpGameLogger : GameLogger {
    override fun log(event: GameLogEvent) = Unit
}
```

---

### VehicleDestinationSelector

**File**: `domain/.../vehicle/VehicleDestinationSelector.kt`  
**Package**: `syncro.domain.vehicle`

```kotlin
class VehicleDestinationSelector(
    private val logger: GameLogger,
    private val random: Random,
) {
    fun select(
        vehicleId: VehicleId,
        originBuildingId: BuildingId,
        dayPhase: DayPhase,
        buildings: Map<BuildingId, Building>,
        typeWeights: Map<BuildingType, Float>,       // from BalanceConfig.typeWeightsByPhase[dayPhase]
        gaussianMap: GaussianSpatialMap,
    ): BuildingId?
}
```

Algorithm: for each building ≠ origin, compute `weight = typeWeights[building.type] * gaussianMap.weightAt(building.primaryTilePos)`. If total weight = 0 (no candidates), log `DestinationSelectionFailed(NO_VALID_CANDIDATES)` and return null. Otherwise, perform weighted random selection, log `DestinationSelected`, return the chosen `BuildingId`.

**Note**: `Building` needs a `primaryTilePos: TilePos` accessor. `building.occupiedTiles.first()` is acceptable as the primary tile for Gaussian lookup until a dedicated field is added.

---

### DepartureDecision

**File**: `domain/.../vehicle/DepartureDecision.kt`  
**Package**: `syncro.domain.vehicle`

```kotlin
data class DepartureDecision(
    val vehicleId: VehicleId,
    val sourceBuildingId: BuildingId,
    val exitCellPos: CellPos,
    val destinationBuildingId: BuildingId,
    val destinationCellPos: CellPos,   // exact entrance cell chosen by shortestPath
    val route: List<EdgeId>,
)
```

When the simulation layer consumes this on the following tick, the vehicle transitions from `Parked` to `Moving(position = exitCellPos, velocity = 1)` and `Vehicle.currentDestination` is set to `destinationCellPos`. The `destinationCellPos` is taken directly from `ShortestPathResult.destination` so it is guaranteed to be the last cell of `route`; callers must not re-derive it from `buildingEntrancesMap`.

---

### VehicleDepartureScheduler

**File**: `domain/.../vehicle/VehicleDepartureScheduler.kt`  
**Package**: `syncro.domain.vehicle`

```kotlin
class VehicleDepartureScheduler(
    private val destinationSelector: VehicleDestinationSelector,
    private val logger: GameLogger,
    private val random: Random,
) {
    fun schedule(
        dayPhase: DayPhase,
        departureParams: DepartureParameters,
        buildings: Map<BuildingId, Building>,
        parkedVehiclesByBuilding: Map<BuildingId, List<Vehicle>>,
        topology: TopologyGraph,
        typeWeights: Map<BuildingType, Float>,
        gaussianMap: GaussianSpatialMap,
        occupiedCells: Set<CellPos>,                   // currently occupied cells on graph
    ): List<DepartureDecision>
}
```

For each building that has at least one entry in `parkedVehiclesByBuilding`: run one Bernoulli trial with `p = departureParams.departureProbabilityPerBuilding`. On success, execute three-step plan:
1. Select an unoccupied exit cell from `topology.exitMap[buildingId]`.
2. Select a destination building via `VehicleDestinationSelector`.
3. Call `topology.shortestPath(exitCell, topology.buildingEntrancesMap[destination])` → `ShortestPathResult`. Store `result.route` as `DepartureDecision.route` and `result.destination` as `DepartureDecision.destinationCellPos`.

Produces at most one `DepartureDecision` per building per call. Holds no mutable state.

---

### CityExpansion

**File**: `domain/.../city/CityExpansion.kt`  
**Package**: `syncro.domain.city`

```kotlin
data class CityExpansion(
    val expansionId: String,
    val newTiles: Map<TilePos, TileType>,
    val newBuildings: List<Building>,
) {
    companion object {
        fun empty(id: String = "") = CityExpansion(id, emptyMap(), emptyList())
    }
}
```

Does NOT carry a `TopologyGraph` — topology derivation is always `City`'s responsibility (spec 003 FR-001).

---

### NoOpCityExpansionGenerator

**File**: `domain/.../city/NoOpCityExpansionGenerator.kt`  
**Package**: `syncro.domain.city`

```kotlin
class NoOpCityExpansionGenerator(private val delegate: CityGenerator) : CityGenerator by delegate {
    override fun generateExpansion(current: City): CityExpansion = CityExpansion.empty()
}
```

---

### DayCycleOrchestrator

**File**: `app/.../game/DayCycleOrchestrator.kt`  
**Package**: `syncro.app.game`

```kotlin
class DayCycleOrchestrator(
    private val cityGenerator: CityGenerator,
    private val logger: GameLogger,
    scope: CoroutineScope,
    config: BalanceConfig = BalanceConfig(),
) {
    val tourPhase: StateFlow<GameTourPhase>

    // Called by game loop / GameViewModel on each tick
    fun onTick(time: GameTime, vehicles: List<Vehicle>): OrchestratorResult

    // Player triggers end of night — no-op if not in NightUpgrade
    fun endNight(): Boolean

    // Retrieve the pending expansion produced during NightGeneration
    fun pendingExpansion(): CityExpansion?
}

data class OrchestratorResult(
    val newTourPhase: GameTourPhase,
    val vehiclesToPark: List<VehicleId>,   // vehicles to force-park at 0:00
    val vehiclesToCreate: List<Vehicle>,   // new vehicles on morning transition
)
```

**State machine**:
```
DaySimulation(EARLY_MORNING)
  → DaySimulation(MORNING_RUSH)    at 7:00
  → DaySimulation(MIDDAY)          at 9:00
  → DaySimulation(MIDDAY_RUSH)     at 14:00
  → DaySimulation(AFTERNOON)       at 16:00
  → DaySimulation(EVENING_RUSH)    at 17:00
  → DaySimulation(LATE_EVENING)    at 21:00
  → NightGeneration                at 0:00 (force-park in-transit vehicles; call generateExpansion)
  → NightUpgrade                   immediately after generation completes
  → DaySimulation(EARLY_MORNING)   on endNight() call (reveal expansion; create new vehicles)
```

## Entity Relationships

```
BalanceConfig
  ├── departureParamsByPhase: Map<DayPhase, DepartureParameters>
  └── typeWeightsByPhase: Map<DayPhase, Map<BuildingType, Float>>

City
  ├── tiles: Map<TilePos, TileType>
  ├── buildings: Map<BuildingId, Building>
  │     └── each Building.type: BuildingType
  ├── topology: TopologyGraph
  │     ├── exitMap: Map<BuildingId, List<CellPos>>
  │     ├── entranceMap: Map<CellPos, BuildingId>
  │     └── buildingEntrancesMap: Map<BuildingId, List<CellPos>>  [NEW]
  └── gaussianSpatialMap: GaussianSpatialMap  [NEW]

VehicleDepartureScheduler (stateless, per-tick)
  ├── reads: buildings (type/entrances), parkedVehiclesByBuilding, topology, gaussianMap, typeWeights
  ├── uses: VehicleDestinationSelector → BuildingId?
  └── produces: List<DepartureDecision>

DepartureDecision
  → consumed by simulation layer → Vehicle transitions Parked → Moving(velocity=1)

DayCycleOrchestrator (app layer)
  ├── owns: GameTourPhase StateFlow
  ├── calls: CityGenerator.generateExpansion() during NightGeneration
  └── returns: OrchestratorResult per tick (new tour phase, vehicles to park/create)
```
