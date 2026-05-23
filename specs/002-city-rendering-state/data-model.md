# Data Model: City Rendering and Initial State

**Branch**: `002-city-rendering-state` | **Date**: 2026-05-23

## Modified Entities

### `Building` — `domain/city/Building.kt`

**Change**: Add `occupiedTiles: Set<TilePos>` as a required constructor parameter.

```kotlin
data class Building(
    val id: BuildingId,
    val type: BuildingType,
    val parkedVehicleCount: Int,
    val entrances: List<CellPos>,
    val occupiedTiles: Set<TilePos>,        // NEW — all BuildingPart tile positions
) {
    init {
        require(parkedVehicleCount >= 0) { "parkedVehicleCount must be non-negative" }
        require(occupiedTiles.isNotEmpty()) { "occupiedTiles must not be empty" }
    }
}
```

**Constraints**:
- `occupiedTiles.isNotEmpty()` — enforced by `init` block.
- Each `TilePos` in `occupiedTiles` MUST correspond to a `BuildingPart` tile in `city.tiles`.
- All tiles in `occupiedTiles` MUST form a rectangular footprint in the hard-coded city.

**Impact**: Zero existing construction sites broken — current code uses `buildings = emptyMap()` everywhere.

---

### `GameViewModel` — `app/game/GameViewModel.kt`

**Changes**:
1. Add `cityGenerator: CityGenerator` constructor parameter.
2. Add `val renderFrame: StateFlow<RenderFrame>` exposing the two most recent snapshots.
3. Modify `onTick(session, tickNs)` to accept the tick wall-clock nanosecond timestamp.

```kotlin
class GameViewModel(
    private val engine: SimulationEngine,
    private val cityGenerator: CityGenerator,       // NEW
    initialSession: SessionState,
    private val scope: CoroutineScope,
) {
    // existing:
    val gameState: StateFlow<GameState>

    // NEW:
    private val _renderFrame = MutableStateFlow(
        RenderFrame(
            prevSnapshot = initialSession,
            nextSnapshot = initialSession,
            lastTickNs = 0L,
            tickIntervalNs = (1_000_000_000L / GameLoop.NORMAL_TICKS_PER_SEC),
        )
    )
    val renderFrame: StateFlow<RenderFrame> = _renderFrame.asStateFlow()

    // MODIFIED signature:
    internal fun onTick(session: SessionState, tickNs: Long) {
        val prev = _renderFrame.value.nextSnapshot
        _renderFrame.value = RenderFrame(
            prevSnapshot = prev,
            nextSnapshot = session,
            lastTickNs = tickNs,
            tickIntervalNs = _renderFrame.value.tickIntervalNs,
        )
        _gameState.value = session.toGameState()
    }
}
```

---

### `GameLoop` — `app/game/GameLoop.kt`

**Change**: Capture `TimeSource.Monotonic` timestamp immediately after `engine.tick()` and pass to `viewModel.onTick()`.

```kotlin
val tickNs = TimeSource.Monotonic.markNow().elapsedNow().inWholeNanoseconds  // relative, not epoch
// OR: capture absolute wall-clock via System.nanoTime() — see note below
viewModel.onTick(session, tickNs)
```

**Note on clock choice**: `TimeSource.Monotonic` is available in `kotlin.time` (commonMain) and is the correct choice — it is monotonic, avoids `System.nanoTime()` (which is JVM-only). The frame loop reads the same monotonic clock via `withFrameNanos`, which also provides a monotonic nanosecond timestamp. Both sides must use compatible monotonic sources for α to be correct.

`withFrameNanos` provides nanoseconds from an arbitrary epoch (platform monotonic clock). `TimeSource.Monotonic.markNow().elapsedNow().inWholeNanoseconds` is relative to mark creation — not directly comparable to `withFrameNanos` values. **Correct approach**: store the absolute `Long` from `withFrameNanos` style, or use a shared epoch. See `GameLogger` for the frame-time logging side.

