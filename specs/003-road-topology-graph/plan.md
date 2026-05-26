# Implementation Plan: Road Topology Graph

**Branch**: `003-road-topology-graph` | **Date**: 2026-05-24 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `/specs/003-road-topology-graph/spec.md`

## Summary

Introduce a correct, fully-tested `TopologyGraph` into the `domain` module by: (1) fixing the existing topology construction bugs in `HardCodedCityGenerator` and moving all construction logic into `City` initialization; (2) adding `TileLocation`, building entrance/exit precomputed maps, and a `cellPosToTileLocation` O(1) index; and (3) implementing multi-target Dijkstra for `shortestPath(from, destinations)`. All six NS cell-count constants move to `BalanceConfig`. Every behaviour is covered by domain unit tests runnable via `./gradlew :domain:check`.

## Technical Context

**Language/Version**: Kotlin 2.3, JRE 26  
**Primary Dependencies**: Kotlin stdlib (PriorityQueue for Dijkstra), kotlin-test + JUnit 5  
**Storage**: N/A  
**Testing**: `./gradlew :domain:check` — Kotlin Test, JUnit 5, `HardCodedCityGenerator` as primary fixture  
**Target Platform**: commonMain (JVM + Android via Kotlin Multiplatform)  
**Project Type**: Domain library (pure Kotlin, no platform dependencies)  
**Performance Goals**: topology construction <500 ms; `cellPosToTileLocation` O(1); ≥200 `shortestPath` calls per simulation tick (~130 ms)  
**Constraints**: No UI/platform code; no external graph library; immutable `TopologyGraph` after construction; all query methods thread-safe by immutability  
**Scale/Scope**: Hard-coded city fixture (≈30×26 tile grid, ≈25 intersections, 14 buildings); all tests run against this fixture plus small synthetic topologies

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Layered Architecture | ✅ PASS | All work in `domain/`. No `app/` or `ui/` imports. |
| II. Compose Multiplatform First | ✅ N/A | No UI work in this branch. |
| III. Kotlin-First | ✅ PASS | Pure Kotlin, immutable data classes, Kotlin stdlib PriorityQueue, no raw threads. |
| IV. Small PRs (3–4 h) | ✅ PASS with split | Feature is large; decomposed into 3 PRs each ≤ 3–4 h and touching domain only (≤ 2 modules). See PR split below. |
| V. Simulation Correctness | ✅ PASS | All public behaviors covered by unit tests; deterministic construction; no `System.currentTimeMillis()` in domain. |
| VI. 60 FPS | ✅ PASS | `shortestPath` is stateless/immutable; dispatching to `Dispatchers.Default` is the caller's (app-layer) responsibility per Constitution VI. Domain provides the thread-safe method. |

### PR Split (Constitution IV)

| PR | Scope | Estimated time |
|----|-------|---------------|
| PR-A `[domain]` | Fix `isIntersectionType()` / `isRoadOnly()` to exclude turn tiles; move topology construction from `HardCodedCityGenerator` into a `TopologyBuilder` invoked from `City.create()`; add 6 cell-count constants to `BalanceConfig`; implement correct per-tile cell count (including turn inner/outer arc); add correct internal path cell counts. Fix `HardCodedCityGenerator` to call `City.create()`. Update `HardCodedCityGeneratorTest` to assert correct edge cell counts. | 3–4 h |
| PR-B `[domain]` | Add `TileLocation` type; build the `cellPosIndex: Map<CellPos, TileLocation>` precomputed in `TopologyBuilder`; add `cellPosToTileLocation()` extension function on `TopologyGraph`; build exit map (`BuildingId → List<CellPos>`) and entrance map (`CellPos → BuildingId>`) from building entrance tiles; add them to `TopologyGraph`; unit tests for FR-006, FR-007, SC-002, SC-005. | 3–4 h |
| PR-C `[domain]` | Add `shortestPath(from: CellPos, destinations: List<CellPos>): List<EdgeId>?` multi-target Dijkstra extension function; unit tests for FR-008, FR-009, FR-010, FR-011, FR-012 (concurrent callers), SC-003, SC-006 (throughput ≥200/tick). | 3 h |

## Project Structure

### Documentation (this feature)

```text
specs/003-road-topology-graph/
├── plan.md              # This file
├── research.md          # Phase 0 output
├── data-model.md        # Phase 1 output
└── tasks.md             # Phase 2 output (/speckit.tasks — not created by /speckit.plan)
```

### Source Code (repository root)

```text
domain/src/commonMain/kotlin/syncro/domain/
  city/
    City.kt                    # CHANGE: City.create() factory; topology derived here
    CityGenerator.kt           # unchanged
    HardCodedCityGenerator.kt  # CHANGE: remove buildTopology(); call City.create()
    Topology.kt                # CHANGE: add TileLocation; add TopologyGraph fields
                               #         (cellPosIndex, exitMap, entranceMap);
                               #         add extension fns (cellPosToTileLocation, shortestPath)
    TopologyBuilder.kt         # NEW: TopologyBuilder internal class (construction algorithm)
    TileType.kt                # CHANGE: promote opposite()/step()/connectedArms()
                               #         out of HardCodedCityGenerator to be public extensions
    CellPos.kt                 # unchanged
    Identifiers.kt             # unchanged
    TilePos.kt                 # unchanged
    Building.kt                # unchanged
  simulation/
    BalanceConfig.kt           # CHANGE: add 6 cell-count constants

domain/src/commonTest/kotlin/syncro/domain/
  city/
    HardCodedCityGeneratorTest.kt  # UPDATE: add cell-count assertions
    TopologyGraphTest.kt           # NEW: FR-001…FR-013 + SC-001…SC-006 unit tests
```

**Structure Decision**: Single `domain` module only. All new code goes in `domain/city/` (topology types + builder) and `domain/simulation/` (BalanceConfig constants). Tests live in `domain/commonTest`. No new modules required; this branch touches only `domain`.

## Complexity Tracking

> No constitution violations.
