# Tasks: Day-Night Cycle and Tour-Based Gameplay

**Feature**: `004-day-night-cycle`
**Input**: Design documents from `/specs/004-day-night-cycle/`
**Prerequisites**: plan.md ✅, spec.md ✅, research.md ✅, data-model.md ✅, contracts/interfaces.md ✅

**Tests**: Included — FR-036 mandates unit tests for all logic; tests are required, not optional.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no dependencies on incomplete tasks)
- **[Story]**: Which user story this task belongs to (US1–US6)
- File paths are relative to repository root

---

## Phase 1: Foundational (Blocking Prerequisites)

**Purpose**: Core model extensions that every user story depends on — `DayPhase` extensions, `GameTourPhase`, `DepartureParameters`, `BalanceConfig` migration, and `TopologyGraph.buildingEntrancesMap`.

**⚠️ CRITICAL**: No user story work can begin until this phase is complete.

- [X] T001 Extend `domain/src/commonMain/kotlin/syncro/domain/simulation/DayPhase.kt` — add `EARLY_MORNING` (6–7h), `AFTERNOON` (16–17h), `LATE_EVENING` (21–0h) enum values; update `of(hourOfDay: Int)` companion to emit correct phase for all 7 active phase boundaries (retaining `NIGHT` for backward compatibility)
- [X] T002 [P] Create `domain/src/commonMain/kotlin/syncro/domain/simulation/GameTourPhase.kt` — sealed class with `data class DaySimulation(val dayPhase: DayPhase)`, `data object NightGeneration`, and `data object NightUpgrade` variants
- [X] T003 [P] Create `domain/src/commonMain/kotlin/syncro/domain/simulation/DepartureParameters.kt` — data class with `val departureProbabilityPerBuilding: Float`
- [X] T004 Migrate `domain/src/commonMain/kotlin/syncro/domain/simulation/BalanceConfig.kt` — remove `buildingTypeWeights: Map<String, Float>`; add `departureParamsByPhase: Map<DayPhase, DepartureParameters>` (rush phases ≥ 3× non-rush; LATE_EVENING = 0.0f exactly; NIGHT = 0.0f); add `typeWeightsByPhase: Map<DayPhase, Map<BuildingType, Float>>` with EVENING_RUSH weights satisfying FR-009 (`Residential + MultiLevelGarage` combined > `Office + ShoppingMall + CarDealership` combined); add `gaussianBaseSigmaTiles: Float` and `referenceRadiusTiles: Float` if not already present
- [X] T005 [P] Add `val buildingEntrancesMap: Map<BuildingId, List<CellPos>> = emptyMap()` field to `TopologyGraph` data class in `domain/src/commonMain/kotlin/syncro/domain/city/Topology.kt`
- [X] T006 Populate `buildingEntrancesMap` in `TopologyBuilder.build()` in `domain/src/commonMain/kotlin/syncro/domain/city/TopologyBuilder.kt` by inverting `entranceMap: Map<CellPos, BuildingId>` into `Map<BuildingId, List<CellPos>>`
- [X] T007 [P] Write `domain/src/commonTest/kotlin/syncro/domain/simulation/DayPhaseTest.kt` — `DayPhase.of()` boundary tests for all 7 active phase boundaries (hours 0, 5, 6, 7, 9, 14, 16, 17, 21, 23) verifying correct phase returned at and between each boundary

**Dependency order within phase**: T001 → T002, T004, T007 | T003 → T004 | T005 → T006

**Checkpoint**: `./gradlew :domain:check` passes with `DayPhaseTest` green. All user stories may now begin.

---

## Phase 2: User Story 1 — Vehicle Destination Selection (Priority: P1) 🎯 MVP

**Goal**: A `VehicleDestinationSelector` that picks destination buildings by multiplying per-`BuildingType` weights from `BalanceConfig` with per-tile Gaussian spatial weights, logging every selection result via the domain `GameLogger` interface.

**Independent Test**: Construct a city with buildings of all 5 types at various distances from center. Run 1000 `select()` calls during `MORNING_RUSH` with a seeded `Random`. Verify: (a) Office buildings receive the plurality of selections; (b) a central Office receives ≥ 2× more selections than a peripheral Office; (c) each call produces exactly one `GameLogEvent`; (d) no vehicle is assigned its own building as destination; (e) no-candidate city returns null with `DestinationSelectionFailed` logged.

