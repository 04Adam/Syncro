# Tasks: City Rendering and Initial State

**Branch**: `002-city-rendering-state`  
**Input**: Design documents from `specs/002-city-rendering-state/`  
**Spec**: `spec.md` | **Plan**: `plan.md` | **Data model**: `data-model.md`

## Format: `[ID] [P?] [Story] Description`

- **[P]**: Can run in parallel (different files, no incomplete dependencies)
- **[Story]**: Which user story this task belongs to (`[US1]`, `[US2]`, `[US3]`)
- File paths are absolute from repo root

---

## Phase 1: Setup

**Purpose**: Confirm baseline is green before any changes land.

- [X] T001 Verify `./gradlew check` passes clean on branch `002-city-rendering-state`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Domain-level changes that unblock all three user stories. Both tasks are independent — run in parallel.

**⚠️ CRITICAL**: No user story work can begin until this phase is complete.

- [X] T002 [P] Add `val occupiedTiles: Set<TilePos>` parameter and `require(occupiedTiles.isNotEmpty())` init guard to `Building` in `domain/src/commonMain/kotlin/syncro/domain/city/Building.kt`
- [X] T003 [P] Create `CityGenerator` interface (`fun generate(): City`) in `domain/src/commonMain/kotlin/syncro/domain/city/CityGenerator.kt`

**Checkpoint**: Foundation complete — all three user story tracks can start.

---

## Phase 3: User Story 1 — City Appears at Game Start (Priority: P1) 🎯 MVP

**Goal**: A hard-coded city with roads, intersections, and buildings appears on screen within 1 second of cold launch, styled in pastel tones with rounded shapes and coherent building regions.

**Independent Test**: `./gradlew :composeApp:run` — a city grid with roads, turns, intersections, and coloured building clusters is visible on the canvas within 1 second. Black screen = fail; any legible city = pass.

### Implementation

