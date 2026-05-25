# Tasks: NS Model Vehicle Movement and Rendering

**Input**: Design documents from `specs/005-ns-vehicle-movement/`
**Prerequisites**: plan.md ✅ spec.md ✅ research.md ✅ data-model.md ✅

**Tests**: Included — FR-032, FR-033, FR-034 in spec.md explicitly mandate domain unit tests
and geometry correctness tests.

**Organization**: Tasks grouped by user story; rendering (US4–US5) can be parallelised against
the simulation chain (US1–US3) once the foundational VehicleState refactor is complete.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no in-flight dependencies)
- **[US1]–[US5]**: Which user story this task belongs to
- Exact file paths included in all descriptions

---

## Phase 1: Setup

**Purpose**: Confirm baseline before any changes.

- [X] T001 Run `./gradlew :domain:check :app:check` and confirm zero errors as the starting baseline

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Refactor `VehicleState` — remove `Gridlocked`, add `stationaryTicks` and
`remainingRoute` to `Moving`. All five user stories depend on this compiling cleanly.

**⚠️ CRITICAL**: No user story work can begin until this phase is complete.

- [X] T002 Add `stationaryTicks: Int = 0` and `remainingRoute: List<EdgeId>` fields to `VehicleState.Moving`; remove the `Gridlocked` data object in `domain/src/commonMain/kotlin/syncro/domain/vehicle/VehicleState.kt`
- [X] T003 [P] Migrate all `VehicleState.Gridlocked` pattern-match and construction sites in `domain/` to `Moving(velocity = 0, stationaryTicks = 0, remainingRoute = ...)` — run `./gradlew :domain:check` to locate compiler errors
- [X] T004 [P] Migrate all `VehicleState.Gridlocked` pattern-match and construction sites in `app/` to `Moving(velocity = 0, stationaryTicks = 0, remainingRoute = ...)` — run `./gradlew :app:check` to locate compiler errors
- [X] T005 Ensure `remainingRoute` is populated from `DepartureDecision.route` wherever vehicles transition from `Parked` to `Moving` in `app/src/commonMain/kotlin/syncro/app/game/DayCycleOrchestrator.kt` and any other departure-wiring code in `app/`

**Checkpoint**: `./gradlew :domain:check :app:check` passes with zero errors.

---

## Phase 3: User Story 1 — Moving Vehicles Traverse the City (Priority: P1) 🎯 MVP

**Goal**: The NS model advances all Moving vehicles simultaneously each tick along straight
and multi-edge corridors; vehicles decelerate naturally on their final edge and arrive.

**Independent Test**: Six vehicles in a straight two-edge corridor, fixed seed, 20 ticks.
Verify each vehicle's cell sequence matches hand-computed NS output exactly; no two vehicles
share a cell; lead vehicle reaches the far end in the predicted tick.

### Tests for User Story 1

> Write these tests **first** and confirm they **fail** before implementing T009–T014.

- [X] T006 [P] [US1] Write deterministic 20-tick straight-corridor test: fixed seed, 6 vehicles, assert exact cell-position sequences per FR-033 in `domain/src/commonTest/kotlin/syncro/domain/simulation/VehicleMovementEngineTest.kt`
- [X] T007 [P] [US1] Write cell-exclusivity invariant test: assert no two vehicles occupy the same cell after every tick across 50 varied seeds per FR-032 in `domain/src/commonTest/kotlin/syncro/domain/simulation/VehicleMovementEngineTest.kt`
- [X] T008 [P] [US1] Write arrival deceleration test: vehicle on final route edge gaps to entrance cell, arrives without overshoot, transitions to `Parked` on the correct tick in `domain/src/commonTest/kotlin/syncro/domain/simulation/VehicleMovementEngineTest.kt`

### Implementation for User Story 1

