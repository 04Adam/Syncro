# Research: City Rendering and Initial State

**Branch**: `002-city-rendering-state` | **Date**: 2026-05-23

## Decision 1 — `withFrameNanos` Driving Pattern

**Decision**: Inside the Canvas composable, use a `LaunchedEffect(Unit)` with a `while(true) { withFrameNanos { frameNs = it } }` loop updating a `mutableLongStateOf`. The Canvas reads `frameNs` on every recomposition triggered by the state update.

```kotlin
var frameNs by remember { mutableLongStateOf(System.nanoTime()) }
LaunchedEffect(Unit) {
    while (true) { withFrameNanos { frameNs = it } }
}
Canvas(Modifier.fillMaxSize()) {
    val alpha = computeAlpha(frameNs, renderFrame)
    drawCity(renderFrame.nextSnapshot.city, alpha, viewportTransform)
}
```

**Rationale**: `withFrameNanos` (in `androidx.compose.runtime`, available in `commonMain`) is the only mechanism that delivers per-VSYNC callbacks in shared Compose code. Updating a primitive `Long` state triggers a lightweight invalidation — Compose skips structural diffing for primitive state changes and goes straight to drawing. This gives 60–120 FPS depending on display, independent of the 7 ticks/sec simulation rate.

**Alternatives considered**:
- `collectAsState` on `renderFrame` — drives recomposition at 7 FPS, violates FR-007.
- Platform-specific render loops (GLFW callback on desktop, Choreographer on Android) — violates Constitution Principle II.
- `Canvas.drawBehind` with coroutine — equivalent but more verbose; `LaunchedEffect` + Canvas is idiomatic Compose Multiplatform.

---

## Decision 2 — Pan + Zoom Gesture Handling

**Decision**:
- **Pan + pinch** (both platforms): `Modifier.pointerInput(Unit) { detectTransformGestures { centroid, pan, zoom, _ -> ... } }` in `commonMain`. The `centroid` parameter provides the zoom origin (midpoint of two fingers on Android, pointer position on desktop).
- **Desktop scroll wheel**: `Modifier.onPointerEvent(PointerEventType.Scroll) { event -> ... }` also in `commonMain`. Scroll delta from `event.changes.first().scrollDelta.y`.

Both modifiers are applied to the same `Canvas` composable, stacked.

**Rationale**: `detectTransformGestures` handles one-finger drag (pan) and two-finger pinch (scale) in a single unified gesture detector available in `commonMain` since Compose Multiplatform 1.4. It delivers `centroid` for accurate zoom-origin calculation (FR-021). `onPointerEvent(Scroll)` is the standard Compose Desktop scroll API, also declared in `commonMain` for multiplatform use.

**Alternatives considered**:
- Separate `detectDragGestures` + `detectTransformGestures` — redundant; `detectTransformGestures` already handles pan.
- `AWTMouseWheelListener` — desktop JVM only, violates Principle II.
- `PointerInputScope.awaitPointerEvent` manual loop — more control but significantly more boilerplate with no benefit at this scope.

---

## Decision 3 — `GameLogger` Implementation

**Decision**: `GameLogger` is a singleton object in `app/commonMain` with a mutable function reference:

```kotlin
object GameLogger {
    var output: (tag: String, msg: String) -> Unit = { _, _ -> }
    fun log(tag: String, msg: String) = output(tag, msg)
}
```

Platform entry points (`Main.kt`, `MainActivity`) initialise it before the game loop starts:
```kotlin
GameLogger.output = { tag, msg -> System.err.println("[$tag] $msg") }
```

**Rationale**: Both targets (desktop JVM and Android) are JVM-based, so `System.err` is available at the entry-point call sites. The logger interface itself is pure Kotlin with no JVM imports in `commonMain`. This matches the project's existing `PlatformIO` pattern (interface in `app/commonMain`, concrete impl in platform entry points). No `expect`/`actual` plumbing required.

**Alternatives considered**:
- `expect`/`actual` — both `actual` implementations would be identical (`System.err.println`); unnecessary complexity.
- `println` to stdout — loses stderr routing; not what the spec requires.
- Logging library (`slf4j`, `log4j`) — introduces a new dependency, requires consensus from all team members (Constitution governance rule); overkill for a dev diagnostic tool.

---

## Decision 4 — `RenderFrame` Snapshot Type

**Decision**: `RenderFrame` holds `SessionState` (not `GameState`) for `prevSnapshot` and `nextSnapshot`.

```kotlin
data class RenderFrame(
    val prevSnapshot: SessionState,
    val nextSnapshot: SessionState,
    val lastTickNs: Long,
    val tickIntervalNs: Long,
)
```