- [X] T008 [P] [US1] Create `domain/src/commonMain/kotlin/syncro/domain/simulation/GameLogger.kt` — domain interface `fun log(event: GameLogEvent)` in package `syncro.domain.simulation` (distinct from `app/util/GameLogger` object)
- [X] T009 [P] [US1] Create `domain/src/commonMain/kotlin/syncro/domain/simulation/SelectionFailureReason.kt` — enum with `NO_VALID_CANDIDATES`
- [X] T010 [P] [US1] Create `domain/src/commonMain/kotlin/syncro/domain/simulation/DepartureAbortReason.kt` — enum with `NO_EXIT_CELL`, `NO_DESTINATION`, `NO_ROUTE`
- [X] T011 [US1] Create `domain/src/commonMain/kotlin/syncro/domain/simulation/GameLogEvent.kt` — sealed class with subtypes: `DestinationSelected(vehicleId, originBuildingId, destinationBuildingId, dayPhase)`, `DestinationSelectionFailed(vehicleId, originBuildingId, dayPhase, reason: SelectionFailureReason)`, `DeparturePlanned(vehicleId, sourceBuildingId, exitCellPos, destinationBuildingId, dayPhase)`, `DepartureAborted(buildingId, reason: DepartureAbortReason, dayPhase)`
- [X] T012 [P] [US1] Create `domain/src/commonMain/kotlin/syncro/domain/simulation/NoOpGameLogger.kt` — `object NoOpGameLogger : GameLogger` with no-op `override fun log(event: GameLogEvent) = Unit`
- [X] T013 [US1] Implement `domain/src/commonMain/kotlin/syncro/domain/simulation/GaussianSpatialMap.kt` — class with `fun weightAt(pos: TilePos): Float` and `companion object { fun compute(tiles: Map<TilePos, TileType>, config: BalanceConfig): GaussianSpatialMap }` using `kotlin.math.exp`; sigma = `config.gaussianBaseSigmaTiles × (cityRadius / config.referenceRadiusTiles)` where `cityRadius = max(cityWidth, cityHeight) / 2.0` from bounding box of tile keys; raw (non-normalized) Gaussian output at each tile position
- [X] T014 [US1] Update `domain/src/commonMain/kotlin/syncro/domain/city/City.kt` — add `val gaussianSpatialMap: GaussianSpatialMap` field; update `City.create(tiles, buildings, day, config)` to call `GaussianSpatialMap.compute(tiles, config)` during construction; no changes to `revealExpansion` at this stage
- [X] T015 [US1] Implement `domain/src/commonMain/kotlin/syncro/domain/vehicle/VehicleDestinationSelector.kt` — class injecting `GameLogger` and `Random`; `fun select(vehicleId, originBuildingId, dayPhase, buildings, typeWeights, gaussianMap): BuildingId?`; for each building ≠ origin compute `weight = typeWeights[building.type] * gaussianMap.weightAt(building.occupiedTiles.first())`; if total weight = 0 log `DestinationSelectionFailed(NO_VALID_CANDIDATES)` and return null; otherwise weighted-random sample, log `DestinationSelected`, return chosen `BuildingId`
- [X] T016 [P] [US1] Write `domain/src/commonTest/kotlin/syncro/domain/simulation/GaussianSpatialMapTest.kt` — sigma scaling (larger city → proportionally larger sigma); center-weighting (center tile weight > edge tile weight); uniform-degradation edge case (very large sigma → weights approach uniform); `weightAt` for out-of-bounds tile returns 0f
- [X] T017 [US1] Write `domain/src/commonTest/kotlin/syncro/domain/vehicle/VehicleDestinationSelectorTest.kt` — 1000-run statistical test (fixed seed, `MORNING_RUSH`): Office plurality, central Office ≥ 2× peripheral Office; capturing logger verifies exactly 1 event per call; no-candidate city (origin is only building) returns null with `DestinationSelectionFailed`; no vehicle assigned to own building in any run

**Dependency order**: T008, T009, T010 → T011 | T008 → T012 | T004 → T013 | T013 → T014 | T011, T013, T004 → T015 | T013 → T016 | T015, T012, T014 → T017

**Checkpoint**: `./gradlew :domain:check` passes with `GaussianSpatialMapTest` and `VehicleDestinationSelectorTest` green. US1 independently verifiable.

---

## Phase 3: User Story 2 — Vehicle Departure Scheduling (Priority: P2)

