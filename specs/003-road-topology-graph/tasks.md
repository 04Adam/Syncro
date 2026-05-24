---
description: "Task list for Road Topology Graph feature implementation"
---

# Tasks: Road Topology Graph

**Input**: Design documents from `/specs/003-road-topology-graph/`
**Feature branch**: `003-road-topology-graph`
**Module**: `domain` only — no app/ui/platform code

**Tests**: Included — FR-013 explicitly requires every public behaviour be covered by unit tests runnable via `./gradlew :domain:check`.

**Organization**: Tasks are grouped by user story to enable independent implementation and testing per PR (PR-A → US1, PR-B → US2, PR-C → US3 per plan.md).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no shared dependency)
- **[Story]**: Which user story this task belongs to (US1, US2, US3)
- Exact file paths included in every description

---

## Phase 1: Setup

**Purpose**: Confirm baseline — no new files, just verify the starting point is clean.

- [ ] T001 Verify `./gradlew :domain:check` passes on the current branch before any changes

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Type-system additions and constant definitions that ALL three user stories depend on. No construction logic yet — just the shared vocabulary.

**⚠️ CRITICAL**: User stories US1, US2, US3 cannot begin until T002–T004 are complete.

- [ ] T002 [P] Add 6 cell-count constants (`cellsRoadStraight`, `cellsRoadTurnOuter`, `cellsRoadTurnInner`, `cellsInternalStraight`, `cellsInternalRight`, `cellsInternalLeft`) with defaults 3/4/3/3/3/4 to `domain/src/commonMain/kotlin/syncro/domain/simulation/BalanceConfig.kt`
- [ ] T003 [P] Promote `isIntersectionTile()`, `isRoadTile()`, `connectedArms()`, `roadExitDir(entryArm: CardinalDir)`, and `roadCells(entryArm: CardinalDir, config: BalanceConfig)` from private helpers in `HardCodedCityGenerator` to public extension functions on `TileType` in `domain/src/commonMain/kotlin/syncro/domain/city/TileType.kt`; `isIntersectionTile()` returns true only for `IntersectionX`, `IntersectionT`, `Roundabout`; turn tiles return false
- [ ] T004 [P] Promote `CardinalDir.opposite()`, `CardinalDir.rotate90CW()`, `CardinalDir.rotate90CCW()`, and `TilePos.step(dir: CardinalDir)` from private helpers in `HardCodedCityGenerator` to public extension functions in `domain/src/commonMain/kotlin/syncro/domain/city/TileType.kt` (CardinalDir) and `domain/src/commonMain/kotlin/syncro/domain/city/TilePos.kt` (TilePos.step)

**Checkpoint**: Foundation ready — user story implementation can now begin

---

## Phase 3: User Story 1 — Topology Derived at City Construction (Priority: P1) 🎯 MVP

**Goal**: Every `City` object produced by any `CityGenerator` immediately carries a fully-constructed `TopologyGraph` encoding all directed road-lane and internal intersection path edges with correct per-tile cell counts. No downstream system needs to scan the tile grid for routing.

**Independent Test**: Construct `TopologyGraph` from `HardCodedCityGenerator` city. Assert (a) every `IntersectionX` has 4 in + 4 out port nodes + 12 internal path edges; every `IntersectionT` has 3 in + 3 out + 6 internal paths; (b) every pair of adjacent intersections has exactly 2 directed road-lane edges; (c) straight edges carry `N×3` cells; turn outer-arc edges carry 4 cells, inner-arc carry 3 cells.

### Tests for User Story 1 ⚠️ Write first — must FAIL before implementation

- [ ] T005 [P] [US1] Add cell-count assertions to `domain/src/commonTest/kotlin/syncro/domain/city/HardCodedCityGeneratorTest.kt`: verify each road-lane edge has `cellCount ≥ 1`; verify a known straight segment of N tiles carries `N×3` cells; verify known turn edges carry 3 or 4 cells per arc direction
- [ ] T006 [P] [US1] Create `domain/src/commonTest/kotlin/syncro/domain/city/TopologyGraphTest.kt` with FR-001/FR-002/FR-003 construction tests: assert `TopologyGraph` is derived from `City` (not from `HardCodedCityGenerator` directly), assert `IntersectionX` node and internal-path counts, assert `IntersectionT` node and internal-path counts, assert two directed road-lane edges exist for every connected intersection pair