- [X] T009 [US1] Define `VehicleMovementEngine` interface (`fun tick(state, topology, random): SessionState`) in `domain/src/commonMain/kotlin/syncro/domain/simulation/VehicleMovementEngine.kt`
- [X] T010 [US1] Implement cross-edge gap computation in `VehicleMovementEngineImpl` — look ahead along `remainingRoute` edges using `topology.cellPosIndex`; terminate at first occupied cell, blocked node boundary, or destination entrance cell (FR-003) in `domain/src/commonMain/kotlin/syncro/domain/simulation/VehicleMovementEngineImpl.kt`
- [X] T011 [US1] Implement NS four-step pass (acceleration capped by `BalanceConfig.vMax`, braking to gap, dawdling with `dawdlingProbability`, advance) in `VehicleMovementEngineImpl.kt` (FR-002)
- [X] T012 [US1] Implement atomic simultaneous-pass guarantee — collect all new positions from tick N-1 state before mutating; no vehicle's tick-N position depends on another vehicle's tick-N move (FR-007) in `VehicleMovementEngineImpl.kt`
- [X] T013 [US1] Implement vehicle advance across edges — update `position` and drop consumed head from `remainingRoute` when crossing a topology node in `VehicleMovementEngineImpl.kt` (FR-001a, FR-005)
- [X] T014 [US1] Implement arrival detection — after each advance check `topology.entranceMap`; transition vehicle to `Parked(buildingId, dwellRemainingTicks = 0)` and remove it from topology occupancy when position matches entrance cell (FR-012) in `VehicleMovementEngineImpl.kt`

**Checkpoint**: `./gradlew :domain:check` passes. T006 deterministic test produces exact expected sequences.

---

## Phase 4: User Story 2 — Intersection Traversal via Cell-Occupancy (Priority: P2)

**Goal**: Vehicles cross topology nodes using NS cell-occupancy only; output-node conflicts
resolve deterministically; TODO comments mark all signal-check insertion points.

**Independent Test**: X-intersection with four approach vehicles. Verify (a) entry proceeds as
soon as internal-path head cell is free; (b) two vehicles targeting the same output cell in
the same tick → exactly one proceeds; (c) TODO comments exist at every admission point.

### Tests for User Story 2

- [X] T015 [P] [US2] Write intersection admission test — vehicle at last cell of approach edge: unblocked when internal-path head is free; stays when occupied (gap = 0) in `domain/src/commonTest/kotlin/syncro/domain/simulation/VehicleMovementEngineTest.kt`
- [X] T016 [P] [US2] Write output-node conflict test — two vehicles target same downstream cell same tick; assert exactly one advances and the other waits with velocity = 0 (FR-006) in `domain/src/commonTest/kotlin/syncro/domain/simulation/VehicleMovementEngineTest.kt`
- [X] T017 [P] [US2] Write roundabout blocking test — vehicles on roundabout ring edges block each other via NS cell-occupancy identically to straight edges in `domain/src/commonTest/kotlin/syncro/domain/simulation/VehicleMovementEngineTest.kt`

### Implementation for User Story 2

- [X] T018 [US2] Extend gap computation in `VehicleMovementEngineImpl.kt` to handle `TopologyEdge.isIntersectionPath == true` edges: admission via NS cell-occupancy of first internal-path cell only; insert `// TODO: signal-phase check (signalisation branch)` and `// TODO: conflict-matrix check (signalisation branch)` at the admission decision point (FR-004)
- [X] T019 [US2] Extend cross-edge traversal in `VehicleMovementEngineImpl.kt` to follow internal-path edges within an intersection using `TopologyIntersection.internalPaths` and `topology.edges`; gap computation continues through internal paths to the output node
- [X] T020 [US2] Implement output-node conflict resolution in `VehicleMovementEngineImpl.kt` — when two or more vehicles from different internal paths would advance to the same downstream cell in the same tick, select one by deterministic round-robin on `VehicleId.value` (ascending); non-selected vehicles remain with `velocity = 0` (FR-006)

**Checkpoint**: X-intersection independent test scenario passes all assertions.

---

## Phase 5: User Story 3 — Gridlock Detection and Persistent Retry (Priority: P3)

**Goal**: `stationaryTicks` increments every blocked tick and resets on any advance;
`isGridlocked()` returns true when ≥ 60% of active vehicles exceed
`gridlockVehicleThresholdTicks`; `DayCycleOrchestrator.onTick()` runs before the NS pass
every tick.

**Independent Test**: One vehicle permanently blocked — confirm `stationaryTicks` increments
every tick and `velocity = 0` persists. Unblock → vehicle resumes next tick and
`stationaryTicks` resets to 0.

### Tests for User Story 3

- [ ] T021 [P] [US3] Write stationaryTicks lifecycle test — vehicle blocked N ticks then unblocked; assert counter increments per blocked tick and resets to 0 on the first advance tick in `domain/src/commonTest/kotlin/syncro/domain/simulation/VehicleMovementEngineTest.kt`
- [ ] T022 [P] [US3] Write `isGridlocked()` threshold test — construct session with exactly 60% of vehicles at `stationaryTicks = gridlockVehicleThresholdTicks`; assert `isGridlocked()` returns `true` in `app/src/commonTest/kotlin/syncro/app/game/SimulationEngineImplTest.kt`

