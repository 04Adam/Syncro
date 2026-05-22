# Implementation Plan: Core Game — Syncro

**Branch**: `001-core-game-spec` | **Date**: 2026-05-11 | **Spec**: [spec.md](spec.md)
**Input**: Feature specification from `specs/001-core-game-spec/spec.md`

## Summary

Syncro is a minimalist city-traffic optimisation game in the Mini Motorways visual style.
The player manages a procedurally growing city by upgrading intersection traffic light systems,
drawing greenways (phase-coordinated signal corridors), and responding to random events, all
while keeping traffic metrics healthy enough to delay city-wide gridlock. The session ends on
gridlock; the primary score is in-game time survived with per-metric grades.

Technical approach: three-module Compose Multiplatform project (domain / app / composeApp)
with a coroutine-driven game loop, Compose Canvas tile rendering, A* routing on a derived
topology graph, Nagel–Schreckenberg discrete cell simulation, and kotlinx.serialization
session persistence.

## Technical Context

**Language/Version**: Kotlin 2.3, JRE 26
**Primary Dependencies**: Compose Multiplatform (latest stable), kotlinx.coroutines,
kotlinx.serialization, kotlin-test + JUnit 5, Detekt (static analysis)
**Storage**: Local filesystem — single JSON session file via kotlinx.serialization;
`expect/actual` for platform file path resolution
**Testing**: Kotlin Test + JUnit 5 for `domain` and `app` unit/integration tests;
Compose UI test library for `composeApp` UI tests
**Target Platform**: Desktop JVM primary (JRE 26); Android secondary
**Project Type**: Compose Multiplatform desktop/mobile game
**Performance Goals**: ≥ 60 FPS; ≤ 8 ms simulation tick; ≤ 200 active vehicles
**Constraints**: Fully offline; single save slot; deterministic simulation (seeded RNG);
no external services; ≤ 200 vehicles on reference desktop build
**Scale/Scope**: ~50–300 intersections at peak; 3 developers; short academic timeline

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-checked after Phase 1 design.*

| Principle | Status | Notes |
|-----------|--------|-------|
| I. Layered Architecture | ✅ PASS | Three Gradle modules enforce domain→app→composeApp boundary at compile time |
| II. Compose Multiplatform First | ✅ PASS | All UI in composeApp/commonMain; file I/O via expect/actual |
| III. Kotlin-First | ✅ PASS | Sealed classes for all ADTs; coroutines for game loop; immutable domain entities |
| IV. Small PRs (3–4 h) | ✅ PASS | Tasks decomposed to single-layer, single-subsystem slices (see tasks.md) |
| V. Simulation Correctness | ✅ PASS | GameClock and Random injected as interfaces; all domain logic unit-tested |
| VI. 60 FPS Target | ✅ PASS | Simulation on Dispatchers.Default; UI collects StateFlow on Main |

No violations. Complexity Tracking section omitted.

## Project Structure

### Documentation (this feature)

```text
specs/001-core-game-spec/
├── plan.md          # this file
├── research.md      # Phase 0 research findings
├── data-model.md    # Phase 1 domain entity definitions
├── quickstart.md    # Phase 1 build & run guide
├── contracts/       # Phase 1 interface contracts
│   ├── simulation-engine.md
│   ├── game-state.md
│   ├── player-action.md
│   ├── platform-io.md
│   └── game-clock.md
└── tasks.md         # Phase 2 output (/speckit.tasks)
```

### Source Code (repository root)

```text
domain/
├── build.gradle.kts
└── src/
    ├── commonMain/kotlin/syncro/domain/
    │   ├── city/            # City, RoadSegment, Intersection, Building
    │   ├── vehicle/         # Vehicle, VehicleState, routing
    │   ├── traffic/         # TrafficLightSystem, SignalPhase, IntersectionAutomation
    │   ├── greenway/        # Greenway, phase-offset algorithm
    │   ├── simulation/      # SimulationEngine interface, BalanceConfig, GameClock interface
    │   ├── events/          # TrafficEvent sealed hierarchy
    │   ├── metrics/         # PerformanceSnapshot, MetricCalculator
    │   └── persistence/     # SessionState, @Serializable wrappers
    └── commonTest/kotlin/syncro/domain/

app/
├── build.gradle.kts          # depends on :domain
└── src/
    ├── commonMain/kotlin/syncro/app/
    │   ├── game/             # GameViewModel, GameLoop, SimulationEngineImpl
    │   ├── upgrades/         # UpgradeService, UpgradeInventory management
    │   ├── events/           # EventService, penalty accumulation
    │   ├── growth/           # CityGrowthService, procedural expansion
    │   └── persistence/      # SessionRepository, PlatformIO expect declarations
    └── commonTest/kotlin/syncro/app/

composeApp/
├── build.gradle.kts          # depends on :app; Compose Multiplatform plugin
└── src/
    ├── commonMain/kotlin/syncro/ui/
    │   ├── game/             # GameScreen, CityCanvas, InputHandler
    │   ├── hud/              # MetricsGraph, BalanceHUD, DayClockDisplay
    │   ├── panels/           # IntersectionPanel, UpgradeShopPanel
    │   └── events/           # EventNotificationOverlay, PenaltyCounter
    ├── commonTest/kotlin/syncro/ui/
    ├── desktopMain/kotlin/syncro/
    │   ├── Main.kt           # desktop entry point
    │   └── PlatformIOImpl.kt # file I/O for JVM
    └── androidMain/kotlin/syncro/
        ├── MainActivity.kt
        └── PlatformIOImpl.kt # file I/O for Android

gradle/
└── libs.versions.toml        # centralized version catalog

build.gradle.kts              # root build config
settings.gradle.kts           # includes :domain, :app, :composeApp
```

**Structure Decision**: Three-module Compose Multiplatform project. `domain` and `app` are
KMP modules targeting JVM + Android (no Compose dependency); `composeApp` is the full CMP
module. Separate modules enforce the layered dependency rule at Gradle compile time —
`domain` cannot import from `app`, and `app` cannot import from `composeApp`. This is the
only structure that makes Principle I truly non-negotiable without relying on convention.