### Implementation for User Story 1

- [ ] T007 [US1] Create `domain/src/commonMain/kotlin/syncro/domain/city/TopologyBuilder.kt` as an `internal` class with `build()` function implementing Phase 1 (create input/output port nodes for each connected arm of every intersection tile using `TileType.connectedArms()`) and Phase 2 (create internal path edges using `internalPathCells(fromArm, toArm, config)` based on `rotate90CCW`/`opposite`/`rotate90CW` for right/straight/left paths)
- [ ] T008 [US1] Extend `TopologyBuilder.kt` with Phase 3 road-lane edge tracing: for each intersection output arm, trace via `TilePos.step()` while `isRoadTile()`, accumulating `TileSegment(tilePos, cells)` using `roadCells(entryArm, config)` and `roadExitDir(entryArm)`, stopping at next intersection; construct `EdgeId = "road_<col1>_<row1>_<arm>_<col2>_<row2>"` and guard against duplicate traces
- [ ] T009 [US1] Refactor `domain/src/commonMain/kotlin/syncro/domain/city/City.kt` to add `companion object` factory `City.create(tiles, buildings, day, config)` that instantiates `TopologyBuilder(tiles, buildings, config).build()` and stores the result; primary constructor becomes `internal` (or keeps explicit-topology secondary constructor for tests)
- [ ] T010 [US1] Update `domain/src/commonMain/kotlin/syncro/domain/city/HardCodedCityGenerator.kt` to remove `buildTopology()` and call `City.create(tiles, buildings, day, config)` instead of constructing `City` directly
- [ ] T011 [US1] Add FR-004 and FR-005 tests to `domain/src/commonTest/kotlin/syncro/domain/city/TopologyGraphTest.kt`: verify all 6 cell-count constants are sourced from `BalanceConfig` (parameterized test with a modified config); verify no app/ui types are imported; verify `cellCount ∈ {3, 4}` for all internal path edges

**Checkpoint**: User Story 1 fully functional — `./gradlew :domain:check` passes for FR-001 through FR-005

---

## Phase 4: User Story 2 — Building Entrance/Exit Lookup and Position Resolution (Priority: P2)

**Goal**: At city construction time, `TopologyGraph` precomputes exit cells (last cell per directed lane per entrance tile → spawn point) and entrance cells (first cell per directed lane → arrival detection), plus a `cellPosIndex` for O(1) `cellPosToTileLocation` queries returning `TileLocation(tilePos, edgeId, progression)` for smooth vehicle rendering.

**Independent Test**: For every building in hard-coded city: exit cell count = 2×(entrance tile count); each exit cell is the last cell of its directed lane; each entrance cell resolves correctly in the entrance map; no cell appears in both maps. For every road-lane `CellPos`: `cellPosToTileLocation` returns a non-null `TileLocation` with `progression ∈ (0.0, 1.0]`.

### Tests for User Story 2 ⚠️ Write first — must FAIL before implementation

- [ ] T012 [P] [US2] Add FR-006, FR-007, SC-002, SC-005 tests to `domain/src/commonTest/kotlin/syncro/domain/city/TopologyGraphTest.kt`: assert `exitMap[bid].size == 2 × building.entrances.size` for all buildings; assert exit/entrance cell disjointness; assert `cellPosToTileLocation` returns non-null for every road-lane cell; assert `progression ∈ (0.0, 1.0]`; assert null returned for unknown `EdgeId`; assert concurrent reads from multiple coroutines produce consistent results (SC-002)

### Implementation for User Story 2