### Implementation for User Story 3

- [ ] T023 [US3] Implement `stationaryTicks` increment and reset logic in `VehicleMovementEngineImpl.kt` — increment by 1 when vehicle does not advance; reset to 0 when vehicle advances ≥ 1 cell (FR-014, FR-015)
- [ ] T024 [US3] Implement `SimulationEngine.isGridlocked()` in `app/src/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt` — filter active Moving vehicles; count those with `stationaryTicks ≥ config.gridlockVehicleThresholdTicks`; return true when fraction ≥ `config.gridlockCityThresholdPercent`
- [ ] T025 [US3] Expand `SimulationEngineImpl.tick()` in `SimulationEngineImpl.kt`: (1) call `DayCycleOrchestrator.onTick()`, apply `vehiclesToPark` + `vehiclesToCreate` to session state, (2) call `VehicleMovementEngine.tick()` on the updated state — enforcing FR-035 ordering (FR-013 same-tick departure participation)
- [ ] T026 [US3] Inject `VehicleMovementEngine`, `DayCycleOrchestrator`, `TopologyGraph`, and `Random` into `SimulationEngineImpl` constructor; update all construction sites in `app/` (e.g., dependency injection / factory in `app/src/commonMain/kotlin/syncro/app/game/`)

**Checkpoint**: `./gradlew :app:check` passes. Desktop app game loop produces visible vehicle movement in logs/debug output.

---

## Phase 6: User Story 4 — Smooth Animated Vehicle Rendering (Priority: P4)

**Goal**: Vehicles are interpolated between consecutive simulation snapshots using cubic Hermite
interpolation along precomputed `LaneGeometry` paths; vehicles on turn and roundabout tiles
follow circular arcs; heading is always tangent to the path.

**Independent Test**: Desktop app with ≈50 vehicles, 30 seconds. No teleports; visibly curved
paths on turn tiles; no speed jerk at tick boundaries at 120 Hz display.

### Tests for User Story 4

- [ ] T027 [P] [US4] Write `LaneGeometry` arc-correctness test — TurnNE tile produces a 90° arc; inner and outer lane radii match `BalanceConfig.cellsRoadTurnInner` / `cellsRoadTurnOuter`; heading at each sample point is tangent to the arc (FR-021, FR-024) in `composeApp/src/commonTest/kotlin/syncro/ui/game/LaneGeometryTest.kt`
- [ ] T028 [P] [US4] Write endpoint-continuity test — end position + heading of edge E1 matches start position + heading of connected edge E2 for a straight-turn-straight sequence (FR-034) in `composeApp/src/commonTest/kotlin/syncro/ui/game/LaneGeometryTest.kt`

### Implementation for User Story 4

- [ ] T029 [US4] Define `PathPoint(progression: Float, x: Float, y: Float, heading: Float)` and `LaneGeometry(edgeId: EdgeId, points: List<PathPoint>)` with `fun interpolate(progression: Float): PathPoint` (linear between surrounding points) in `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometry.kt`
- [ ] T030 [US4] Define `BuildingSideDirection` enum (`LEFT`, `RIGHT`) and build `Map<CellPos, BuildingSideDirection>` by comparing each entrance `TilePos` to adjacent building `TilePos` values in `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometry.kt` (FR-019a)
- [ ] T031 [P] [US4] Implement `LaneGeometryBuilder` — straight-line `LaneGeometry` for `StraightH` and `StraightV` tile edges (2 `PathPoint`s, t = 0 and t = 1) in `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometryBuilder.kt` (FR-020)
- [ ] T032 [P] [US4] Extend `LaneGeometryBuilder` — 90° circular arc paths for `TurnNE/NW/SE/SW` tiles; inner and outer lane arcs share the tile's geometric centre; headings computed analytically (FR-021, FR-024) in `LaneGeometryBuilder.kt`
- [ ] T033 [P] [US4] Extend `LaneGeometryBuilder` — intersection internal-path geometry (straight-through line, right-turn inner arc, left-turn outer arc) and roundabout circular arc (FR-022, FR-023) in `LaneGeometryBuilder.kt`
- [ ] T034 [US4] Implement same-edge Hermite interpolation in `VehiclePainter` — cubic Hermite with `velocity * VehicleRenderConfig.velocityToTangentScale` as tangent magnitude at t = 0 (snapshot N-1 velocity) and t = 1 (snapshot N velocity) (FR-017) in `composeApp/src/commonMain/kotlin/syncro/ui/game/VehiclePainter.kt`
- [ ] T035 [US4] Implement cross-edge interpolation in `VehiclePainter` — vehicle changed `EdgeId` between snapshots: split at `t_cross = remainingCellsOnE1 / tickVelocity`; interpolate along E1 geometry for `t ∈ [0, t_cross]` then E2 geometry for `t ∈ [t_cross, 1]` (FR-017a) in `VehiclePainter.kt`
- [ ] T036 [US4] Create `VehicleLayer` Compose composable — reads `RenderFrame` from `GameViewModel` via `StateFlow`; computes `t = (currentNs - lastTickNs) / tickIntervalNs`; iterates vehicles in both snapshots and calls `VehiclePainter` for each in `composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleLayer.kt` (FR-016)

