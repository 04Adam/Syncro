---
description: "Task list for Syncro core game — walking skeleton through all six user stories"
---

# Tasks: Core Game — Syncro

**Input**: Design documents from `specs/001-core-game-spec/`
**Prerequisites**: plan.md ✅ spec.md ✅ data-model.md ✅ contracts/ ✅ research.md ✅

**Approach**: Walking skeleton first. Phase 2 produces a compiling, running shell with no
gameplay. Each subsequent phase adds one independently playable increment. Design decisions
not yet specified (city generation algorithm, metric formulas, grade thresholds) are decided
by the developer implementing that task — not pre-specified here.

## Format: `[ID] [P?] [Story?] Description — file path`

- **[P]**: Parallelizable — different files, no unmet dependencies within the phase
- **[US#]**: Maps to user story in spec.md

---

## Phase 1: Setup

**Purpose**: Create the three-module Gradle project that compiles and resolves dependencies.
No game logic yet — just scaffolding.

- [ ] T001 Initialise root Gradle project: settings.gradle.kts (includes :domain :app :composeApp) and root build.gradle.kts in project root
- [ ] T002 [P] Create gradle/libs.versions.toml with all dependency versions (Kotlin 2.3, Compose MP, coroutines, serialization, JUnit 5) in gradle/libs.versions.toml
- [ ] T003 [P] Configure domain module: build.gradle.kts with KMP targets (jvm + android), coroutines and serialization deps, create src/commonMain and src/commonTest directory trees in domain/
- [ ] T004 [P] Configure app module: build.gradle.kts depending on :domain, KMP targets (jvm + android), create src directory trees in app/
- [ ] T005 [P] Configure composeApp module: build.gradle.kts with Compose MP plugin, depends on :app, desktop + android targets, create src directory trees in composeApp/

**Checkpoint**: `./gradlew build` compiles all three modules with zero source files present.

---

## Phase 2: Foundational

**Purpose**: Define all shared types and wire the skeleton game loop. No real simulation logic —
just enough that the desktop window opens, the game loop ticks, and the Canvas renders.
Everything in Phase 3+ builds on top of this without touching these files again.

⚠️ **CRITICAL**: All Phase 3+ user story work is blocked until T009–T011 are complete.
T006–T008 can begin as soon as Phase 1 is merged.

### Domain types — define in parallel (T006–T008 touch different packages)

- [ ] T006 [P] Define city & road types: IntersectionId/RoadSegmentId/BuildingId/VehicleId/GreenwayId/EventId value classes, Vec2, City, RoadSegment, BuildingType, Building, IntersectionType, Intersection skeleton in domain/commonMain/kotlin/syncro/domain/city/
- [ ] T007 [P] Define vehicle & traffic types: VehicleState sealed interface, Vehicle, SignalTier sealed interface, SignalPhase, IntersectionAutomation sealed interface in domain/commonMain/kotlin/syncro/domain/vehicle/ and domain/commonMain/kotlin/syncro/domain/traffic/
- [ ] T008 [P] Define simulation contract types: DayPhase, GameTime, GameClock interface, BalanceConfig with defaults, SimulationEngine interface, PlayerAction sealed interface, PerformanceSnapshot, TrafficEvent sealed interface, Greenway, UpgradeInventory, SessionState, ScoreSummary, Grade, GamePhase, GameState in domain/commonMain/kotlin/syncro/domain/simulation/ domain/events/ domain/metrics/ domain/persistence/

### App & UI skeleton — depends on T006–T008

- [ ] T009 Implement GameViewModel stub: MutableStateFlow<GameState>, dispatch(PlayerAction) channel, coroutineScope on Dispatchers.Default in app/commonMain/kotlin/syncro/app/game/GameViewModel.kt
- [ ] T010 Implement fake SimulationEngineImpl: only advances GameClock, returns unchanged SessionState otherwise; satisfies SimulationEngine interface in app/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt
- [ ] T011 Implement GameLoop: launch coroutine on Dispatchers.Default, call engine.tick() at ~60 Hz, emit GameState snapshot to StateFlow in app/commonMain/kotlin/syncro/app/game/GameLoop.kt

- [ ] T012 [P] Create GameScreen composable: collects GameState via collectAsState(), renders empty Canvas filling the screen in composeApp/commonMain/kotlin/syncro/ui/game/GameScreen.kt
- [ ] T013 [P] Create desktop entry point: Main.kt opens a window and instantiates GameViewModel; PlatformIO actual writes to ~/.syncro/ in composeApp/desktopMain/kotlin/syncro/Main.kt and composeApp/desktopMain/kotlin/syncro/PlatformIOImpl.kt
- [ ] T014 [P] Create Android entry point: MainActivity hosts GameScreen; PlatformIO actual writes to filesDir in composeApp/androidMain/kotlin/syncro/MainActivity.kt and composeApp/androidMain/kotlin/syncro/PlatformIOImpl.kt

**Checkpoint**: `./gradlew :composeApp:run` opens a blank window. Game loop ticks on Default dispatcher, GameState flows to UI. Zero crashes.

---

## Phase 3: User Story 1 — Living City with Traffic Simulation (Priority: P1) 🎯 MVP

**Goal**: A procedurally seeded city displays on screen. Vehicles spawn, move, queue, and the game ends on gridlock.

**Independent Test**: Launch the game without interacting. Vehicles appear at 07:00, travel roads, queue at uncontrolled intersections, and the game-over screen appears when gridlock is reached.

### Domain simulation

- [ ] T015 [P] [US1] Implement CityFactory: generates a small hardcoded seed city (≈ 12 intersections, mix of X and T types, a few diagonal segments, residential + office buildings) in domain/commonMain/kotlin/syncro/domain/city/CityFactory.kt
- [ ] T016 [P] [US1] Implement AStarRouter: weighted directed-graph A* (edge weight = length / speedLimit, heuristic = Euclidean distance) returning List<RoadSegmentId> in domain/commonMain/kotlin/syncro/domain/vehicle/AStarRouter.kt
- [ ] T017 [P] [US1] Implement DestinationSelector: Gaussian spatial weight × building-type weight, normalised; uses BalanceConfig for sigma and type weights in domain/commonMain/kotlin/syncro/domain/vehicle/DestinationSelector.kt
- [ ] T018 [US1] Implement VehicleMovement: advance vehicle along EnRoute segments by speed × delta; transition to Queued when segment capacity reached or intersection blocks passage in domain/commonMain/kotlin/syncro/domain/vehicle/VehicleMovement.kt
- [ ] T019 [US1] Implement BasicIntersectionResolver: right-of-way rule for Uncontrolled intersections (first-come-first-served or yield logic — developer's choice); advances Queued vehicles to EnRoute when clear in domain/commonMain/kotlin/syncro/domain/traffic/IntersectionResolver.kt
- [ ] T020 [US1] Implement VehicleSpawner: at morning (07:00) depart parked vehicles from residential buildings using DestinationSelector; decrement building parkedVehicleCount; enforce building conservation invariant in domain/commonMain/kotlin/syncro/domain/vehicle/VehicleSpawner.kt
- [ ] T021 [US1] Implement GridlockDetector: check BalanceConfig thresholds (% stationary vehicles × duration); return true when gridlock condition met in domain/commonMain/kotlin/syncro/domain/simulation/GridlockDetector.kt

### App wiring

- [ ] T022 [US1] Expand SimulationEngineImpl.tick(): wire VehicleMovement + BasicIntersectionResolver + GridlockDetector; on gridlock emit GamePhase.GameOver in app/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt
- [ ] T023 [US1] Wire VehicleSpawner into GameLoop nightly/morning transitions; wire CityFactory initial seed into GameViewModel constructor in app/commonMain/kotlin/syncro/app/game/GameLoop.kt

### UI rendering

- [ ] T024 [P] [US1] Implement CityRenderer: DrawScope extension functions for road segments (lines, diagonal support), intersections (circles/squares), buildings (rectangles with type colour) in composeApp/commonMain/kotlin/syncro/ui/game/CityRenderer.kt
- [ ] T025 [P] [US1] Implement VehicleRenderer: DrawScope extension function drawing vehicles as small circles moving along roads, coloured by VehicleState in composeApp/commonMain/kotlin/syncro/ui/game/VehicleRenderer.kt
- [ ] T026 [US1] Wire CityRenderer + VehicleRenderer into GameScreen Canvas; add minimal game-over overlay when GamePhase is GameOver in composeApp/commonMain/kotlin/syncro/ui/game/GameScreen.kt

**Checkpoint**: See vehicles spawn, move, queue, and gridlock triggers game-over. US1 fully playable.

---

## Phase 4: User Story 2 — Traffic Light Management (Priority: P2)

**Goal**: Player taps an intersection, sees its signal tier, upgrades it, and watches phase cycling begin.

**Independent Test**: Tap a congested intersection → upgrade to FixedTime → configure phase durations → observe queue shrink compared to uncontrolled intersection nearby.

- [ ] T027 [P] [US2] Implement SignalPhaseManager: advance currentPhaseIndex by phaseElapsedSeconds; apply FixedTime (fixed duration), InductiveLoop (skip empty phases), TrafficCamera (extend green proportional to queue length) logic in domain/commonMain/kotlin/syncro/domain/traffic/SignalPhaseManager.kt
- [ ] T028 [P] [US2] Implement UpgradeService: validate currency balance, apply SensorTierUpgrade/PhaseSkipAutomation/PriorityModeAutomation to Intersection, deduct cost in app/commonMain/kotlin/syncro/app/upgrades/UpgradeService.kt
- [ ] T029 [P] [US2] Implement IntersectionPanel composable: shows current SignalTier, phase list with durations, upgrade buttons with costs in composeApp/commonMain/kotlin/syncro/ui/panels/IntersectionPanel.kt
- [ ] T030 [US2] Implement tap-to-select in InputHandler: map canvas tap coordinates to nearest IntersectionId; emit SelectIntersection action; show/hide IntersectionPanel in composeApp/commonMain/kotlin/syncro/ui/game/InputHandler.kt
- [ ] T031 [US2] Wire SignalPhaseManager into SimulationEngineImpl.tick() for all signalised intersections in app/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt
- [ ] T032 [US2] Wire UpgradeSignalTier + AddAutomation + SetPhaseDuration PlayerActions through UpgradeService in GameViewModel in app/commonMain/kotlin/syncro/app/game/GameViewModel.kt

**Checkpoint**: Upgrade an intersection, watch it cycle phases, observe queue reduction. US2 fully playable.

---

## Phase 5: User Story 3 — Real-Time Performance Metrics HUD (Priority: P3)

**Goal**: Four metrics graph in corner updates live; improves visibly after a good upgrade.

**Independent Test**: Apply a signal upgrade; one or more metric lines on the graph trend in the correct direction within 60 in-game seconds.

- [ ] T033 [P] [US3] Implement MetricCalculator: compute controlDelaySeconds, avgQueueLength, throughputPerHour, avgVolumeCapacityRatio from SessionState; formulas chosen by implementer, documented in code in domain/commonMain/kotlin/syncro/domain/metrics/MetricCalculator.kt
- [ ] T034 [P] [US3] Implement MetricsGraph composable: 4-line rolling chart over metricsHistory, labelled axes, minimisable in composeApp/commonMain/kotlin/syncro/ui/hud/MetricsGraph.kt
- [ ] T035 [US3] Wire MetricCalculator into SimulationEngineImpl.tick(), append snapshot to performanceHistory (cap at 300 entries) in app/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt
- [ ] T036 [US3] Add MetricsGraph + currency BalanceHUD to GameScreen HUD layer in composeApp/commonMain/kotlin/syncro/ui/game/GameScreen.kt

**Checkpoint**: Four metrics visible and live. US3 fully playable.

---

## Phase 6: User Story 4 — Day/Night Cycle and City Growth (Priority: P4)

**Goal**: Day/night rhythm is felt; night is calm; city grows each morning; Skip to Morning works.

**Independent Test**: Survive two days: rush hours feel busier; night phase is calm; city map is visibly larger on day 2; Skip to Morning advances time at 4×.

- [ ] T037 [P] [US4] Implement rush-hour spawn multiplier and night quiet period in SimulationEngineImpl: apply BalanceConfig.rushHourSpawnMultiplier during rush DayPhase windows, suppress spawns during Night in app/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt
- [ ] T038 [P] [US4] Implement CityGrowthService stub: each night, attach 1–3 new road segments + intersections + buildings to the existing city boundary (simple random growth; algorithm intentionally left to implementer) in app/commonMain/kotlin/syncro/app/growth/CityGrowthService.kt
- [ ] T039 [P] [US4] Implement DayClockDisplay composable: shows in-game time, day number, DayPhase label, and Skip to Morning button (visible only during Night) in composeApp/commonMain/kotlin/syncro/ui/hud/DayClockDisplay.kt
- [ ] T040 [US4] Wire CityGrowthService + nightly new-vehicle addition into GameLoop day-transition in app/commonMain/kotlin/syncro/app/game/GameLoop.kt
- [ ] T041 [US4] Wire SkipToMorning PlayerAction: set GameClock speed to 4×, auto-resume normal speed at 07:00, play transition in app/commonMain/kotlin/syncro/app/game/GameViewModel.kt
- [ ] T042 [US4] Add DayClockDisplay to GameScreen HUD; add Pause/Resume button in composeApp/commonMain/kotlin/syncro/ui/game/GameScreen.kt

**Checkpoint**: Rush hours produce visibly denser traffic; night is calm; city grows; Skip to Morning works. US4 fully playable.

---

## Phase 7: User Story 5 — Greenways (Priority: P5)

**Goal**: Player draws a path across intersections; signals synchronize; vehicles travel the corridor without stopping.

**Independent Test**: Draw a greenway over 3 connected intersections; vehicles entering the corridor on green pass all three without stopping; throughput metric improves.

- [ ] T043 [P] [US5] Implement GreenwayOffsetCalculator: green-wave offset algorithm from research.md (normalise cycle length, compute travel-time offsets, return Map<IntersectionId, Int>) in domain/commonMain/kotlin/syncro/domain/greenway/GreenwayOffsetCalculator.kt
- [ ] T044 [P] [US5] Implement GreenwaySolver: validate path (all intersections signalised, connected), detect greenway conflicts, return Greenway or ValidationError in domain/commonMain/kotlin/syncro/domain/greenway/GreenwaySolver.kt
- [ ] T045 [P] [US5] Implement greenway drag gesture in InputHandler: track pointer drag, snap to nearest IntersectionId per segment, emit DrawGreenway action on release in composeApp/commonMain/kotlin/syncro/ui/game/InputHandler.kt
- [ ] T046 [US5] Implement greenway road overlay rendering (coloured stripe along corridor segments) in composeApp/commonMain/kotlin/syncro/ui/game/CityRenderer.kt
- [ ] T047 [US5] Wire DrawGreenway/DeleteGreenway/ResolvePriorityConflict PlayerActions through GreenwaySolver + GreenwayOffsetCalculator; apply phase offsets to affected Intersections in app/commonMain/kotlin/syncro/app/game/GameViewModel.kt

**Checkpoint**: Greenway drawn, phases synchronise, vehicles flow without stopping. US5 fully playable.

---

## Phase 8: User Story 6 — Events System (Priority: P6)

**Goal**: Random events interrupt gameplay; correct upgrades neutralise them; wrong ones cost score.

**Independent Test**: Emergency vehicle appears; without Priority Mode, penalty counter increments; with Priority Mode, penalty stays zero.

- [ ] T048 [P] [US6] Implement EventService: randomly schedule EmergencyVehicle and Accident events (scheduling rate in BalanceConfig); accumulate penalty per queued second for emergency vehicles in app/commonMain/kotlin/syncro/app/events/EventService.kt
- [ ] T049 [P] [US6] Implement EventNotificationOverlay composable: shows active events (event type, penalty ticker for emergency vehicles, remaining duration for accidents) in composeApp/commonMain/kotlin/syncro/ui/events/EventNotificationOverlay.kt
- [ ] T050 [US6] Wire Accident events to segment blocking + reroute trigger in SimulationEngineImpl in app/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt
- [ ] T051 [US6] Wire Priority Mode interrupt into SignalPhaseManager: emergency vehicle approaching → halt conflicting phases → grant green in domain/commonMain/kotlin/syncro/domain/traffic/SignalPhaseManager.kt
- [ ] T052 [US6] Wire EventService into GameLoop; wire ActivateAccidentCleaning action through UpgradeService; add EventNotificationOverlay to GameScreen in app/commonMain/kotlin/syncro/app/game/ and composeApp/commonMain/kotlin/syncro/ui/game/GameScreen.kt

**Checkpoint**: Events spawn, penalties accumulate, Priority Mode works, accident cleaning resolves faster. US6 fully playable.

---

## Phase 9: Polish & Cross-Cutting Concerns

**Purpose**: Session persistence, final game-over screen, Detekt lint.

- [ ] T053 [P] Implement SessionRepository: save(SessionState) with atomic write, load(): SessionState? from JSON in app/commonMain/kotlin/syncro/app/persistence/SessionRepository.kt
- [ ] T054 [P] Implement game-over screen composable: shows survived time, per-metric Grade display, new-game button in composeApp/commonMain/kotlin/syncro/ui/game/GameOverScreen.kt
- [ ] T055 [P] Add Detekt configuration: detekt.yml at root, wire to ./gradlew detekt in root build.gradle.kts
- [ ] T056 Wire auto-save to GameViewModel lifecycle: save on dispatch(Pause) and on coroutineScope cancellation in app/commonMain/kotlin/syncro/app/game/GameViewModel.kt
- [ ] T057 Wire resume-session prompt on app launch: if SessionRepository.load() != null offer Resume / New Game in composeApp/commonMain/kotlin/syncro/ui/game/GameScreen.kt

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 (Setup)**: No dependencies — start immediately
- **Phase 2 (Foundational)**: Depends on Phase 1. T006/T007/T008 in parallel; T009–T011 after all three; T012–T014 after T009
- **Phase 3+ (User Stories)**: ALL depend on Phase 2 completion. Stories can then run in priority order or in parallel if staffed
- **Phase 9 (Polish)**: T053–T055 can start after Phase 3; T056/T057 need T053

### User Story Dependencies

- **US1 (P1)**: Requires Phase 2 only — no other story dependency
- **US2 (P2)**: Requires Phase 2 + US1 checkpoint (needs VehicleMovement and intersection queues to test signal effect)
- **US3 (P3)**: Requires US1 (needs vehicles to produce metric data)
- **US4 (P4)**: Requires US1 (needs simulation running to observe day rhythm)
- **US5 (P5)**: Requires US2 (greenways require signalised intersections)
- **US6 (P6)**: Requires US2 (Priority Mode requires SignalPhaseManager)

### Parallel Opportunities

Phase 2 maximum parallelism (3 developers at once):
```
Dev A: T006 city & road types
Dev B: T007 vehicle & traffic types
Dev C: T008 simulation contract types
→ merge all three, then:
Dev A: T009 GameViewModel
Dev B: T010 SimulationEngineImpl stub
Dev C: T011 GameLoop
→ merge, then T012/T013/T014 in parallel again
```

US1 internal parallelism (after domain types merged):
```
Dev A: T015 CityFactory + T018 VehicleMovement
Dev B: T016 AStarRouter + T019 BasicIntersectionResolver
Dev C: T017 DestinationSelector + T020 VehicleSpawner
→ merge domain, then T021 GridlockDetector
→ T022/T023 app wiring (sequential, shared file)
→ T024/T025 UI renderers in parallel
→ T026 wire into GameScreen
```

---

## Implementation Strategy

### MVP (US1 only — end of Phase 3)

1. Complete Phases 1–2
2. Complete Phase 3 (US1)
3. **Stop and validate**: desktop window shows a city, vehicles move, game-over triggers
4. Demo-ready after Phase 3

### Incremental Delivery

| After Phase | What's Playable |
|-------------|----------------|
| 3 | City renders, vehicles move, gridlock ends game |
| 4 | Traffic lights work, player has agency |
| 5 | Metrics graph shows impact of decisions |
| 6 | Full day/night rhythm, city grows |
| 7 | Greenways unlock corridor optimisation |
| 8 | Random events add unpredictability |
| 9 | Session persists; full polish |

### Parallel Team Strategy (3 developers, Phases 3–6)

Once Phase 2 is merged, assign by layer ownership per sprint:

| Developer | Primary layer | Suggested sprint focus |
|-----------|--------------|----------------------|
| A | `domain` | US1 simulation logic (T015–T021) |
| B | `app` | US1 wiring + GameLoop (T022–T023) |
| C | `composeApp` | US1 rendering (T024–T026) |

After US1 merged, rotate or continue by layer into US2.

---

## Notes

- `[P]` = different files, no unresolved dependencies — safe to run concurrently
- Design decisions not pre-specified (metric formulas, city generation algorithm, roundabout gap rule) are the implementer's call; document your decision in a brief code comment
- Each phase ends at a named Checkpoint — validate the checkpoint before starting the next phase
- Commit after each task or logical group; PR per task is ideal for the 3–4 h rule