- [ ] T013 [US2] Add `data class TileLocation(val tilePos: TilePos, val edgeId: EdgeId, val progression: Float)` to `domain/src/commonMain/kotlin/syncro/domain/city/Topology.kt`; enforce `progression ∈ (0.0, 1.0]` in `init { require(progression > 0f && progression <= 1f) }`
- [ ] T014 [US2] Add `cellPosIndex: Map<CellPos, TileLocation>`, `exitMap: Map<BuildingId, List<CellPos>>`, and `entranceMap: Map<CellPos, BuildingId>` fields to `TopologyGraph` in `domain/src/commonMain/kotlin/syncro/domain/city/Topology.kt`
- [ ] T015 [US2] Extend `TopologyBuilder.kt` road-lane edge tracing (Phase 3) to build `cellPosIndex` entries inline: track `globalCell` across segments; for each `(tilePos, cellsInTile)` segment and each `localCell in 0 until cellsInTile`, insert `CellPos(edgeId, globalCell+localCell) → TileLocation(tilePos, edgeId, (localCell+1).toFloat()/cellsInTile)` into `cellPosIndex`
- [ ] T016 [US2] Extend `TopologyBuilder.kt` road-lane edge tracing (Phase 4 inline) to build building maps: for each segment, check if `tilePos` matches any `building.entrances` entry; if so, set `entranceMap[CellPos(edgeId, startGlobalCell)] = buildingId` and append `CellPos(edgeId, startGlobalCell + cellsInTile - 1)` to `exitMap[buildingId]`; assert entrance/exit disjointness at build time
- [ ] T017 [US2] Add `fun TopologyGraph.cellPosToTileLocation(pos: CellPos): TileLocation? = cellPosIndex[pos]` extension function to `domain/src/commonMain/kotlin/syncro/domain/city/Topology.kt`

**Checkpoint**: User Story 2 fully functional — `./gradlew :domain:check` passes for FR-006, FR-007, SC-002, SC-005

---

## Phase 5: User Story 3 — Shortest-Path Route Between Two Positions (Priority: P3)

**Goal**: `shortestPath(from: CellPos, destinations: List<CellPos>): List<EdgeId>?` multi-target Dijkstra returns the ordered edge sequence from `from` to the nearest cell in `destinations` by total cell count; returns `emptyList()` if `from ∈ destinations`; returns null if no destination is reachable; sustains ≥200 calls per 130ms simulation tick.

**Independent Test**: For each building in hard-coded city: `shortestPath(spawnCell, entryCells)` returns non-null; path ends at one of the provided destination cells; total cell count ≤ manually computed alternative; 200 sequential calls complete in ≤130ms.

### Tests for User Story 3 ⚠️ Write first — must FAIL before implementation

- [ ] T018 [P] [US3] Add FR-008 through FR-012, SC-003, SC-006 tests to `domain/src/commonTest/kotlin/syncro/domain/city/TopologyGraphTest.kt`: same-edge destination returns single-edge path; source-in-destinations returns `emptyList()`; disconnected subgraph returns null; multiple concurrent callers return consistent results; 200 sequential calls across all building pairs complete within 130ms (SC-006 throughput test)

### Implementation for User Story 3

- [ ] T019 [US3] Add `fun TopologyGraph.shortestPath(from: CellPos, destinations: List<CellPos>): List<EdgeId>?` extension function to `domain/src/commonMain/kotlin/syncro/domain/city/Topology.kt` implementing: (1) same-cell fast path returning `emptyList()` if `from ∈ destinations`; (2) seed Dijkstra at `edges[from.edgeId].to` node with distance `edges[from.edgeId].cellCount - from.cell`; (3) `PriorityQueue<Pair<Int, NodeId>>` ordered by distance; (4) for each settled node check if any destination's edge starts there (`edges[dest.edgeId].from == settledNode`) and track best candidate; (5) stop when settled distance exceeds best candidate total; (6) reconstruct path via `prev: Map<NodeId, Pair<NodeId, EdgeId>>` table; prepend `from.edgeId` to result; return null if no destination settled

**Checkpoint**: User Story 3 fully functional — `./gradlew :domain:check` passes for FR-008 through FR-013, SC-003, SC-006

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: Validation across all three user stories and code quality.

- [ ] T020 [P] Run `./gradlew :domain:check` and confirm all tests in `TopologyGraphTest.kt` and `HardCodedCityGeneratorTest.kt` pass with zero failures
- [ ] T021 [P] Run `./gradlew detekt` and resolve any lint warnings introduced in changed files (`Topology.kt`, `TopologyBuilder.kt`, `City.kt`, `HardCodedCityGenerator.kt`, `TileType.kt`, `BalanceConfig.kt`)

---

## Dependencies & Execution Order

### Phase Dependencies