**Checkpoint**: Vehicles visible and smoothly animated. `./gradlew :composeApp:run` shows no teleports or speed jerks.

---

## Phase 7: User Story 5 — Vehicle Visual Design and Entry/Exit Animations (Priority: P5)

**Goal**: Each vehicle appears as a coloured 2:1 rectangle with rounded corners, drop shadow,
and two headlight circles. Arrivals fade out with a 90° turn toward the building; departures
fade in with a 90° turn away from the building.

**Independent Test**: Watch a vehicle receive a `DepartureDecision`. Confirm fade-in animation
plays fully within one tick interval. After its route completes, confirm fade-out + turn
animation finishes before the next tick. No vehicle appears or disappears instantaneously.

### Implementation for User Story 5

- [ ] T037 [US5] Define `VehicleRenderConfig` constants object: `ASPECT_RATIO = 2.0f`, `CORNER_RADIUS_FRACTION`, `SHADOW_OFFSET_FRACTION`, `SHADOW_OPACITY`, `HEADLIGHT_RADIUS_FRACTION`, `SCALE_TILES`, `DEFAULT_COLOR`, `VELOCITY_TO_TANGENT_SCALE = 1.0f` in `composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleRenderConfig.kt` (FR-028)
- [ ] T038 [P] [US5] Implement vehicle rectangle drawing — filled rect, 2:1 aspect ratio, rounded corners, rotated to heading angle, centred on interpolated position in `VehiclePainter.kt` (FR-025)
- [ ] T039 [P] [US5] Add drop shadow — offset filled rect at `SHADOW_OPACITY`, drawn before vehicle rect in `VehiclePainter.kt` (FR-026)
- [ ] T040 [P] [US5] Add headlight circles — two small filled circles on the leading face, symmetrically placed relative to width axis in `VehiclePainter.kt` (FR-027)
- [ ] T041 [US5] Implement arrival animation in `VehiclePainter.kt` — vehicle in snapshot N-1 but absent in N: simultaneously rotate 90° toward `BuildingSideDirection` and fade opacity from 1.0 → 0.0 linearly over `t ∈ [0, 1]` (FR-029, FR-031)
- [ ] T042 [US5] Implement departure animation in `VehiclePainter.kt` — vehicle absent in snapshot N-1 but present in N: simultaneously rotate 90° away from `BuildingSideDirection` and fade opacity from 0.0 → 1.0 linearly over `t ∈ [0, 1]` (FR-030, FR-031)
- [ ] T043 [US5] Wire `VehicleLayer` into the main game Compose canvas alongside existing city tile rendering in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt` (or the equivalent root game composable)

**Checkpoint**: Full visual design complete. Animations play. No instantaneous spawns/despawns. Run the desktop app and observe ≥ 30 seconds.

---

## Phase 8: Polish & Cross-Cutting Concerns

- [ ] T044 [P] Grep `domain/` for `// TODO` comments and confirm intersection-admission TODO markers exist at every input-node decision point — should find at least one per `TopologyIntersection.internalPaths` entry path (FR-004)
- [ ] T045 [P] Run full test suite `./gradlew check` — confirm NS model tests (T006–T008), intersection tests (T015–T017), gridlock tests (T021–T022), and geometry tests (T027–T028) all pass (FR-032, FR-033, FR-034)
- [ ] T046 Profile desktop app with ≈200 active vehicles; confirm simulation tick completes in ≤ 8 ms and rendering sustains ≥ 60 FPS — use Kotlin coroutines time measurement in `SimulationEngineImpl` if needed (SC-004, Constitution Principle VI)
- [ ] T047 [P] Tune `VehicleRenderConfig.VELOCITY_TO_TANGENT_SCALE` so vehicle apparent speed looks natural at vMax = 5 cells/tick and 7 ticks/second; update constant in `VehicleRenderConfig.kt`