**Goal**: A stateless `VehicleDepartureScheduler` that on each tick evaluates all buildings with parked vehicles, runs a Bernoulli trial per building, and for successes executes a 3-step departure plan (exit cell → destination → route), logging every outcome.

**Independent Test**: Build a city with mixed-type buildings all holding multiple parked vehicles. Run `schedule()` over 100 ticks during `MORNING_RUSH` with a fixed seed and a stub topology with all exit cells unoccupied. Verify: (a) emission fraction ≈ `departureProbabilityPerBuilding` within statistical tolerance; (b) every `DepartureDecision` has a non-null `exitCellPos`, `destinationBuildingId`, and non-empty `route`; (c) each decision logs exactly one `DeparturePlanned`; (d) inducing each abort condition individually logs the correct `DepartureAborted` reason; (e) zero-parked-vehicle buildings produce no events.

- [X] T018 [P] [US2] Add `val velocity: Int = 1` parameter to `VehicleState.Moving` data class in `domain/src/commonMain/kotlin/syncro/domain/vehicle/VehicleState.kt` (default of 1 preserves all existing call sites; this is the NS-model starting condition per FR-015)
- [X] T019 [US2] Create `domain/src/commonMain/kotlin/syncro/domain/vehicle/DepartureDecision.kt` — immutable data class with `vehicleId: VehicleId`, `sourceBuildingId: BuildingId`, `exitCellPos: CellPos`, `destinationBuildingId: BuildingId`, `route: List<EdgeId>`
- [X] T020 [US2] Implement `domain/src/commonMain/kotlin/syncro/domain/vehicle/VehicleDepartureScheduler.kt` — class injecting `VehicleDestinationSelector`, `GameLogger`, `Random`; `fun schedule(dayPhase, departureParams, buildings, parkedVehiclesByBuilding, topology, typeWeights, gaussianMap, occupiedCells): List<DepartureDecision>`; skips buildings with `parkedVehicleCount == 0` (no event, no trial); per-building Bernoulli trial with `p = departureParams.departureProbabilityPerBuilding`; on success: (1) find unoccupied exit cell from `topology.exitMap[buildingId]` or log `DepartureAborted(NO_EXIT_CELL)` and abort, (2) call `selector.select()` or log `DepartureAborted(NO_DESTINATION)` and abort, (3) call `topology.shortestPath(exitCell, topology.buildingEntrancesMap[dest] ?: emptyList())` or log `DepartureAborted(NO_ROUTE)` and abort; on all steps succeed log `DeparturePlanned` and emit `DepartureDecision`; at most one decision per building per call; holds no mutable state
- [X] T021 [US2] Write `domain/src/commonTest/kotlin/syncro/domain/vehicle/VehicleDepartureSchedulerTest.kt` — emission rate test (100 ticks, statistical tolerance, fixed seed); abort `NO_EXIT_CELL` triggered when all exit cells occupied (stub topology); abort `NO_DESTINATION` triggered when stub selector returns null; abort `NO_ROUTE` triggered when stub `shortestPath` returns null; `LATE_EVENING` (`p = 0.0`) produces zero decisions across all buildings; buildings with `parkedVehicleCount == 0` skipped with no event logged

**Dependency order**: T011, T015, T019 → T020 | T006 → T020 | T020, T012 → T021

**Checkpoint**: `./gradlew :domain:check` passes. US2 independently verifiable with stub topology and selector.

---

## Phase 4: User Story 3 — Day Phase Cycle Orchestration (Priority: P3)

**Goal**: `DayCycleOrchestrator` tracks `GameTourPhase` as a `StateFlow`, advances `DayPhase` as `GameTime` crosses phase boundaries during `DaySimulation`, and exposes `onTick()` to the app game loop.

**Independent Test**: Advance a simulated full in-game day through `DayCycleOrchestrator.onTick()`. Verify: (a) phases transition in order `EARLY_MORNING → MORNING_RUSH → MIDDAY → MIDDAY_RUSH → AFTERNOON → EVENING_RUSH → LATE_EVENING`; (b) `departureProbabilityPerBuilding` during any rush phase is ≥ 3× the `MIDDAY` value; (c) `LATE_EVENING` yields exactly 0.0; (d) each boundary fires exactly one `DaySimulation` transition in `tourPhase`.