- **Foundational (Phase 2)**: No dependencies — start immediately after T001 passes
- **US1 (Phase 3)**: Depends on Phase 2 completion (T002–T004) — BLOCKS US2 and US3
- **US2 (Phase 4)**: Depends on Phase 3 completion (T007–T010 implementation done)
- **US3 (Phase 5)**: Depends on Phase 3 completion; US2 must also be complete for destination cells to exist in entrance map
- **Polish (Phase 6)**: Depends on all user story phases complete

### User Story Dependencies

- **US1**: Requires Foundational complete; no dependency on US2/US3
- **US2**: Requires US1 complete (TopologyBuilder edge tracing must exist to extend); no dependency on US3
- **US3**: Requires US2 complete (entrance map cells used as destinations in tests)

### Within Each User Story

- Tests (T005/T006, T012, T018) MUST be written and verified to FAIL before implementation begins
- TopologyBuilder construction phases are sequential: Phase 1 nodes → Phase 2 internal paths → Phase 3 road-lane tracing → Phase 4 building maps
- `City.create()` (T009) requires `TopologyBuilder.build()` to be complete (T007–T008)
- `HardCodedCityGenerator` update (T010) requires `City.create()` to exist (T009)
- `TileLocation` type (T013) must exist before `TopologyGraph` fields (T014) that reference it
- `cellPosToTileLocation` extension (T017) requires both `TileLocation` (T013) and `cellPosIndex` field (T014)

### Parallel Opportunities

- **Phase 2**: T002, T003, T004 — three different files, fully parallel
- **US1 tests**: T005 and T006 — different files, fully parallel
- **US2 tests**: T012 — can be written in parallel with US3 test T018 once US1 is done
- **Polish**: T020 and T021 — independent tools, fully parallel

---

## Parallel Example: Phase 2

```bash
# All three foundational tasks in parallel:
Task: "Add 6 cell-count constants to BalanceConfig.kt"                    # T002
Task: "Promote TileType extensions in TileType.kt"                        # T003
Task: "Promote CardinalDir/TilePos extensions in their respective files"  # T004
```

## Parallel Example: User Story 1 Tests

```bash
# Write both test files simultaneously:
Task: "Add cell-count assertions to HardCodedCityGeneratorTest.kt"        # T005
Task: "Create TopologyGraphTest.kt with FR-001/FR-002/FR-003 tests"       # T006
```

---

## Implementation Strategy

### MVP First (User Story 1 Only — PR-A)

1. Complete Phase 1: Verify baseline
2. Complete Phase 2: Foundational (T002–T004)
3. Write US1 tests first (T005–T006), confirm they fail
4. Complete US1 implementation (T007–T011)
5. **STOP and VALIDATE**: `./gradlew :domain:check` passes for US1 tests
6. Open PR-A

### Incremental Delivery (PR-B, then PR-C)

1. US1 complete → US2 (T012–T017), opens PR-B
   - Write T012 tests first, confirm fail
   - Implement T013–T017
   - Validate independently
2. US2 complete → US3 (T018–T019), opens PR-C
   - Write T018 tests first, confirm fail
   - Implement T019
   - Validate with throughput test (SC-006)
3. Polish (T020–T021), merge

### Estimated Time (from plan.md)

- PR-A (Phase 2 + Phase 3): ~3–4 h
- PR-B (Phase 4): ~3–4 h
- PR-C (Phase 5 + Phase 6): ~3 h

---

## Notes

- **[P]** tasks = different files or truly independent operations — safe to run in parallel
- **[Story]** label maps each task to the user story it advances
- All 6 cell-count constants MUST come from `BalanceConfig`, never as magic numbers in `TopologyBuilder`
- `TopologyBuilder` is `internal` — not part of the public domain API
- `TopologyGraph` is fully immutable after `build()` — thread safety by construction, no locks
- Turn tile cell counts depend on travel direction (inner arc = 3, outer arc = 4); the logic is in `TileType.roadCells(entryArm, config)` (T003)
- Test fixture: `HardCodedCityGenerator` as primary; small synthetic `TopologyGraph` objects for edge cases
- Performance target: construction <500 ms; `cellPosToTileLocation` O(1); `shortestPath` ≥200/130ms