---

## Dependencies & Execution Order

### Phase Dependencies

```
Phase 1 (Setup)
└── Phase 2 (Foundational) ← BLOCKS all below
        ├── Phase 3 (US1) → Phase 4 (US2) → Phase 5 (US3)   [simulation chain]
        └── Phase 6 (US4) → Phase 7 (US5)                   [rendering chain]
                                    ↑
                        T036/T043 depend on Phase 5
                        being complete for real data
Phase 8 (Polish) ← depends on Phase 5 + Phase 7
```

### User Story Dependencies

- **US1 (P1)**: Requires Phase 2 only — no other story dependency
- **US2 (P2)**: Requires US1 complete — extends `VehicleMovementEngineImpl`
- **US3 (P3)**: Requires US2 complete — adds stationaryTicks tracking + SimulationEngineImpl wiring
- **US4 (P4)**: Requires Phase 2 only — rendering chain is independent of simulation chain; `VehicleLayer` integration (T036, T043) should be done after US3
- **US5 (P5)**: Requires US4 complete — extends `VehiclePainter`

### Parallel Opportunities Per Phase

**Phase 2**: T003 (domain migration) ‖ T004 (app migration) — different module directories

**Phase 3 tests**: T006 ‖ T007 ‖ T008 — different test functions, same file is fine

**Phase 4 tests**: T015 ‖ T016 ‖ T017 — all different test scenarios

**Phase 6**:
- T031 ‖ T032 ‖ T033 — different tile-type implementations in `LaneGeometryBuilder`
- T029 and T030 first, then T031/T032/T033 in parallel, then T034 → T035 → T036

**Phase 7**: T038 ‖ T039 ‖ T040 — different draw calls in `VehiclePainter`

**Cross-phase parallel**: Entire Phase 6 + Phase 7 can proceed in parallel with Phases 3–5 once Phase 2 is done.

---

## Parallel Execution Examples

### User Story 1 — within-story parallelism

```
# Write all three tests in parallel (all in VehicleMovementEngineTest.kt):
T006: 20-tick deterministic corridor test
T007: Cell-exclusivity invariant test
T008: Arrival deceleration test

# Implementation is sequential (each step builds on prior):
T009 (interface) → T010 (gap) → T011 (NS steps) → T012 (advance) → T013 (arrival) → T014 (atomic)
```

### Simulation vs Rendering — cross-story parallelism

```
# After Phase 2 completes:
Developer A (simulation):
  Phase 3 → Phase 4 → Phase 5

Developer B (rendering):
  Phase 6 (T029, T030 → T031 ‖ T032 ‖ T033 → T034 → T035 → T036)
  → Phase 7 (T037 → T038 ‖ T039 ‖ T040 → T041 → T042 → T043)
```

---

## Implementation Strategy

### MVP Scope (simulation only, no rendering)

1. Complete Phase 1 + Phase 2 (baseline + VehicleState refactor)
2. Complete Phase 3 (US1: basic NS model)
3. Complete Phase 4 (US2: intersection traversal)
4. Complete Phase 5 (US3: gridlock + game loop wiring)
5. **STOP and VALIDATE**: `./gradlew check` passes; verify vehicle movement in logs/debug
6. Proceed to rendering (Phases 6–7) as next sprint

### Full Delivery (incremental)

1. Phase 2 → Phase 3 → Phase 4 → Phase 5 — playable simulation
2. Phase 6 → Phase 7 — visible vehicles
3. Phase 8 — performance tuning and polish

---

## Notes

- `[P]` = different files or independent functions; safe to run in parallel
- `[US1]–[US5]` labels map to spec.md user stories
- Tests are **mandatory** — FR-032, FR-033, FR-034 require them before merge
- All intersection admission points **must** have `// TODO` signal-check comments (FR-004)
- Commit after each checkpoint; each PR (PR-A through PR-E from plan.md) maps to one or two phases
- `./gradlew :domain:check` is fast and should be run after every domain task