- [X] T005 [US1] Implement `HardCodedCityGenerator : CityGenerator` producing ≥ 200 road tiles, ≥ 50 building tiles across ≥ 5 buildings, ≥ 20 intersections (all `IntersectionT` arm variants present), and all `TileType` non-`Empty` variants at least once, with all `Building.occupiedTiles` populated — in `domain/src/commonMain/kotlin/syncro/domain/city/HardCodedCityGenerator.kt`
- [X] T006 [US1] Write `HardCodedCityGeneratorTest`: assert tile-count minimums, all `TileType` non-`Empty` variants present, all four `CardinalDir` arm variants for `IntersectionT`, topology BFS connectivity from an arbitrary road tile, and every `Building.occupiedTiles` non-empty — in `domain/src/commonTest/kotlin/syncro/domain/city/HardCodedCityGeneratorTest.kt`
- [X] T007 [P] [US1] Create `CityPalette` object with all nine `Color` constants from FR-026 in `composeApp/src/commonMain/kotlin/syncro/ui/game/CityPalette.kt`
- [X] T008 [P] [US1] Create `GameLogger` singleton (`object GameLogger { var output: (String, String) -> Unit; fun log(tag, msg) }`) in `app/src/commonMain/kotlin/syncro/app/util/GameLogger.kt`
- [X] T009 [P] [US1] Update `initialSessionState()` in `app/src/commonMain/kotlin/syncro/app/game/GameViewModel.kt` to accept a `CityGenerator` parameter and call `generator.generate()` instead of constructing an empty `City`; also accept `CityGenerator` in `GameViewModel` constructor
- [X] T010 [US1] Implement `CityRenderer` DrawScope extensions for all tile types: `drawStraightH`, `drawStraightV`, `drawTurnNE/NW/SE/SW` (arc path, no diagonal band), `drawIntersectionX`, `drawIntersectionT(missingArm)` (all four arms), `drawRoundabout` (X-shape + circular island), `drawBuilding(rect, type)` (rounded rect fill by `BuildingType` + diagonal drop shadow), `drawTile` dispatch function, and `TILE_SIZE_DP = 64f` constant — in `composeApp/src/commonMain/kotlin/syncro/ui/game/CityRenderer.kt`
- [X] T011 [US1] Create `ViewportTransform(offsetX, offsetY, scale)` data class with initial-value factory `ViewportTransform.fitCity(cityTileBounds, viewportSize)` that sets scale to fit the full city with a small margin and centres the city bounding box — in `composeApp/src/commonMain/kotlin/syncro/ui/game/ViewportTransform.kt`
- [X] T012 [US1] Update `composeApp/src/desktopMain/kotlin/syncro/Main.kt` to instantiate `HardCodedCityGenerator`, pass it to `initialSessionState()` and `GameViewModel`, and initialise `GameLogger.output = { tag, msg -> System.err.println("[$tag] $msg") }`
- [X] T013 [P] [US1] Update `composeApp/src/androidMain/kotlin/syncro/MainActivity.kt` with the same `HardCodedCityGenerator` and `GameLogger` wiring as T012
- [X] T014 [US1] Rewrite `GameScreen` to: fill background with `CityPalette.Background`, compute `ViewportTransform.fitCity()` with `remember(city, canvasSize)`, apply the transform via `withTransform { translate; scale }`, iterate `city.tiles` calling `CityRenderer.drawTile()`, and iterate pre-computed building bounding rects calling `CityRenderer.drawBuilding()` — in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`

**Checkpoint**: City visible on launch — User Story 1 independently testable.

---

## Phase 3.1: Post-Rebase Domain Fix — Building Entrances (2026-05-24)

**Purpose**: Apply the entrance requirement introduced by rebasing `001-core-game-spec` onto this
branch. `Building.entrances` is now `List<TilePos>` (changed from `List<CellPos>` upstream);
`HardCodedCityGenerator` must populate 1–2 road-adjacent entrance tiles per building.
T030 and T031 touch different files — fully parallelizable.

- [X] T030 [P] [US1] In `HardCodedCityGenerator`, replace `entrances = emptyList()` with 1–2 `TilePos` values for each building, where each value is a road tile that directly neighbours the building footprint (verified by checking that the tile at that position is a road type, not `BuildingPart` or `Empty`) — in `domain/src/commonMain/kotlin/syncro/domain/city/HardCodedCityGenerator.kt`
- [X] T031 [P] [US1] Add entrance assertions to `HardCodedCityGeneratorTest`: for every building in the generated city, assert `entrances.size in 1..2` and that every `TilePos` in `entrances` is present in `city.tiles` as a road tile (any non-`Empty`, non-`BuildingPart` tile type) adjacent to the building footprint — in `domain/src/commonTest/kotlin/syncro/domain/city/HardCodedCityGeneratorTest.kt`

**Checkpoint**: `./gradlew :domain:check` passes; every building in the hard-coded city has 1–2 populated entrance tiles.

---

## Phase 4: User Story 2 — Pan and Zoom Exploration (Priority: P2)

**Goal**: The player can drag to pan and pinch/scroll to zoom; the map responds immediately; zoom and pan are clamped so the city never disappears off-screen.

**Independent Test**: Launch app → drag the city map in all directions → map follows the drag. Scroll the mouse wheel → city zooms centred on pointer. Drag past the city edge → city stays partially visible. Zoom past limits → zoom clamps.

### Implementation

- [X] T015 [US2] Add `clamp(viewportSize, cityTileBounds)` method to `ViewportTransform` enforcing: `scale` ∈ `[minScale, maxScale]` (FR-023), pan overlap ≥ 10 % of city bounds in both axes (FR-024) — in `composeApp/src/commonMain/kotlin/syncro/ui/game/ViewportTransform.kt`
- [X] T016 [US2] Add pan + pinch gesture handling to `GameScreen` via `Modifier.pointerInput(Unit) { detectTransformGestures { centroid, pan, zoom, _ -> ... } }` updating a `mutableStateOf(ViewportTransform)` with clamping — in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`
- [X] T017 [US2] Add desktop scroll-wheel zoom to `GameScreen` via `Modifier.onPointerEvent(PointerEventType.Scroll)` zooming centred on the current pointer position with clamping — in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`
- [X] T018 [US2] Wire the mutable `ViewportTransform` state into the canvas `withTransform` block so pan/zoom changes immediately repaint the city tiles — in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`

**Checkpoint**: Pan and zoom fully functional — User Story 2 independently testable on top of US1.

---

## Phase 5: User Story 3 — Smooth Rendering Loop (Priority: P3)

**Goal**: The canvas is driven by `withFrameNanos` at the display's native refresh rate (≥ 60 FPS); the view-model exposes the two most recent simulation snapshots and the dynamically measured tick interval; an interpolation factor α is computed and logged each frame, ready for future vehicle interpolation.

**Independent Test**: Run app → observe stderr for `[Render]` lines at ≥ 60 lines/sec. Inspect `GameViewModel.renderFrame` in debugger — `prevSnapshot` ≠ `nextSnapshot` after first tick; `lastTickNs` advances with each tick; `tickIntervalNs` reflects the actual measured interval between ticks (not a constant).