**Rationale**: Vehicle position data (the primary future interpolation target) lives in `SessionState.vehicles`. `GameState` additionally stores computed metrics (`PerformanceSnapshot`) that the renderer never needs. Keeping `SessionState` avoids a redundant `computeMetrics()` call per tick solely for the renderer and minimises per-tick allocation. `RenderFrame` is an `app`-layer type and `SessionState` is a `domain` type — `app` depending on `domain` is correct per Principle I.

**Alternatives considered**:
- `GameState` snapshots — requires extra `computeMetrics()` call; metrics not needed by renderer.
- Custom lightweight snapshot — premature abstraction; `SessionState` already covers this branch's needs exactly.

---

## Decision 5 — `Building.occupiedTiles` Addition Strategy

**Decision**: Add `occupiedTiles: Set<TilePos>` as a **required** (non-defaulting) constructor parameter to `Building`, with an `init` guard:

```kotlin
data class Building(
    val id: BuildingId,
    val type: BuildingType,
    val parkedVehicleCount: Int,
    val entrances: List<CellPos>,
    val occupiedTiles: Set<TilePos>,   // NEW
) {
    init {
        require(parkedVehicleCount >= 0) { "parkedVehicleCount must be non-negative" }
        require(occupiedTiles.isNotEmpty()) { "occupiedTiles must not be empty" }
    }
}
```

**Impact on existing code**: The only `Building` construction site in the current codebase is `initialSessionState()` in `GameViewModel.kt`, where `buildings = emptyMap()` — no `Building` instances are constructed there. Zero existing callsites break.

**Rationale**: Required field enforces correctness at compile time. No construction site can silently omit footprint data. Future `CityGenerator` implementations receive a compiler error if they forget `occupiedTiles`.

**Alternatives considered**:
- Default to `emptySet()` — silently allows invalid Building instances; defeats the intent of FR-017.
- Separate `BuildingFootprint` data class — unnecessary indirection; `Set<TilePos>` is sufficient and idiomatic.

---

## Decision 6 — `BuildingRegion` Pre-computation

**Decision**: Inside the `GameScreen` composable, use `remember(city)` to pre-compute a `Map<BuildingId, Rect>` of bounding rectangles from `building.occupiedTiles`. Pass this map to `CityRenderer.drawBuilding()`.

```kotlin
val buildingRects = remember(city) {
    city.buildings.values.associate { b ->
        b.id to b.occupiedTiles.boundingRect()  // extension computing min/max col/row
    }
}
```

**Rationale**: City is static in this branch — computing bounding rects once on first composition (and again only if `city` changes, which won't happen here) eliminates per-frame iteration over `occupiedTiles` and avoids unnecessary object allocations in the hot draw path. `Rect` is a value type in Compose — safe to store in a remembered map.

**Alternatives considered**:
- Compute per-frame inside `Canvas` draw — simple but allocates a `Rect` per building per frame at 60+ FPS; unnecessary GC pressure.
- Pre-compute in `HardCodedCityGenerator` as a named property — tightly couples rendering concern to domain layer, violating Principle I.

---

## Decision 7 — Turn Tile Arc Rendering

**Decision**: Render each `TurnXX` tile using a `Path` with `moveTo` + `arcTo` to draw a quarter-circle arc, then fill with the road surface colour. Clip the tile area first to prevent the arc from bleeding into adjacent tiles.

For `TurnNE` (connects North and East sides):
```kotlin
fun DrawScope.drawTurnNE(topLeft: Offset, tilePx: Float, cornerRadius: Float) {
    clipRect(topLeft.x, topLeft.y, topLeft.x + tilePx, topLeft.y + tilePx) {
        val path = Path().apply {
            moveTo(topLeft.x, topLeft.y + tilePx / 2)           // left mid (road width entry)
            arcTo(                                               // quarter arc centred at top-left corner
                rect = Rect(topLeft.x - tilePx / 2, topLeft.y - tilePx / 2,
                            topLeft.x + tilePx / 2, topLeft.y + tilePx / 2),
                startAngleDegrees = 90f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false
            )
            // close with road-width stroke handled by strokeWidth
        }
        drawPath(path, color = CityPalette.RoadSurface, style = Stroke(width = roadBandWidth))
    }
}
```

**Rationale**: `Path.arcTo()` is available in `androidx.compose.ui.graphics.Path` (commonMain). Using a stroke-style arc with `roadBandWidth ≈ tilePx * 0.55f` naturally centres the road band. Clipping to the tile rect prevents visual overlap with adjacent tiles at any zoom.

**Alternatives considered**:
- Two rounded-rect halves masked together — more shapes, no visual advantage.
- Diagonal rectangular road band — explicitly forbidden by FR-013.
- `Canvas.drawArc()` — draws an arc sector (pie slice), not a path stroke; would require masking to achieve a road band; `Path.arcTo` is more precise.