**Revised approach**: Store `lastTickFrameNs` as the value that `withFrameNanos` would have produced at tick time. Since the tick runs on `Dispatchers.Default` and `withFrameNanos` runs on `Main`, use a `MutableLongStateOf` written by the render loop to record the frame time at the moment `renderFrame` changes, OR record the monotonic nanosecond at tick completion using `System.nanoTime()` (accessible in `desktopMain`/`androidMain` entry points) vs. having `GameLoop` use a clock interface.

**Pragmatic decision**: Since `GameLoop` already uses `kotlin.time.TimeSource.Monotonic` for tick timing, and `withFrameNanos` returns nanoseconds from the same underlying monotonic source on both JVM targets, use `TimeSource.Monotonic.markNow()` with a shared reference epoch captured at app start. Document in `quickstart.md` that on JVM, `withFrameNanos` and `TimeSource.Monotonic` share the same monotonic clock, making the comparison valid.

`NORMAL_TICKS_PER_SEC` promoted to `internal const` so `GameViewModel` can reference it for `tickIntervalNs`.

---

## New Entities

### `RenderFrame` — `app/game/RenderFrame.kt`

```kotlin
data class RenderFrame(
    val prevSnapshot: SessionState,
    val nextSnapshot: SessionState,
    val lastTickNs: Long,        // monotonic nanoseconds at tick completion (TimeSource.Monotonic)
    val tickIntervalNs: Long,    // target interval = 1_000_000_000 / NORMAL_TICKS_PER_SEC
)
```

**Lifecycle**: Initial value has `prevSnapshot == nextSnapshot == initialSession` and `lastTickNs = 0L`. After first tick, `prevSnapshot` and `nextSnapshot` diverge.

**Consumed by**: `GameScreen` composable reads `renderFrame` via `collectAsState()`, then computes `α = clamp((frameNs − lastTickNs) / tickIntervalNs, 0.0, 1.0)` per frame inside the `withFrameNanos` loop.

---

### `CityGenerator` — `domain/city/CityGenerator.kt`

```kotlin
interface CityGenerator {
    fun generate(): City
}
```

**Injected into**: `GameViewModel` constructor and `initialSessionState()` helper. No domain simulation code or UI rendering code references `CityGenerator` directly — only the session initialiser.

---

### `HardCodedCityGenerator` — `domain/city/HardCodedCityGenerator.kt`

```kotlin
class HardCodedCityGenerator : CityGenerator {
    override fun generate(): City { ... }
}
```

**Output contract**:

| Metric | Minimum | Note |
|--------|---------|------|
| Road tiles | 200 | `StraightH`, `StraightV`, `TurnNE`, `TurnNW`, `TurnSE`, `TurnSW` |
| Building tiles | 50 | `BuildingPart` tiles across ≥ 5 distinct `BuildingId`s |
| Intersection tiles | 20 | Mix of `IntersectionX`, `IntersectionT` (all 4 arms), `Roundabout` |
| All `TileType` variants | ✓ | Every non-`Empty` type appears at least once |
| Topology connected | ✓ | BFS from any road tile reaches all road tiles |
| Building footprints | Rectangular | 1×N, M×1, or M×N only |
| `occupiedTiles` populated | ✓ | Every `Building` has correct `TilePos` set |

**City layout**: A roughly 32×24 tile grid. The city is hand-authored in code as a Kotlin block
in `HardCodedCityGenerator.generate()`. Buildings are placed along road blocks; intersections
are spaced to allow traffic flow. The specific layout is an implementation concern — the above
contract is what matters for tests.

---

### `GameLogger` — `app/util/GameLogger.kt`

```kotlin
object GameLogger {
    var output: (tag: String, msg: String) -> Unit = { _, _ -> }

    fun log(tag: String, msg: String) = output(tag, msg)
}
```

**Initialisation** (in `Main.kt` and `MainActivity`, before game loop start):
```kotlin
GameLogger.output = { tag, msg -> System.err.println("[$tag] $msg") }
```

**Usage in rendering loop**:
```kotlin
GameLogger.log("Render", "frame $frameNs α=${"%.3f".format(alpha)}")
```

---

### `ViewportTransform` — `ui/game/ViewportTransform.kt`

```kotlin
data class ViewportTransform(
    val offsetX: Float,    // horizontal pan in screen pixels
    val offsetY: Float,    // vertical pan in screen pixels
    val scale: Float,      // zoom multiplier (1.0 = 64 dp per tile at screen density)
)
```

