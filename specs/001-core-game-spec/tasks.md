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

## Phase 2: Domain Types ✅

**Purpose**: All core domain sealed classes, data classes, and interfaces defined and compiling.

### City, topology, vehicles, traffic (T006–T008 touch different packages — parallelizable)

- [X] T006 [P] Define city types: NodeId/EdgeId/BuildingId/VehicleId/GreenwayId/EventId, TilePos, TileType, CardinalDir, CellPos, TopologyNode/TopologyEdge/TopologyIntersection/TopologyGraph, City, BuildingType, Building — `domain/src/commonMain/kotlin/syncro/domain/city/`
- [X] T007 [P] Define vehicle & traffic types: VehicleState (Parked/Moving/Gridlocked), Vehicle, SignalTier, SignalPhase (greenPaths: Set<EdgeId>), IntersectionAutomation — `domain/src/commonMain/kotlin/syncro/domain/vehicle/` and `domain/src/commonMain/kotlin/syncro/domain/traffic/`
- [X] T008 [P] Define simulation contract types: DayPhase, GameTime, GameClock interface, BalanceConfig, SimulationEngine interface, PlayerAction, PerformanceSnapshot, TrafficEvent, Greenway/GreenwayImplication, UpgradeInventory, SessionState, GameState — `domain/src/commonMain/kotlin/syncro/domain/simulation/`, `domain/events/`, `domain/metrics/`, `domain/persistence/`

**Checkpoint**: `./gradlew :domain:check` compiles with zero errors. ✅

---

## Phase 3: Post-Clarification Domain Fixes

**Purpose**: Apply architectural decisions from clarification sessions 2026-05-23 to the
types defined in Phase 2. T009–T011 touch different files — fully parallelizable.
T012 adds `MIDDAY_RUSH` from the second clarification session (2026-05-23).

- [X] T009 [P] Fix SignalTier — rename `Uncontrolled` → `ManualControl` (data object, no fields); change `FixedTime`/`InductiveLoop`/`TrafficCamera` to hold `phaseDurationOverrides: Map<String, Int> = emptyMap()` instead of `phases: List<SignalPhase>` (phases are now hard-coded per tile type in `TopologyIntersection`) — `domain/src/commonMain/kotlin/syncro/domain/traffic/SignalTier.kt`
- [X] T010 [P] Add `phases: List<SignalPhase>` and `conflicts: Set<Pair<EdgeId, EdgeId>>` to `TopologyIntersection` (phases hard-coded by tile type at graph derivation time; roundabouts have exactly one phase with all `internalPaths` in `greenPaths` and an empty conflict set) — `domain/src/commonMain/kotlin/syncro/domain/city/Topology.kt`
- [X] T011 [P] Update `BalanceConfig`: (a) add `vMax: Float = 5f` and `dawdlingProbability: Float = 0.1f` (NS physics globals); (b) add `newTilesPerNight: Int = 2`; (c) replace `newVehiclesPerNight: Int` with the three polynomial growth fields `vehicleCountBase: Float = 20f`, `vehicleCountGrowthPerDay: Float = 5f`, `vehicleCountRngVariance: Float = 0.15f`; (d) replace `ticksPerInGameSecond` with `ticksPerInGameDay: Int = 1260` — `domain/src/commonMain/kotlin/syncro/domain/simulation/BalanceConfig.kt`
- [X] T012 [P] Add `MIDDAY_RUSH` to the `DayPhase` enum between `MIDDAY` and `EVENING_RUSH`, updating the time-range comments: `MORNING_RUSH` (07:00–09:00), `MIDDAY` (09:00–14:00 and 16:00–17:00), `MIDDAY_RUSH` (14:00–16:00), `EVENING_RUSH` (17:00–20:00), `NIGHT` (20:00–07:00); update the `DayPhase.of(hourOfDay)` derivation logic accordingly — `domain/src/commonMain/kotlin/syncro/domain/simulation/GameTime.kt`

**Checkpoint**: `./gradlew :domain:check` compiles with zero errors after all four fixes.

---

