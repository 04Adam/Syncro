---
description: "Task list for Syncro core game — minimal skeleton"
---

# Tasks: Core Game — Syncro

**Input**: Design documents from `specs/001-core-game-spec/`
**Prerequisites**: plan.md ✅ spec.md ✅ data-model.md ✅ contracts/ ✅ research.md ✅

**Scope**: This branch delivers a compiling, running skeleton with correct domain types and
a wired-but-empty game loop. No gameplay logic. Future branches handle simulation, rendering,
and all user stories.

## Format: `[ID] [P?] Description — file path`

- **[P]**: Parallelizable — different files, no unmet dependencies within the phase

---

## Phase 1: Setup ✅

**Purpose**: Three-module Gradle project that compiles and resolves dependencies.

- [X] T001 Initialise root Gradle project: settings.gradle.kts and root build.gradle.kts
- [X] T002 [P] Create gradle/libs.versions.toml with all dependency versions
- [X] T003 [P] Configure domain module: build.gradle.kts, KMP targets (jvm + android), src trees
- [X] T004 [P] Configure app module: build.gradle.kts depending on :domain, src trees
- [X] T005 [P] Configure composeApp module: build.gradle.kts with Compose MP plugin, depends on :app, src trees

**Checkpoint**: `./gradlew build` compiles all three modules. ✅

---

## Phase 2: Foundational

**Purpose**: All domain types defined; skeleton game loop wired; desktop window opens.

### Domain types ✅ (T006–T008 touch different packages, fully parallelizable)

- [X] T006 [P] Define city types: NodeId/EdgeId/BuildingId/VehicleId/GreenwayId/EventId, TilePos, TileType, CardinalDir, CellPos, TopologyNode/TopologyEdge/TopologyIntersection/TopologyGraph, City, BuildingType, Building — `domain/city/`
- [X] T007 [P] Define vehicle & traffic types: VehicleState (Parked/Moving/Gridlocked), Vehicle, SignalTier, SignalPhase (greenPaths: Set<EdgeId>), IntersectionAutomation — `domain/vehicle/` and `domain/traffic/`
- [X] T008 [P] Define simulation contract types: DayPhase, GameTime, GameClock, BalanceConfig, SimulationEngine (deltaTicks), PlayerAction, PerformanceSnapshot, TrafficEvent, Greenway/GreenwayImplication, UpgradeInventory, SessionState, GameState — `domain/simulation/` `domain/events/` `domain/metrics/` `domain/persistence/`

### App & UI skeleton (depends on T006–T008)

- [ ] T009 GameViewModel stub: MutableStateFlow<GameState>, dispatch(PlayerAction) channel, coroutineScope on Dispatchers.Default — `app/commonMain/kotlin/syncro/app/game/GameViewModel.kt`
- [ ] T010 [P] SimulationEngineImpl stub: advances GameClock only, returns unchanged SessionState — `app/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt`
- [ ] T011 [P] GameLoop stub: coroutine on Dispatchers.Default calling engine.tick() at ~60 Hz, emitting GameState to StateFlow — `app/commonMain/kotlin/syncro/app/game/GameLoop.kt`
- [ ] T012 [P] GameScreen composable: collects GameState, renders blank Canvas — `composeApp/commonMain/kotlin/syncro/ui/game/GameScreen.kt`
- [ ] T013 [P] Desktop entry point: Main.kt opens window, instantiates GameViewModel; PlatformIO writes to ~/.syncro/ — `composeApp/desktopMain/kotlin/syncro/`
- [ ] T014 [P] Android entry point: MainActivity hosts GameScreen; PlatformIO writes to filesDir — `composeApp/androidMain/kotlin/syncro/`

**Checkpoint**: `./gradlew :composeApp:run` opens a blank window. Game loop ticks, GameState flows to UI. Zero crashes.
