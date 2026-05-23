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
            tickIntervalNs = 1L,   // safe sentinel; replaced after first tick
        )
    )
    val renderFrame: StateFlow<RenderFrame> = _renderFrame.asStateFlow()

    // MODIFIED signature — GameLoop passes the dynamically measured interval:
    internal fun onTick(session: SessionState, tickNs: Long, tickIntervalNs: Long) {
        val prev = _renderFrame.value.nextSnapshot
        _renderFrame.value = RenderFrame(
            prevSnapshot = prev,
            nextSnapshot = session,
            lastTickNs = tickNs,
            tickIntervalNs = tickIntervalNs,  // measured by GameLoop: currentTickNs − prevTickNs
        )
        _gameState.value = session.toGameState()
    }
}
```

---

### `GameLoop` — `app/game/GameLoop.kt`

**Change**: Track `prevTickNs` across loop iterations and compute `tickIntervalNs` dynamically
each tick. No fixed-rate constant is used.

```kotlin
// At loop start (captured once when start() is called):
var prevTickNs: Long = currentMonotonicNs()

// Inside the tick loop, after engine.tick():
val currentTickNs = currentMonotonicNs()
val tickIntervalNs = currentTickNs - prevTickNs
prevTickNs = currentTickNs
viewModel.onTick(newSession, currentTickNs, tickIntervalNs)
```

**Clock choice**: `TimeSource.Monotonic` (`kotlin.time`, commonMain) is the correct source —
monotonic, platform-independent, and compatible with `withFrameNanos` on JVM targets.
`withFrameNanos` and `TimeSource.Monotonic` share the same underlying monotonic clock on both
JVM targets (desktop and Android), making `(frameNs − lastTickNs)` a valid numerator in the α
formula.

**Why per-tick measurement**: `GameLoop` adjusts its tick cadence when `speedMultiplier` changes.
Deriving `tickIntervalNs` from `NORMAL_TICKS_PER_SEC` would produce incorrect α values at any
speed other than 1×. Measuring the actual elapsed duration between consecutive ticks ensures the
interpolation factor is always accurate regardless of current speed.

**Initial value**: `prevTickNs` is set to the moment `start()` is invoked, so the first tick
produces a meaningful `tickIntervalNs` (the actual warm-up latency). The initial `RenderFrame`
uses `tickIntervalNs = 1L` as a harmless sentinel for the zero or one frame rendered before the
first tick arrives.

---

## New Entities

### `RenderFrame` — `app/game/RenderFrame.kt`

```kotlin
data class RenderFrame(
    val prevSnapshot: SessionState,
    val nextSnapshot: SessionState,
    val lastTickNs: Long,        // monotonic nanoseconds at tick completion (TimeSource.Monotonic)
    val tickIntervalNs: Long,    // measured duration between prevSnapshot's tick and nextSnapshot's tick
                                 // computed by GameLoop as currentTickNs − prevTickNs; never a constant
)
```

**Lifecycle**: Initial value has `prevSnapshot == nextSnapshot == initialSession`, `lastTickNs = 0L`,
and `tickIntervalNs = 1L` (sentinel to avoid division by zero before the first tick). After the
first tick, both snapshots diverge and `tickIntervalNs` reflects the actual measured interval.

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

Per tick (cadence varies with speedMultiplier, Dispatchers.Default):
  → engine.tick(session) → newSession
  → currentTickNs = currentMonotonicNs()
  → tickIntervalNs = currentTickNs − prevTickNs  (measured; no constant)
  → prevTickNs = currentTickNs
  → viewModel.onTick(newSession, currentTickNs, tickIntervalNs)
    → _renderFrame: prev=oldSession, next=newSession, lastTickNs=currentTickNs, tickIntervalNs=measured
    → _gameState: computed from newSession

Per frame (60–120 FPS, withFrameNanos on Main):
  → frameNs from withFrameNanos callback
  → α = clamp((frameNs - lastTickNs) / renderFrame.tickIntervalNs, 0.0, 1.0)
      where tickIntervalNs is the dynamically measured field in the current RenderFrame
  → drawBackground()
  → for each TilePos in renderFrame.nextSnapshot.city.tiles: drawTile(...)
  → for each Building in buildingRects: drawBuilding(...)
  → GameLogger.log("Render", "α=$alpha frameNs=$frameNs")
```
