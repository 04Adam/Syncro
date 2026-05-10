# Data Model: Core Game — Syncro

**Branch**: `001-core-game-spec` | **Date**: 2026-05-11
**Module**: `domain/src/commonMain/kotlin/syncro/domain/`

All entities are immutable (`data class` / `sealed interface`). Mutable state lives only in
`GameViewModel` (app layer) via `MutableStateFlow<GameState>`. ID types are `@JvmInline
value class` wrappers over `String` or `Int` to prevent accidental mixing.

---

## Identity Types

```kotlin
@JvmInline value class IntersectionId(val value: String)
@JvmInline value class RoadSegmentId(val value: String)
@JvmInline value class BuildingId(val value: String)
@JvmInline value class VehicleId(val value: String)
@JvmInline value class GreenwayId(val value: String)
@JvmInline value class EventId(val value: String)
```

---

## Geometry

```kotlin
data class Vec2(val x: Float, val y: Float)
```

---

## City & Roads

### City
```kotlin
data class City(
    val intersections: Map<IntersectionId, Intersection>,
    val segments: Map<RoadSegmentId, RoadSegment>,
    val buildings: Map<BuildingId, Building>,
    val center: Vec2,
    val radius: Float,          // used to scale Gaussian sigma
    val day: Int
)
```

### RoadSegment
Each physical road is represented as **two directed** `RoadSegment` instances (one per
direction) sharing the same pair of endpoint intersections.

```kotlin
data class RoadSegment(
    val id: RoadSegmentId,
    val from: IntersectionId,
    val to: IntersectionId,
    val length: Float,           // world units; computed from node positions
    val speedLimit: Float,       // world units per in-game second
    val capacity: Int,           // max simultaneous vehicles on segment
    val currentOccupancy: Int,   // ≤ capacity; drives V/C ratio
    val isDiagonal: Boolean,
    val isBlocked: Boolean       // true during accident or redevelopment
)
```

Validation rule: `currentOccupancy ≥ 0`, `currentOccupancy ≤ capacity + 1`
(one over-capacity vehicle triggers queuing, not hard blocking).

### IntersectionType
```kotlin
sealed interface IntersectionType {
    data object X : IntersectionType          // 4-way
    data object T : IntersectionType          // 3-way (default 3-state phases)
    data object Roundabout : IntersectionType // yield/gap-acceptance only
}
```

### SignalTier
```kotlin
sealed interface SignalTier {
    data object Uncontrolled : SignalTier
    data class FixedTime(val phases: List<SignalPhase>) : SignalTier
    data class InductiveLoop(val phases: List<SignalPhase>) : SignalTier
    data class TrafficCamera(val phases: List<SignalPhase>) : SignalTier
}
```

Tier ordering for upgrades: `Uncontrolled → FixedTime → InductiveLoop → TrafficCamera`.
Roundabout intersections are permanently `Uncontrolled`; no upgrade is permitted.

### SignalPhase
```kotlin
data class SignalPhase(
    val id: String,
    val allowedExits: Set<RoadSegmentId>,  // segments with green right-of-way
    val greenDuration: Int,                 // in-game seconds
    val phaseOffset: Int = 0                // seconds into cycle; set by greenway algorithm
)
```

### IntersectionAutomation
```kotlin
sealed interface IntersectionAutomation {
    data object PhaseSkip : IntersectionAutomation
    data object PriorityMode : IntersectionAutomation
    data class GreenwayNode(
        val greenwayId: GreenwayId,
        val phaseOffset: Int               // offset assigned by greenway algorithm
    ) : IntersectionAutomation
}
```

### Intersection
```kotlin
data class Intersection(
    val id: IntersectionId,
    val position: Vec2,
    val type: IntersectionType,
    val signalTier: SignalTier,
    val automations: Set<IntersectionAutomation>,
    val connectedSegments: Set<RoadSegmentId>,
    val currentPhaseIndex: Int,            // index into signalTier.phases (if signalised)
    val phaseElapsedSeconds: Int           // seconds elapsed in current phase
)
```

