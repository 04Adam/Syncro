# Implementation Plan: Day-Night Cycle and Tour-Based Gameplay

**Branch**: `004-day-night-cycle` | **Date**: 2026-05-24 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/004-day-night-cycle/spec.md`

## Summary

Implements a 24-hour in-game day cycle with seven named `DayPhase` values, per-phase probabilistic vehicle dispatch (`VehicleDepartureScheduler`), Gaussian-weighted destination selection (`VehicleDestinationSelector`), a tour-based night upgrade phase (`GameTourPhase`), and the `CityGenerator.generateExpansion()` interface for future procedural city growth. All work is in `domain` and `app` modules only. Five sequentially-dependent PRs (PRs 3 and 4 are parallel).

## Technical Context

**Language/Version**: Kotlin 2.3, JRE 26  
**Primary Dependencies**: kotlinx.coroutines, kotlinx.serialization (both already in project)  
**Storage**: N/A for this branch (no new persistence)  
**Testing**: Kotlin Test + JUnit 5 (`./gradlew :domain:check`, `./gradlew :app:check`)  
**Target Platform**: Desktop JVM (primary), Android (secondary)  
**Project Type**: Desktop/Android game — domain + app modules only  
**Performance Goals**: `VehicleDepartureScheduler` must complete within the 8 ms simulation tick budget (per Constitution Principle VI); `GaussianSpatialMap` is precomputed, not per-tick  
**Constraints**: No composeApp / UI code; no vehicle motion (NS model) in scope; no external math libraries — use `kotlin.math`  
**Scale/Scope**: ~5–10 buildings in early city, ~50 vehicles; O(buildings) per tick for scheduler

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Layered Architecture | ✅ PASS | All simulation logic in `domain`; `DayCycleOrchestrator` in `app`; zero `composeApp` changes |
| II. Compose Multiplatform First | ✅ PASS | No UI code in scope for this branch |
| III. Kotlin-First | ✅ PASS | Sealed classes for `GameTourPhase`, `GameLogEvent`, `DepartureAbortReason`, `SelectionFailureReason`; data classes for all entities; `Random` and `GameLogger` injected |
| IV. Small Independent PRs | ✅ PASS | 5 PRs planned; each touches ≤ 2 modules; each estimated 2–4 hours; stub interfaces committed before consumers |
| V. Simulation Correctness & Testability | ✅ PASS | `Random` injected into selector and scheduler; statistical distribution tests specified; all new domain logic has unit tests before app consumes it |
| VI. 60 FPS Target | ✅ PASS | `GaussianSpatialMap` precomputed at city construction; `VehicleDepartureScheduler` is O(buildings) with no blocking calls |

**No violations detected. Complexity Tracking table not required.**

## Project Structure

### Documentation (this feature)

```text
specs/004-day-night-cycle/
├── plan.md              ← this file
├── research.md          ← Phase 0 complete
├── data-model.md        ← Phase 1 complete
├── contracts/
│   └── interfaces.md    ← Phase 1 complete
└── tasks.md             ← Phase 2 output (/speckit.tasks — not yet run)
```

### Source Code (repository root)

```text
domain/src/commonMain/kotlin/syncro/domain/
  simulation/
    DayPhase.kt                  [MODIFY] add EARLY_MORNING, AFTERNOON, LATE_EVENING; update of()
    GameTourPhase.kt             [NEW]    sealed class: DaySimulation | NightGeneration | NightUpgrade
    DepartureParameters.kt       [NEW]    data class with departureProbabilityPerBuilding: Float
    BalanceConfig.kt             [MODIFY] add departureParamsByPhase, typeWeightsByPhase; remove flat buildingTypeWeights
    GaussianSpatialMap.kt        [NEW]    precomputed 2D Gaussian tile weights
    GameLogger.kt                [NEW]    domain interface (distinct from app/util/GameLogger object)
    GameLogEvent.kt              [NEW]    sealed class: DestinationSelected | DestinationSelectionFailed | DeparturePlanned | DepartureAborted
    DepartureAbortReason.kt      [NEW]    enum: NO_EXIT_CELL | NO_DESTINATION | NO_ROUTE
    SelectionFailureReason.kt    [NEW]    enum: NO_VALID_CANDIDATES
    NoOpGameLogger.kt            [NEW]    object implementing GameLogger with no-op log()
  vehicle/
    VehicleState.kt              [MODIFY] Moving gets velocity: Int = 1
    DepartureDecision.kt         [NEW]    data class: vehicleId, sourceBuildingId, exitCellPos, destinationBuildingId, route
    VehicleDestinationSelector.kt [NEW]   pure domain component — selects BuildingId for departing vehicle
    VehicleDepartureScheduler.kt [NEW]   stateless per-tick scheduler producing List<DepartureDecision>
  city/
    Topology.kt                  [MODIFY] TopologyGraph gains buildingEntrancesMap: Map<BuildingId, List<CellPos>>
    TopologyBuilder.kt           [MODIFY] populate buildingEntrancesMap by inverting entranceMap
    City.kt                      [MODIFY] add gaussianSpatialMap field; add revealExpansion() method
    CityGenerator.kt             [MODIFY] add generateExpansion(current: City): CityExpansion default method
    CityExpansion.kt             [NEW]    data class: expansionId, newTiles, newBuildings; CityExpansion.empty()
    NoOpCityExpansionGenerator.kt [NEW]   delegates generate() to wrapped CityGenerator; returns empty expansion