## Phase 4: App & UI Skeleton

**Purpose**: Minimal wired app layer and blank desktop window proving the full stack compiles
and the game loop ticks. Stubs only — no game logic.

- [X] T013 GameViewModel stub: `MutableStateFlow<GameState>`, `dispatch(PlayerAction)` channel consuming on `Dispatchers.Default`, `CoroutineScope` tied to lifecycle — `app/src/commonMain/kotlin/syncro/app/game/GameViewModel.kt`
- [X] T014 [P] SimulationEngineImpl stub: implements `SimulationEngine`; `tick()` returns its input `SessionState` unchanged (only advances `GameClock` by one tick via `clock.tick()`); `computeMetrics()` returns a zeroed `PerformanceSnapshot`; `isGridlocked()` returns `false` — `app/src/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt`
- [X] T015 [P] GameLoop stub: coroutine on `Dispatchers.Default` that calls `engine.tick()` at a configurable tick rate (default 7 ticks/sec at normal speed; 4× for SkipToMorning) and emits each new `GameState` snapshot to `GameViewModel`'s `MutableStateFlow`; `speedMultiplier` lives here, NOT in domain — `app/src/commonMain/kotlin/syncro/app/game/GameLoop.kt`
- [X] T016 [P] GameScreen composable: collects `GameState` from `GameViewModel.gameState` via `collectAsState()`; renders a blank `Canvas` with `DrawScope` (black background, no vehicles or city yet) — `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`
- [X] T017 [P] Desktop entry point: `Main.kt` creates window, instantiates `GameViewModel`, passes it to `GameScreen`; `PlatformIOImpl` resolves save path to `~/.syncro/session.json` — `composeApp/src/desktopMain/kotlin/syncro/Main.kt` and `composeApp/src/desktopMain/kotlin/syncro/PlatformIOImpl.kt`
- [X] T018 [P] Android entry point: `MainActivity` hosts `GameScreen` via `setContent`; `PlatformIOImpl` resolves save path to `context.filesDir/session.json`; `PlatformIO.init(context)` called from `onCreate` — `composeApp/src/androidMain/kotlin/syncro/MainActivity.kt` and `composeApp/src/androidMain/kotlin/syncro/PlatformIOImpl.kt`

**Checkpoint**: `./gradlew :composeApp:run` opens a blank window; game loop ticks; `GameState` flows to UI with zero crashes. `./gradlew :composeApp:assembleDebug` produces a valid APK.

---

## Phase 5: Post-Clarification Domain Fix (2026-05-24)

**Purpose**: Apply the Building entrance type change decided in the 2026-05-24 clarification
session. `Building.entrances` must be `List<TilePos>` (not `List<CellPos>`) so that
`CityGenerator` can produce it before the `TopologyGraph` exists. T019 and T020 touch
different files — fully parallelizable.

- [ ] T019 [P] Change `Building.entrances` from `List<CellPos>` to `List<TilePos>`; replace the comment to read: "neighbouring road tiles where vehicles enter or exit this building; stored as TilePos so CityGenerator can produce them before the topology graph exists. The corresponding CellPos values are derived from these TilePos values after TopologyGraph construction and used by the simulation layer." — `domain/src/commonMain/kotlin/syncro/domain/city/Building.kt`
- [ ] T020 [P] Update the `currentDestination` comment to read: "entrance cell (CellPos derived from destination building's entrance TilePos via TopologyGraph); vehicle disappears on arrival" — `domain/src/commonMain/kotlin/syncro/domain/vehicle/Vehicle.kt`

**Checkpoint**: `./gradlew :domain:check` compiles with zero errors; `Building.entrances` is
`List<TilePos>` and `Vehicle.currentDestination` comment references TilePos derivation.

---

## Dependencies & Execution Order

### Phase Dependencies

```
Phase 1: Setup                 — already complete ✅
    ↓
Phase 2: Domain Types          — already complete ✅
    ↓
Phase 3: Domain Fixes (T009–T012, all [P])   — already complete ✅
    ↓
Phase 4: App & UI Skeleton     — already complete ✅
    ↓
Phase 5: Entrance Type Fix (T019–T020, both [P])  — start immediately, 2 parallel tasks
```