---

## Buildings

### BuildingType
```kotlin
sealed interface BuildingType {
    data object Residential : BuildingType     // home; garage visual
    data object Office : BuildingType
    data object ShoppingMall : BuildingType
    data object MultiLevelGarage : BuildingType // valid return destination
    data object CarDealership : BuildingType    // spawns new vehicles at night
}
```

### Building
```kotlin
data class Building(
    val id: BuildingId,
    val position: Vec2,
    val type: BuildingType,
    val nearestIntersection: IntersectionId,   // entry/exit point for vehicles
    val parkedVehicleCount: Int,               // must be > 0 to release a vehicle
    val capacity: Int                          // max parked vehicles (soft limit for rendering)
)
```

Invariant: A building MUST NOT release a vehicle if `parkedVehicleCount == 0`.

---

## Vehicles

### VehicleState
```kotlin
sealed interface VehicleState {
    data class Parked(val buildingId: BuildingId,
                      val dwellRemainingSeconds: Int) : VehicleState
    data class EnRoute(
        val route: List<RoadSegmentId>,
        val currentSegmentIndex: Int,
        val progressOnSegment: Float   // 0.0–1.0
    ) : VehicleState
    data class Queued(
        val atIntersection: IntersectionId,
        val waitingSeconds: Int
    ) : VehicleState
    data object Gridlocked : VehicleState
}
```

State transitions:
```
Parked(dwell=0) → EnRoute   (morning departure or destination arrival dwell expires)
EnRoute         → Queued    (vehicle reaches back of queue at intersection)
Queued          → EnRoute   (phase grants right-of-way)
EnRoute         → Parked    (vehicle reaches destination building)
Queued          → Gridlocked (waitingSeconds > BalanceConfig.gridlockVehicleThresholdSecs
                               AND city gridlock condition also true)
```

### Vehicle
```kotlin
data class Vehicle(
    val id: VehicleId,
    val homeBuilding: BuildingId,
    val currentDestination: BuildingId,
    val state: VehicleState,
    val speed: Float,                  // world units/s; normally = segment.speedLimit
    val isEmergency: Boolean = false   // true for Priority Mode vehicles
)
```

---

## Greenways

```kotlin
data class Greenway(
    val id: GreenwayId,
    val intersections: List<IntersectionId>,   // ordered from start to end
    val directionSegments: List<RoadSegmentId>, // segments connecting consecutive nodes
    val cycleLength: Int,                       // normalized shared cycle (in-game seconds)
    val phaseOffsets: Map<IntersectionId, Int>  // seconds into cycle per intersection
)
```

Invariant: Every `IntersectionId` in `intersections` MUST have `signalTier != Uncontrolled`.

---

## Game Clock & Day Phases

```kotlin
enum class DayPhase {
    MORNING_RUSH,   // 07:00–09:00
    MIDDAY,         // 09:00–14:00 and 16:00–17:00
    EVENING_RUSH,   // 17:00–20:00
    NIGHT           // 20:00–07:00 (low traffic; Skip to Morning available)
}

data class GameTime(
    val day: Int,
    val hourOfDay: Float,   // 0.0–24.0
    val phase: DayPhase,
    val isPaused: Boolean,
    val speedMultiplier: Float  // 1.0 normal; 4.0 during Skip to Morning
)
```

**GameClock interface** (injected for testability — see contracts/game-clock.md):
```kotlin
interface GameClock {
    val currentTime: GameTime
    fun tick(deltaSeconds: Float): GameTime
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
        val penaltyAccumulatedSeconds: Int   // increments each in-game second while queued
    ) : TrafficEvent

    data class Accident(
        override val id: EventId,
        override val startTime: GameTime,
        val blockedSegment: RoadSegmentId,
        val durationRemainingSeconds: Int,
        val cleanupInProgress: Boolean       // true when Accident Cleaning active
    ) : TrafficEvent
}
```

---

## Metrics

