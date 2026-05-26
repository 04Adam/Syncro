# Implementation Plan: NS Model Vehicle Movement and Rendering

**Branch**: `005-ns-vehicle-movement` | **Date**: 2026-05-25 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/005-ns-vehicle-movement/spec.md`

## Summary

Implement the Nagel–Schreckenberg vehicle movement simulation in `domain/` and wire it into
the existing game loop via `app/`, then add smooth Compose-based vehicle rendering in `ui/`.
The key domain changes are: removing `VehicleState.Gridlocked` (replaced by `Moving(velocity=0)`),
adding `stationaryTicks` and `remainingRoute` to `VehicleState.Moving`, implementing
`VehicleMovementEngine`, and expanding `SimulationEngineImpl.tick()` to orchestrate departures
then movement. The rendering work adds `LaneGeometry` precomputation and a Compose vehicle
painter with Hermite interpolation and entry/exit animations.

## Technical Context

**Language/Version**: Kotlin 2.3, JRE 26  
**Primary Dependencies**: Compose Multiplatform (latest stable), kotlinx.coroutines, kotlinx.serialization  
**Storage**: N/A — no new persistence; `VehicleState.Moving` gains new fields with `= 0` /
`= emptyList()` defaults, preserving kotlinx.serialization backward compatibility for saved
sessions (existing Parked vehicles reload cleanly; Moving vehicles were not previously
serializable mid-simulation)  
**Testing**: Kotlin Test + JUnit 5 via `./gradlew :domain:check`  
**Target Platform**: Desktop JVM (primary), Android (secondary)  
**Project Type**: Compose Multiplatform desktop + Android game  
**Performance Goals**: ≥ 60 FPS with ≈ 200 active vehicles; ≤ 8 ms per simulation tick  
**Constraints**: NS tick on `Dispatchers.Default`; renderer reads `StateFlow` on main thread;
no blocking calls on `Dispatchers.Main`; `VehicleMovementEngine` must be deterministic given
fixed `Random` seed  
**Scale/Scope**: ≈ 200 vehicles, O(100s) of tiles, 7 ticks/second nominal tick rate

## Constitution Check

| Principle | Status | Notes |
|---|---|---|
| I. Layered Architecture | ✅ Pass | `VehicleMovementEngine` in domain/; `SimulationEngineImpl` wiring in app/; `LaneGeometry`, rendering in composeApp/. No cross-layer shortcuts. |
| II. Compose Multiplatform First | ✅ Pass | All rendering in Compose; no AWT/Swing. |
| III. Kotlin-First | ✅ Pass | Sealed interfaces, data classes, immutable domain state, injected `Random`. |
| IV. Small, Independent PRs | ✅ Pass | See PR breakdown below — 5 PRs, each ≤ 2 modules, each ≤ 3–4 hours. |
| V. Simulation Correctness | ✅ Pass | FR-032/033/034 mandate domain unit tests; `VehicleMovementEngine` accepts injected `Random`. |
| VI. 60 FPS Target | ✅ Pass | NS engine on `Dispatchers.Default`; `LaneGeometry` precomputed once; renderer interpolates from `StateFlow`. |

**No violations — no Complexity Tracking required.**

## Project Structure

### Documentation (this feature)

```text
specs/005-ns-vehicle-movement/
├── plan.md              ← this file
├── research.md          ← Phase 0 output
├── data-model.md        ← Phase 1 output
└── tasks.md             ← Phase 2 output (/speckit.tasks — NOT created here)
```

### Source Code

```text
domain/src/commonMain/kotlin/syncro/domain/
  vehicle/
    VehicleState.kt          # ADD stationaryTicks + remainingRoute to Moving; REMOVE Gridlocked
  simulation/
    VehicleMovementEngine.kt # NEW interface
    VehicleMovementEngineImpl.kt # NEW implementation
domain/src/commonTest/kotlin/syncro/domain/
  simulation/
    VehicleMovementEngineTest.kt # NEW — deterministic 20-tick scenario, cell-exclusivity, etc.

app/src/commonMain/kotlin/syncro/app/game/
  SimulationEngineImpl.kt    # EXPAND tick() — wire orchestrator then movement engine
  # GameLoop.kt — NO changes needed

composeApp/src/commonMain/kotlin/syncro/ui/game/
  LaneGeometry.kt            # NEW — PathPoint, LaneGeometry, BuildingSideDirection
  LaneGeometryBuilder.kt     # NEW — builds LaneGeometry from TopologyGraph
  VehicleRenderConfig.kt     # NEW — constants record
  VehiclePainter.kt          # NEW — Compose drawing logic (NS Hermite interp + animations)
  VehicleLayer.kt            # NEW — Compose composable; reads RenderFrame from ViewModel
```

## PR Breakdown (Constitution IV)

| PR | Layer tag | Modules | Description | Prerequisite |
|---|---|---|---|---|
| PR-A | [domain] | domain | Remove `VehicleState.Gridlocked`; add `stationaryTicks` + `remainingRoute` to `VehicleState.Moving`; migrate all call-sites; update tests | none |
| PR-B | [domain] | domain | `VehicleMovementEngineImpl` — NS model, gap computation, intersection admission (cell-occupancy + TODO comments), output-node conflict resolution, arrival, gridlock detection | PR-A |
| PR-C | [app] | app | Expand `SimulationEngineImpl.tick()` — wire `DayCycleOrchestrator.onTick()` then `VehicleMovementEngine.tick()`; implement `isGridlocked()` | PR-B |
| PR-D | [ui] | composeApp | `LaneGeometry` + `LaneGeometryBuilder` + `BuildingSideDirection` + `VehicleRenderConfig`; geometry unit tests (arc radii, heading tangency) | PR-A |
| PR-E | [ui] | composeApp | `VehiclePainter` + `VehicleLayer` — Hermite interpolation, arrival/departure animations, visual design | PR-C, PR-D |

## Complexity Tracking

> No violations — section omitted.