- [X] T022 [US3] Implement `app/src/commonMain/kotlin/syncro/app/game/DayCycleOrchestrator.kt` — class injecting `CityGenerator`, `GameLogger`, `CoroutineScope`, `BalanceConfig`; `val tourPhase: StateFlow<GameTourPhase>` backed by `MutableStateFlow` initialized to `DaySimulation(EARLY_MORNING)`; `fun onTick(time: GameTime, vehicles: List<Vehicle>): OrchestratorResult` — during `DaySimulation` detects boundary crossings via `DayPhase.of(time.hourOfDay)` and emits updated `DaySimulation(newPhase)`; returns `OrchestratorResult(newTourPhase, vehiclesToPark = emptyList(), vehiclesToCreate = emptyList())` for pure phase transitions; define `data class OrchestratorResult(val newTourPhase: GameTourPhase, val vehiclesToPark: List<VehicleId>, val vehiclesToCreate: List<Vehicle>)`
- [X] T023 [US3] Write `app/src/commonTest/kotlin/syncro/app/game/DayCycleOrchestratorTest.kt` — tick through all 7 `DaySimulation` phase boundaries and verify correct sequence; departure probability ratio test (rush ≥ 3× MIDDAY from `BalanceConfig`); `LATE_EVENING` probability = exactly 0.0f; each boundary fires exactly one `DaySimulation` phase change in `tourPhase`

**Dependency order**: T001, T002, T004, T008 → T022 | T022 → T023

**Checkpoint**: `./gradlew :app:check` passes with `DayCycleOrchestratorTest` phase-transition subtests green.

---

## Phase 5: User Story 4 — Evening Phase Destination Bias — Natural Homecoming (Priority: P4)

**Goal**: Confirm that `BalanceConfig` type weights make `EVENING_RUSH` produce realistic homeward traffic (`Residential + MultiLevelGarage` > 50% of selections) purely through probability, with no forced mechanics.

**Independent Test**: Run 1000 `VehicleDestinationSelector.select()` calls during `EVENING_RUSH` with a fixed seed. Verify `Residential + MultiLevelGarage` buildings collectively exceed 50% of all selections.

- [X] T024 [US4] Audit and finalize `domain/src/commonMain/kotlin/syncro/domain/simulation/BalanceConfig.kt` `typeWeightsByPhase` entry for `EVENING_RUSH` — confirm `Residential + MultiLevelGarage` combined weight > `Office + ShoppingMall + CarDealership` combined (FR-009); verify type weight entries exist for `EARLY_MORNING`, `AFTERNOON`, and `LATE_EVENING` phases; confirm `LATE_EVENING` `departureProbabilityPerBuilding` = exactly 0.0f (FR-006)
- [X] T025 [US4] Add `EVENING_RUSH` distribution test to `domain/src/commonTest/kotlin/syncro/domain/vehicle/VehicleDestinationSelectorTest.kt` — 1000 fixed-seed selections during `EVENING_RUSH`; assert `Residential + MultiLevelGarage` selections collectively > 50% of total; assert `LATE_EVENING` `departureProbabilityPerBuilding` = 0.0f in `BalanceConfig` default

**Dependency order**: T004 → T024 | T017, T024 → T025

**Checkpoint**: Evening bias confirmed statistically. `./gradlew :domain:check` still fully green.

---

## Phase 6: User Story 5 — CityGenerator Expansion Interface (Priority: P5)

**Goal**: `CityGenerator` gains a `generateExpansion(current: City): CityExpansion` default method; `City.revealExpansion()` merges new tiles and buildings, rebuilds `TopologyGraph` and `GaussianSpatialMap`, returning a new immutable `City`. `NoOpCityExpansionGenerator` is provided for test environments.

**Independent Test**: Use `NoOpCityExpansionGenerator` (returns empty) and a `StubCityExpansionGenerator` (returns fixed new tiles and buildings). Call `generateExpansion` — verify original city unchanged. Call `revealExpansion` with the stub expansion — verify new tiles appear in tile grid, `buildingEntrancesMap` reflects new buildings, `gaussianSpatialMap` is recomputed with new bounding box.