```kotlin
data class PerformanceSnapshot(
    val time: GameTime,
    val controlDelaySeconds: Float,     // avg seconds lost per vehicle in queues
    val avgQueueLength: Float,          // avg vehicles waiting across all intersections
    val throughputPerHour: Float,       // trips completed per in-game hour
    val avgVolumeCapacityRatio: Float   // avg (currentOccupancy / capacity) across segments
)
```

Computed by `MetricCalculator` in `domain/metrics/` once per simulation tick from the live
`GameState`. Stored as a rolling history of the last N snapshots for the HUD graph.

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
    data class SpeedLimitUpgrade(val segmentId: RoadSegmentId,
                                  val newLimit: Float) : RoadUpgrade
}

data class UpgradeInventory(
    val currency: Float,
    val ownedGlobalUpgrades: Set<GlobalUpgrade>,
    val intersectionUpgrades: Map<IntersectionId, Set<IntersectionUpgrade>>,
    val roadUpgrades: Set<RoadUpgrade>
)
```

---

## Balance Configuration

```kotlin
@Serializable
data class BalanceConfig(
    // Economy
    val baseTripValue: Float = 10f,
    val metricEfficiencyWeight: Float = 0.5f,
    val dailyIncomeCap: Float = 500f,
    val escalationDampeningFactor: Float = 0.8f,
    val homeReturnBonus: Float = 5.0f,     // multiplier on Residential weight for returns

    // Simulation timing
    val rushHourSpawnMultiplier: Float = 3.0f,
    val gridlockCityThresholdPercent: Float = 0.6f,  // % of all vehicles stationary
    val gridlockCityThresholdSeconds: Int = 10,
    val gridlockVehicleThresholdSecs: Int = 30,      // per-vehicle patience threshold
    val vehicleDwellTimeSeconds: Int = 30,
    val newVehiclesPerNight: Int = 5,
    val rerouteThresholdSeconds: Int = 15,

    // Spatial probability
    val gaussianBaseSigma: Float = 200f,
    val referenceRadius: Float = 500f,
    val gaussianSigmaToRadiusRatio: Float = 0.4f,

    // Per-building-type weights per DayPhase stored as flat map:
    // key = "${DayPhase.name}_${BuildingType.simpleName}"
    val buildingTypeWeights: Map<String, Float> = defaultBuildingWeights(),

    // Upgrade costs
    val costFixedTimeSignal: Int = 50,
    val costInductiveLoop: Int = 150,
    val costTrafficCamera: Int = 300,
    val costPhaseSkip: Int = 100,
    val costPriorityMode: Int = 200,
    val costPatientDrivers: Int = 500,
    val costAccidentCleaningPerUse: Int = 75,
    val costSpeedLimitUpgrade: Int = 100
)
```

---

## Session State (Serialisable Root)

```kotlin
@Serializable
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
    val totalPenaltySeconds: Int,        // cumulative emergency penalty
    val savedAt: Long                    // wall-clock epoch ms, for display only
)
```

---

## Top-Level Game State (App → UI)

`GameState` is the snapshot published to the UI via `StateFlow`. It is a read-only projection
of `SessionState` with pre-computed derived fields the UI needs directly.

```kotlin
data class GameState(
    val city: City,
    val vehicles: List<Vehicle>,
    val greenways: List<Greenway>,
    val activeEvents: List<TrafficEvent>,
    val time: GameTime,
    val inventory: UpgradeInventory,
    val latestMetrics: PerformanceSnapshot,
    val metricsHistory: List<PerformanceSnapshot>,  // last 300 snapshots for graph
    val score: ScoreSummary,
    val phase: GamePhase
)

data class ScoreSummary(
    val survivedHours: Float,
    val metricGrades: Map<String, Grade>
)

enum class Grade { S, A, B, C, D, F }

sealed interface GamePhase {
    data object Playing : GamePhase
    data object Paused : GamePhase
    data object SkippingToMorning : GamePhase
    data class GameOver(val score: ScoreSummary) : GamePhase
}
```