### Team Assignment (3 developers)

| Dev | Phase 3 tasks | Phase 4 tasks | Phase 5 tasks |
|-----|-------------|---------------|---------------|
| A | T009 SignalTier, T012 DayPhase | T013 → T014 SimulationEngineImpl, T015 GameLoop | T019 Building.kt |
| B | T010 Topology fix | T016 GameScreen composable | T020 Vehicle.kt |
| C | T011 BalanceConfig fix | T017 Desktop entry, T018 Android entry | — |

Phase 5 is a small two-task fix; can be completed in one short session, ideally as a single `[domain]` PR.

### Constitution IV compliance

Each PR must touch ≤ 2 modules:
- Phase 3 tasks (T009–T012): `[domain]` only — one module each, can merge independently
- Phase 4 (T013–T015): `[app]` only
- Phase 4 (T016–T018): `[ui]` only — or combine T017+T018 as a single `[ui]` PR

---

## Parallel Execution Examples

```bash
# Phase 3 — all four in parallel (different files, no deps):
Task: T009 — domain/traffic/SignalTier.kt
Task: T010 — domain/city/Topology.kt
Task: T011 — domain/simulation/BalanceConfig.kt
Task: T012 — domain/simulation/GameTime.kt

# Phase 4 — T013 first, then T014–T018 in parallel:
# (T014–T018 can overlap once T013's GameViewModel type is available)
Task: T014 — app/game/SimulationEngineImpl.kt
Task: T015 — app/game/GameLoop.kt
Task: T016 — composeApp/ui/game/GameScreen.kt
Task: T017 — composeApp/desktopMain/
Task: T018 — composeApp/androidMain/

# Phase 5 — both in parallel (different files, no deps):
Task: T019 — domain/city/Building.kt
Task: T020 — domain/vehicle/Vehicle.kt
```

---

## Implementation Strategy

### This Branch: Skeleton Only

1. ✅ Phase 1 complete — Gradle project compiles
2. ✅ Phase 2 complete — All domain types defined
3. ✅ Phase 3 complete — Four targeted domain fixes
4. ✅ Phase 4 complete — App + UI stub wiring; blank window runs
5. Phase 5 — Two targeted domain fixes for Building entrance type change (~15 min, parallelizable)
6. **Done**: `./gradlew :domain:check` passes → skeleton branch complete

All game mechanics (User Stories 1–6 from spec.md) are implemented in subsequent branches.

---

## Notes

- No `[US]` labels — this skeleton branch does not implement any user story
- No test tasks — skeleton correctness verified by compile checkpoints and blank-window run
- Commit after each phase checkpoint; keep Phase 3 and Phase 4 as separate PR(s)
- `[P]` = different files, no intra-phase dependencies — safe to assign to different devs
- After this branch merges, the next branch should target User Story 1 (Living City simulation)

### Phase 3 change summary (vs original tasks.md)

- **T011** scope expanded: adds `vehicleCountBase`/`vehicleCountGrowthPerDay`/`vehicleCountRngVariance`
  (polynomial growth model replacing `newVehiclesPerNight`); replaces `ticksPerInGameSecond`
  with `ticksPerInGameDay = 1260`
- **T012** added: new task for `MIDDAY_RUSH` DayPhase value from 2026-05-23 clarification
- **Phase 4 renumbered**: T012→T013 through T017→T018 due to T012 insertion
- **T015** clarified: `GameLoop` owns `speedMultiplier` and tick-rate control; domain remains speed-agnostic

### Phase 5 change summary (2026-05-24 clarification)

- **T019** added: `Building.entrances` type changed from `List<CellPos>` to `List<TilePos>`
  to break the circular dependency between `CityGenerator` and `TopologyGraph`
- **T020** added: `Vehicle.currentDestination` comment updated to formally distinguish the
  "entrance tile" (TilePos, CityGenerator domain) from the "entrance cell" (CellPos, simulation domain)