**Clamping rules** (applied in gesture handlers, not stored as separate state):
- `scale` ∈ `[minScale, maxScale]` where:
  - `minScale` = `min(viewportWidth, viewportHeight) / cityBoundingPx` with a small margin
  - `maxScale` = `viewportShorterSide / 3 / TILE_SIZE_DP` (one tile ≤ ⅓ viewport shorter side)
- `offsetX` clamped so city bounding box overlaps viewport by ≥ 10% of city width
- `offsetY` clamped so city bounding box overlaps viewport by ≥ 10% of city height

**Initial value**: Derived on first layout — scale = `minScale`; offset centres the city bounding box in the viewport.

---

### `CityPalette` — `ui/game/CityPalette.kt`

```kotlin
object CityPalette {
    val Background       = Color(0xFFF5F2EB)
    val RoadSurface      = Color(0xFFDDD8CF)
    val RoadStroke       = Color(0xFFC4BFB6)
    val RoundaboutIsland = Color(0xFFB8CABA)
    val Residential      = Color(0xFFE8A090)
    val Office           = Color(0xFF8FAFC4)
    val ShoppingMall     = Color(0xFFE8C07A)
    val Garage           = Color(0xFFC4B8A8)
    val CarDealership    = Color(0xFFB8A8C8)
}
```

---

### `CityRenderer` — `ui/game/CityRenderer.kt`

A file containing `DrawScope` extension functions. No class — stateless, idiomatic Compose.

```kotlin
// Top-level constants
const val TILE_SIZE_DP = 64f        // canonical unscaled tile size (FR-011)

// DrawScope extensions
fun DrawScope.drawStraightH(topLeft: Offset, tilePx: Float, alpha: Float)
fun DrawScope.drawStraightV(topLeft: Offset, tilePx: Float, alpha: Float)
fun DrawScope.drawTurnNE(topLeft: Offset, tilePx: Float, alpha: Float)
fun DrawScope.drawTurnNW(topLeft: Offset, tilePx: Float, alpha: Float)
fun DrawScope.drawTurnSE(topLeft: Offset, tilePx: Float, alpha: Float)
fun DrawScope.drawTurnSW(topLeft: Offset, tilePx: Float, alpha: Float)
fun DrawScope.drawIntersectionX(topLeft: Offset, tilePx: Float, alpha: Float)
fun DrawScope.drawIntersectionT(topLeft: Offset, tilePx: Float, missingArm: CardinalDir, alpha: Float)
fun DrawScope.drawRoundabout(topLeft: Offset, tilePx: Float, alpha: Float)
fun DrawScope.drawBuilding(rect: Rect, type: BuildingType, alpha: Float)
// Empty tiles — no-op (background fill only, handled by background drawRect)

// Dispatch function
fun DrawScope.drawTile(type: TileType, topLeft: Offset, tilePx: Float, alpha: Float)
```

`alpha` flows through all signatures as a reserved argument; no tile drawing uses it in this branch (tiles are static — FR-009).

## State & Lifecycle Summary

```
App start
  → HardCodedCityGenerator.generate() → City
  → initialSessionState(city) → SessionState (initial)
  → GameViewModel(renderFrame = initial, gameState = initial)
  → GameLoop.start()

Per tick (7/sec, Dispatchers.Default):
  → engine.tick(session) → newSession
  → capture tickNs (monotonic nanoseconds)
  → viewModel.onTick(newSession, tickNs)
    → _renderFrame: prev=oldSession, next=newSession, lastTickNs=tickNs
    → _gameState: computed from newSession

Per frame (60–120 FPS, withFrameNanos on Main):
  → frameNs from withFrameNanos callback
  → α = clamp((frameNs - lastTickNs) / tickIntervalNs, 0.0, 1.0)
  → drawBackground()
  → for each TilePos in renderFrame.nextSnapshot.city.tiles: drawTile(...)
  → for each Building in buildingRects: drawBuilding(...)
  → GameLogger.log("Render", "α=$alpha frameNs=$frameNs")
```