- [X] T026 [P] [US5] Create `domain/src/commonMain/kotlin/syncro/domain/city/CityExpansion.kt` — data class with `val expansionId: String`, `val newTiles: Map<TilePos, TileType>`, `val newBuildings: List<Building>`; companion `fun empty(id: String = "") = CityExpansion(id, emptyMap(), emptyList())`
- [X] T027 [US5] Add `fun generateExpansion(current: City): CityExpansion = CityExpansion.empty()` default method to `CityGenerator` interface in `domain/src/commonMain/kotlin/syncro/domain/city/CityGenerator.kt`; existing `generate()` method unchanged
- [X] T028 [US5] Add `fun revealExpansion(expansion: CityExpansion, config: BalanceConfig = BalanceConfig()): City` to `domain/src/commonMain/kotlin/syncro/domain/city/City.kt` — merges `expansion.newTiles` into `tiles` and `expansion.newBuildings.associateBy { it.id }` into `buildings`; calls `City.create(newTiles, newBuildings, day, config)` to rebuild topology and recompute `gaussianSpatialMap`; original `City` instance is unchanged (immutable)
- [X] T029 [US5] Create `domain/src/commonMain/kotlin/syncro/domain/city/NoOpCityExpansionGenerator.kt` — `class NoOpCityExpansionGenerator(private val delegate: CityGenerator) : CityGenerator by delegate` with `override fun generateExpansion(current: City): CityExpansion = CityExpansion.empty()`
- [X] T030 [US5] Write `domain/src/commonTest/kotlin/syncro/domain/city/CityExpansionTest.kt` — `revealExpansion` with stub expansion: new tile keys appear in `city.tiles`, topology rebuilt (new buildings in `buildingEntrancesMap`), `gaussianSpatialMap` recomputed reflecting new bounding box; original city instance unchanged after `revealExpansion`; `NoOpCityExpansionGenerator.generateExpansion()` returns empty `CityExpansion`; `revealExpansion` with `CityExpansion.empty()` leaves tile grid and building registry unchanged

**Dependency order**: T026 → T027, T028, T029 | T014 → T028 | T027, T028, T029 → T030

**Checkpoint**: `./gradlew :domain:check` passes with `CityExpansionTest` green. US5 independently verifiable. PRs 3 and 4 can now merge (US2 and US5 are both complete).

---

## Phase 7: User Story 6 — Tour-Based Night Upgrade Phase and Morning Transition (Priority: P6)

**Goal**: `DayCycleOrchestrator` completes the full night cycle — at 0:00 force-parks in-transit vehicles, calls `generateExpansion`, enters `NightUpgrade`; `endNight()` reveals the expansion, creates new vehicles by growth formula distributed across `CarDealership` buildings with `Residential` homes, and resumes `DaySimulation(EARLY_MORNING)`. Day 1 boots directly to `EARLY_MORNING` with `vehicleCountBase` vehicles.

**Independent Test**: Trigger `NightUpgrade`; call `onTick()` repeatedly — verify `OrchestratorResult` contains no vehicle changes and `tourPhase` stays `NightUpgrade`. Call `endNight()` — verify: (a) `CityExpansion` from `NightGeneration` applied; (b) new vehicle count = `round(f(N) × rng)` where `f(N) = vehicleCountBase + vehicleCountGrowthPerDay × N`; (c) each vehicle has a `Residential` home; (d) `tourPhase` becomes `DaySimulation(EARLY_MORNING)`.