### Implementation

- [X] T019 [US3] Create `RenderFrame(prevSnapshot: SessionState, nextSnapshot: SessionState, lastTickNs: Long, tickIntervalNs: Long)` data class; add a KDoc comment that `tickIntervalNs` is the wall-clock duration between consecutive ticks measured by `GameLoop` as `currentTickNs − prevTickNs`, never a constant — in `app/src/commonMain/kotlin/syncro/app/game/RenderFrame.kt`
- [X] T020 [US3] Add `val renderFrame: StateFlow<RenderFrame>` to `GameViewModel`: initialise with both snapshots = `initialSession`, `lastTickNs = 0L`, and `tickIntervalNs = 1L` (pre-first-tick sentinel to avoid division by zero); update `_renderFrame` inside the modified `onTick(session: SessionState, tickNs: Long, tickIntervalNs: Long)` using the passed `tickIntervalNs` directly — in `app/src/commonMain/kotlin/syncro/app/game/GameViewModel.kt`
- [X] T021 [US3] Modify `GameLoop.start()` to: (1) capture `prevTickNs` via `TimeSource.Monotonic` when `start()` is called; (2) after each `engine.tick()`, capture `currentTickNs`; (3) compute `tickIntervalNs = currentTickNs - prevTickNs`; (4) update `prevTickNs = currentTickNs`; (5) call `viewModel.onTick(newSession, currentTickNs, tickIntervalNs)` — no fixed-rate constant is used for `tickIntervalNs` — in `app/src/commonMain/kotlin/syncro/app/game/GameLoop.kt`
- [X] T022 [US3] Write `RenderFrameTest`: verify `renderFrame` emits an updated value after `onTick()`, that `prevSnapshot` equals the previous `nextSnapshot`, that `lastTickNs` reflects the passed timestamp, that `tickIntervalNs` equals the `tickIntervalNs` argument passed to `onTick()` (confirming it is stored dynamically, not recomputed from a constant), and that a computed α = `clamp((frameNs − lastTickNs) / tickIntervalNs.toDouble(), 0.0, 1.0)` stays in `[0.0, 1.0]` for boundary inputs — in `app/src/commonTest/kotlin/syncro/app/game/RenderFrameTest.kt`
- [X] T023 [US3] Upgrade `GameScreen` to replace `collectAsState`-driven recomposition with a `LaunchedEffect(Unit) { while(true) { withFrameNanos { frameNs = it } } }` loop updating `mutableLongStateOf`; read `viewModel.renderFrame.collectAsState()` for snapshot data — in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`
- [X] T024 [US3] Add α computation (`clamp((frameNs - lastTickNs).toDouble() / renderFrame.tickIntervalNs.toDouble(), 0.0, 1.0)`) to each frame using the dynamically measured `tickIntervalNs` from the current `RenderFrame`; thread α through all `CityRenderer.draw*` call signatures as a reserved argument (FR-008, FR-009) — in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`
- [X] T025 [US3] Emit one `GameLogger.log("Render", ...)` entry per simulation tick (not per frame), reporting the FPS measured over that tick's interpolation window: count frames rendered since the last `RenderFrame` update, compute `fps = frameCount / tickIntervalNs * 1e9`, and log when `renderFrame` changes — in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`
- [X] T026 [US3] Pre-compute building bounding rects as `val buildingRects = remember(city) { city.buildings.values.associate { b -> b.id to b.occupiedTiles.boundingRect() } }` outside the draw loop and use these pre-computed `Rect`s in draw calls — in `composeApp/src/commonMain/kotlin/syncro/ui/game/GameScreen.kt`

**Checkpoint**: All three user stories complete and integrated — `withFrameNanos` drives rendering; α computable per frame using dynamically measured tick intervals; frame times visible on stderr.

---

## Phase N: Polish & Cross-Cutting

**Purpose**: Final validation and visual confirmation.

- [X] T027 [P] Run `./gradlew check` and resolve any compilation errors or test failures across all modules
- [X] T028 [P] Run `./gradlew detekt` and fix any lint violations introduced by this branch
- [X] T029 Walk through the manual acceptance checklist in `specs/002-city-rendering-state/quickstart.md` and confirm all 12 items pass

---

## Dependencies & Execution Order

### Phase Dependencies

