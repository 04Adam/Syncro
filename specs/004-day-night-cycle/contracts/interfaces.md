# Interface Contracts: Day-Night Cycle

**Branch**: `004-day-night-cycle` | **Date**: 2026-05-24

These are the stable domain→app seams that downstream PRs depend on. Each contract lists the
Kotlin signature and the invariants the implementation must honour.

---

## GameLogger (domain interface)

```kotlin
// syncro.domain.simulation.GameLogger
interface GameLogger {
    fun log(event: GameLogEvent)
}
```

**Invariants**:
- `log()` is called synchronously from within `VehicleDestinationSelector` and `VehicleDepartureScheduler`.
- Implementations MUST NOT throw. Failures inside the logger MUST be swallowed or redirected.
- `NoOpGameLogger` is provided for tests.

---

## CityGenerator (extended interface)

```kotlin
// syncro.domain.city.CityGenerator
interface CityGenerator {
    fun generate(): City
    fun generateExpansion(current: City): CityExpansion = CityExpansion.empty()
}
```

**Invariants**:
- `generate()` contract unchanged from spec 003.
- `generateExpansion()` MUST NOT mutate `current`. It returns a value.
- An empty `CityExpansion` is always valid — the orchestrator proceeds normally.
- Implementations that do not support expansion may use or override the default.

---

## VehicleDestinationSelector

```kotlin
// syncro.domain.vehicle.VehicleDestinationSelector
fun select(
    vehicleId: VehicleId,
    originBuildingId: BuildingId,
    dayPhase: DayPhase,
    buildings: Map<BuildingId, Building>,
    typeWeights: Map<BuildingType, Float>,
    gaussianMap: GaussianSpatialMap,
): BuildingId?
```

**Invariants**:
- Returns a `BuildingId` ≠ `originBuildingId`, or null.
- Logs exactly one `GameLogEvent` per call: `DestinationSelected` on success, `DestinationSelectionFailed` on null.
- Deterministic for a given `Random` seed.
- Pure: no side effects beyond the `GameLogger.log()` call.

---

## VehicleDepartureScheduler

```kotlin
// syncro.domain.vehicle.VehicleDepartureScheduler
fun schedule(
    dayPhase: DayPhase,
    departureParams: DepartureParameters,
    buildings: Map<BuildingId, Building>,
    parkedVehiclesByBuilding: Map<BuildingId, List<Vehicle>>,
    topology: TopologyGraph,
    typeWeights: Map<BuildingType, Float>,
    gaussianMap: GaussianSpatialMap,
    occupiedCells: Set<CellPos>,
): List<DepartureDecision>
```

**Invariants**:
- At most one `DepartureDecision` per building per call.
- Buildings absent from `parkedVehiclesByBuilding` (or with an empty list) are skipped — no event logged, no trial performed.
- If `departureParams.departureProbabilityPerBuilding == 0.0`, no building produces a decision.
- Logs exactly one event per building whose Bernoulli trial fires: either `DeparturePlanned` or `DepartureAborted`.
- Holds no mutable state — output depends only on arguments.
- Deterministic for a given `Random` seed.

---

## DayCycleOrchestrator (app layer)

```kotlin
// syncro.app.game.DayCycleOrchestrator
val tourPhase: StateFlow<GameTourPhase>
fun onTick(time: GameTime, vehicles: List<Vehicle>): OrchestratorResult
fun endNight(): Boolean              // true if transition fired, false if no-op
fun pendingExpansion(): CityExpansion?
```

**Invariants**:
- `onTick()` is called once per simulation tick during `DaySimulation`; no-op during `NightGeneration`/`NightUpgrade`.
- `endNight()` is a no-op unless current `tourPhase` is `NightUpgrade`; returns false.
- `pendingExpansion()` returns the expansion produced during the most recent `NightGeneration`, or null if not yet generated.
- `CityGenerator.generateExpansion()` is called exactly once per day cycle, inside `onTick()` when the clock crosses 0:00.
- No simulation ticks are issued during `NightGeneration` or `NightUpgrade` (enforced by caller checking `tourPhase`).