- [X] T031 [US6] Extend `app/src/commonMain/kotlin/syncro/app/game/DayCycleOrchestrator.kt` — in `onTick()` when in-game time crosses 0:00: transition to `NightGeneration`; collect all in-transit vehicles and return them in `OrchestratorResult.vehiclesToPark` (force-park at assigned destination, no penalty); call `cityGenerator.generateExpansion(currentCity)` exactly once and store as `pendingExpansion`; immediately transition to `NightUpgrade`; during `NightGeneration` and `NightUpgrade` `onTick()` returns a no-op `OrchestratorResult`; expose `fun pendingExpansion(): CityExpansion?`
- [X] T032 [US6] Implement `fun endNight(): Boolean` in `app/src/commonMain/kotlin/syncro/app/game/DayCycleOrchestrator.kt` — returns false (no-op) unless `tourPhase.value` is `NightUpgrade`; on `NightUpgrade`: retrieve `pendingExpansion`, call `city.revealExpansion(pendingExpansion)` to update current city reference; compute morning vehicle count `round((vehicleCountBase + vehicleCountGrowthPerDay × dayNumber) × rng)` where `rng ∈ [1 - vehicleCountRngVariance, 1 + vehicleCountRngVariance]`; populate `vehiclesToCreate` with new `Parked` vehicles; transition to `DaySimulation(EARLY_MORNING)`; return true
- [X] T033 [US6] Implement morning vehicle creation helper in `app/src/commonMain/kotlin/syncro/app/game/DayCycleOrchestrator.kt` — distribute computed vehicle count across all `CarDealership` buildings using floor/ceil proportional split (no clustering); assign each new vehicle a randomly chosen `Residential` building as home (multiple vehicles may share same `Residential`, no uniqueness constraint); if no `CarDealership` buildings exist: create zero vehicles and log warning via `GameLogger`; if no `Residential` buildings exist: cap vehicle creation at zero and log warning
- [X] T034 [US6] Implement Day 1 initialization in `app/src/commonMain/kotlin/syncro/app/game/DayCycleOrchestrator.kt` — on game start produce `vehicleCountBase` pre-created vehicles using the same CarDealership distribution and Residential home-assignment logic as the recurring morning transition; boot directly to `DaySimulation(EARLY_MORNING)` with no preceding `NightGeneration` or `NightUpgrade`
- [X] T035 [US6] Complete `app/src/commonTest/kotlin/syncro/app/game/DayCycleOrchestratorTest.kt` with night-cycle tests — `NightUpgrade` no-tick: repeated `onTick()` produces empty `vehiclesToCreate` and no `tourPhase` change; `endNight()` no-op guard returns false outside `NightUpgrade`; morning vehicle count matches `round(f(N) × rng)` formula (fixed seed, day 2+); vehicle distribution across `CarDealership` buildings (floor/ceil split); Day 1 initialization creates `vehicleCountBase` vehicles directly to `EARLY_MORNING`; force-park at 0:00 (in-transit vehicles appear in `vehiclesToPark`); `generateExpansion()` called exactly once per cycle via spy/test double; `endNight()` warning log when no `CarDealership` or no `Residential` buildings

**Dependency order**: T022, T027 → T031 | T028, T031 → T032 | T032 → T033 | T033 → T034 | T034, T029 → T035

**Checkpoint**: `./gradlew :app:check` fully green including all `DayCycleOrchestratorTest` subtests. All 6 user stories complete.

---

## Final Phase: Polish & Cross-Cutting Concerns

- [ ] T036 [P] Run `./gradlew :domain:check` — all domain unit tests pass with zero failures and no UI/platform dependencies; verify `DayPhaseTest`, `GaussianSpatialMapTest`, `VehicleDestinationSelectorTest`, `VehicleDepartureSchedulerTest`, and `CityExpansionTest` are all green
- [ ] T037 [P] Run `./gradlew :app:check` — all app unit tests pass with zero failures; verify `DayCycleOrchestratorTest` is fully green including phase transition, night cycle, and morning creation subtests
- [ ] T038 Update `CLAUDE.md` `Recent Changes` section with a `004-day-night-cycle` entry summarising: DayPhase extensions (EARLY_MORNING/AFTERNOON/LATE_EVENING), GameTourPhase, GaussianSpatialMap, VehicleDestinationSelector, VehicleDepartureScheduler, CityExpansion/revealExpansion, DayCycleOrchestrator

---

## Dependencies & Execution Order

### Phase Dependencies

- **Foundational (Phase 1)**: No external dependencies — start immediately
- **US1 (Phase 2)**: Depends on Foundational
- **US2 (Phase 3)**: Depends on US1 (needs `VehicleDestinationSelector`, `GameLogEvent`)
- **US3 (Phase 4)**: Depends on Foundational + `GameLogger` from US1 (T008); can start once T008 is done
- **US4 (Phase 5)**: Depends on US1 (needs selector statistical tests)
- **US5 (Phase 6)**: Depends on US1 (needs `City.gaussianSpatialMap` in `revealExpansion`); **independent of US2** — can run in parallel with US2
- **US6 (Phase 7)**: Depends on US3 and US5
- **Polish (Final Phase)**: All user stories complete

### User Story Dependency Graph

```
Foundational (Phase 1)
  ├─ US1 (Phase 2) ────────────────── US2 (Phase 3) ─────────────┐
  │                                                               │
  │  US1 (Phase 2) ──── US4 (Phase 5)                           │
  │                                                               ├── US6 (Phase 7)
  │  US1 (Phase 2) ──── US5 (Phase 6) ───────────────────────────┤
  │                                                               │
  └─ US3 (Phase 4) [needs T008 from US1] ────────────────────────┘
```