app/src/commonMain/kotlin/syncro/app/
  game/
    DayCycleOrchestrator.kt      [NEW]    manages GameTourPhase; calls generateExpansion at 0:00; exposes endNight()

domain/src/commonTest/kotlin/syncro/domain/
  simulation/
    DayPhaseTest.kt              [NEW]    of() boundary tests for all 7 active phases
    GaussianSpatialMapTest.kt    [NEW]    sigma scaling, center-weighting, uniform-degradation edge case
  vehicle/
    VehicleDestinationSelectorTest.kt [NEW] statistical distribution (1000 runs, fixed seed), no-candidate case
    VehicleDepartureSchedulerTest.kt  [NEW] emission rate, all 3 abort reasons, LATE_EVENING = 0 departures
  city/
    CityExpansionTest.kt         [NEW]    revealExpansion merges tiles, rebuilds topology, gaussianMap updated

app/src/commonTest/kotlin/syncro/app/
  game/
    DayCycleOrchestratorTest.kt  [NEW]    full cycle traversal, endNight no-op guard, morning vehicle creation
```

**Structure Decision**: This feature follows the existing single-project Kotlin Multiplatform layout. No new Gradle modules are introduced. All new files live in `domain/` or `app/` per the layer ownership rules in the constitution.

## PR Breakdown

### PR 1 — [domain] Foundations: DayPhase + GameTourPhase + BalanceConfig + TopologyGraph
**Estimated effort**: 2–3 hours  
**Constitution touchpoints**: Principles I, III, V

Files changed:
- `DayPhase.kt` — add `EARLY_MORNING`, `AFTERNOON`, `LATE_EVENING`; update `of()`
- `GameTourPhase.kt` — new sealed class
- `DepartureParameters.kt` — new data class
- `BalanceConfig.kt` — remove `buildingTypeWeights`; add `departureParamsByPhase` + `typeWeightsByPhase`
- `Topology.kt` — add `buildingEntrancesMap` field to `TopologyGraph`
- `TopologyBuilder.kt` — populate `buildingEntrancesMap`
- `DayPhaseTest.kt` — new test: `of()` correctness for all 7 active phase boundaries

**PR gate**: All existing tests pass. `DayPhaseTest` passes.

---

### PR 2 — [domain] GameLogger + GaussianSpatialMap + VehicleDestinationSelector
**Estimated effort**: 3–4 hours  
**Constitution touchpoints**: Principles I, III, V  
**Depends on**: PR 1

Files changed:
- `GameLogger.kt` — new interface
- `GameLogEvent.kt` — new sealed class (4 subtypes)
- `SelectionFailureReason.kt` — new enum
- `NoOpGameLogger.kt` — new object
- `GaussianSpatialMap.kt` — new class with `compute()`
- `VehicleDestinationSelector.kt` — new class
- `City.kt` — add `gaussianSpatialMap: GaussianSpatialMap`; update `create()`
- `GaussianSpatialMapTest.kt` — new tests
- `VehicleDestinationSelectorTest.kt` — new statistical tests

**PR gate**: All tests pass. Statistical distribution test confirms Office plurality during MORNING_RUSH and 2× center/edge ratio.

---

### PR 3 — [domain] DepartureDecision + VehicleDepartureScheduler
**Estimated effort**: 3–4 hours  
**Constitution touchpoints**: Principles I, III, V  
**Depends on**: PR 1, PR 2  
**Parallel with**: PR 4

Files changed:
- `VehicleState.kt` — `Moving` gains `velocity: Int = 1`
- `DepartureAbortReason.kt` — new enum
- `DepartureDecision.kt` — new data class
- `VehicleDepartureScheduler.kt` — new class
- `VehicleDepartureSchedulerTest.kt` — new tests (emission rate, all 3 abort reasons, LATE_EVENING = 0)

**PR gate**: All tests pass including induced abort scenarios.

---

### PR 4 — [domain] CityGenerator expansion + City.revealExpansion
**Estimated effort**: 2–3 hours  
**Constitution touchpoints**: Principles I, III, V  
**Depends on**: PR 1, PR 2  
**Parallel with**: PR 3

Files changed:
- `CityExpansion.kt` — new data class
- `CityGenerator.kt` — add `generateExpansion()` default method
- `City.kt` — add `revealExpansion()` method
- `NoOpCityExpansionGenerator.kt` — new class
- `CityExpansionTest.kt` — new tests (revealExpansion merges correctly, topology rebuilt, gaussianMap updated)

**PR gate**: All tests pass. `revealExpansion` with a non-empty expansion reflects new tiles in city and rebuilds topology.

---

### PR 5 — [app] DayCycleOrchestrator + morning vehicle creation
**Estimated effort**: 3–4 hours  
**Constitution touchpoints**: Principles I, IV, V  
**Depends on**: PRs 1–4

Files changed:
- `DayCycleOrchestrator.kt` — new class
- `DayCycleOrchestratorTest.kt` — new tests (full cycle, endNight no-op guard, morning vehicle count formula, Day 1 init)

**PR gate**: All tests pass. Orchestrator traverses full day cycle correctly. Morning creation count matches `round(f(N) × rng)` formula.