```
Phase 1 (Setup)
  ↓
Phase 2 (Foundational — T002, T003) ← both parallel
  ↓
Phase 3 (US1) ← already complete ✅
  ↓
Phase 3.1 (Entrance fix — T030, T031) ← both parallel, start immediately
  ↓
Phase 4 (US2) ← depends on Phase 3.1 complete
  ↓
Phase 5 (US3) ← T019 can start in parallel with Phase 4; T023–T026 need Phase 4 complete
  ↓
Phase N (Polish)
```

### User Story Dependencies

- **US1 (P1)**: No other story dependency — starts after Foundational
- **US2 (P2)**: Adds gesture layer on top of US1's `ViewportTransform` and `GameScreen`
- **US3 (P3)**: `RenderFrame` / `GameViewModel` / `GameLoop` changes (T019–T022) can be worked in parallel with US2; `GameScreen` upgrade (T023–T026) needs both US2 and T021 complete

### Within Each Story

- US1: T005 (generator) and T007+T008+T009 (palette/logger/wiring) are parallel tracks → T010+T011 → T012+T013 parallel → T014
- US2: T015 (clamp logic) → T016 → T017 → T018 (sequential, same file)
- US3: T019 → T020 → T021 → T022+T023 parallel → T024 → T025+T026 parallel

---

## Parallel Opportunities

### Phase 2 — both tasks simultaneously

```
T002 Building.occupiedTiles
T003 CityGenerator interface
```

### Phase 3 (US1) — two parallel tracks from the start

```
Track A: T005 → T006                    (domain — generator + tests)
Track B: T007, T008, T009 in parallel   (palette, logger, ViewModel wiring)
         ↓
         T010 (CityRenderer, depends T007)
         T011 (ViewportTransform)
         ↓
         T012 ‖ T013  (desktop + Android entry wiring — different files)
         ↓
         T014 (GameScreen)
```

### Phase 3.1 — both tasks simultaneously

```
T030 HardCodedCityGenerator entrances
T031 HardCodedCityGeneratorTest entrance assertions
```

### Phase 5 (US3) — partial overlap with Phase 4

```
While Phase 4 runs:   T019 → T020 → T021 → T022   (app layer, no UI dependency)
After Phase 4 done:   T023 → T024 → T025 ‖ T026   (UI upgrade)
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Phase 1: verify baseline
2. Phase 2: foundational domain changes
3. Phase 3: US1 — city visible in 1 second
4. **STOP and VALIDATE** — run the app, confirm city renders, run `./gradlew :domain:check`
5. Demo-ready at this point

### Incremental Delivery

1. Phase 1 + 2 → Foundation
2. Phase 3 → City visible → test → Demo 1
3. Phase 4 → Pan/zoom → test → Demo 2
4. Phase 5 → 60 FPS loop → test → Demo 3
5. Phase N → Polish → PR ready

### Parallel Team Strategy (3 developers)

After Phase 2:
- **Developer A**: US1 Track A — `HardCodedCityGenerator` + tests (T005, T006)
- **Developer B**: US1 Track B — `CityPalette`, `GameLogger`, `initialSessionState` wiring (T007, T008, T009)
- **Developer C**: US3 app-layer — `RenderFrame`, `GameViewModel`, `GameLoop` (T019, T020, T021, T022) — can begin in parallel with US1

Once US1 Track B is complete: Developer B moves to `CityRenderer` (T010) → `ViewportTransform` (T011) → entry wiring (T012, T013).  
Once US1 is complete: team converges on US2, then US3 UI upgrade.

---

## Notes

- All `[P]` tasks touch different files — safe to run truly concurrently
- The `[US3]` app-layer tasks (T019–T022) are in a different module (`app/`) from US2 (`composeApp/`) — they can be developed in parallel
- `GameScreen.kt` is touched by US1 (T014), US2 (T016, T017, T018), and US3 (T023–T026) — these MUST be sequential within the file
- Corner radius constant belongs in `CityRenderer.kt` as a private `const` — not in the spec (implementation-defined per clarification session)
- `α` flows through `CityRenderer` signatures but is intentionally unused in this branch (FR-009) — this is correct, not a bug
- `tickIntervalNs` in `RenderFrame` is the **measured** wall-clock duration between consecutive ticks (`currentTickNs − prevTickNs`), never a constant. `NORMAL_TICKS_PER_SEC` remains a private scheduling constant inside `GameLoop` only — it is NOT used to compute `tickIntervalNs`
- T030/T031 (Phase 3.1) are the only work items introduced by the 2026-05-24 rebase; they are a small two-task fix completable in one short session as a single `[domain]` PR
- `Building.entrances` entrance tiles are NOT rendered in this branch — they exist for domain correctness only; entrance rendering is deferred to a future branch