### Key Parallel Opportunity: US2 ∥ US5

After US1 completes, US2 (T018–T021, scheduler) and US5 (T026–T030, city expansion) are fully independent — they touch different files. This mirrors the planned PR 3 ∥ PR 4 split.

### Parallel Opportunities Within Phases

**Foundational**: T003 and T005 are fully independent — start immediately alongside T001

**US1**: T008, T009, T010 are fully independent — launch together; T012 and T016 (GaussianSpatialMap.kt and its test) launch in parallel after T013 completes

**US2**: T018 (VehicleState.kt) is fully independent — start immediately with the phase

**US5**: T026 (CityExpansion.kt) is fully independent — start immediately with the phase

---

## Parallel Execution Examples

### Foundational Phase — launch simultaneously

```
Task T001: Extend DayPhase.kt (then T002, T004, T007 follow)
Task T003: Create DepartureParameters.kt (independent)
Task T005: Add buildingEntrancesMap to Topology.kt (independent)
```

### US1 Phase — launch simultaneously after Foundational

```
Task T008: Create GameLogger.kt
Task T009: Create SelectionFailureReason.kt
Task T010: Create DepartureAbortReason.kt
Task T013: Implement GaussianSpatialMap.kt
```

### US2 ∥ US5 — launch together after US1 completes

```
Track A (US2 — scheduler):
  T018 → T019 → T020 → T021

Track B (US5 — city expansion):
  T026 → T027, T028, T029 → T030
```

---

## Implementation Strategy

### MVP First (Foundational + US1 only)

1. Complete Phase 1: Foundational (T001–T007)
2. Complete Phase 2: US1 (T008–T017)
3. **STOP and VALIDATE**: `./gradlew :domain:check` — Gaussian map and destination selector tests must be green
4. At this point destination selection and spatial probability map are complete and usable by motion work

### Incremental Delivery

1. **Phase 1** — Foundation → `DayPhaseTest` green
2. **Phase 2** — US1 → destination selector statistical tests green (**MVP**)
3. **Phase 3** — US2 → departure scheduler tests green
4. **Phase 4** — US3 → orchestrator phase transition tests green
5. **Phase 5** — US4 → evening bias tests green
6. **Phase 6** — US5 → city expansion tests green (parallel with Phase 3)
7. **Phase 7** — US6 → full night-cycle tests green
8. **Polish** — both check tasks pass, `CLAUDE.md` updated

### PR Alignment

| PR | Phase(s) | Tasks |
|----|----------|-------|
| PR 1 | Phase 1 (Foundational) | T001–T007 |
| PR 2 | Phase 2 (US1) | T008–T017 |
| PR 3 | Phase 3 (US2) | T018–T021 ∥ PR 4 |
| PR 4 | Phase 6 (US5) | T026–T030 ∥ PR 3 |
| PR 5 | Phases 4, 5, 7 (US3+US4+US6) | T022–T025, T031–T035 |

---

## Notes

- `[P]` tasks touch different files with no dependencies on incomplete tasks — safe to parallelise
- `[Story]` label maps each task to its user story for traceability and independent delivery
- `BuildingType` (`Residential`, `Office`, `ShoppingMall`, `MultiLevelGarage`, `CarDealership`) and `Building.type` already exist (research.md §1) — no implementation task required
- Tests are **required** by FR-036, FR-037, FR-038 — not optional; run `./gradlew :domain:check` and `./gradlew :app:check`
- `domain.simulation.GameLogger` (new interface) is distinct from `app.util.GameLogger` (existing debug string logger object) — see research.md §4; do not confuse them
- `BalanceConfig` is `@Serializable`; renaming `buildingTypeWeights` is safe since no save files exist in this branch (research.md §3)
- `VehicleDestinationSelector` uses `building.occupiedTiles.first()` as the primary tile for Gaussian lookup until a dedicated `primaryTilePos` field is added (data-model.md §VehicleDestinationSelector note)
- `VehicleDepartureScheduler` holds **no mutable state** — all inputs passed per invocation; output depends only on arguments (contracts/interfaces.md §VehicleDepartureScheduler)
- `endNight()` returns false (no-op) from any phase other than `NightUpgrade` (contracts/interfaces.md §DayCycleOrchestrator)
- Multiple vehicles may share the same `Residential` home — there is no uniqueness constraint (spec.md clarifications §2026-05-24)
