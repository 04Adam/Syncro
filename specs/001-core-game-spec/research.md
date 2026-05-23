# Research: Core Game — Syncro

**Branch**: `001-core-game-spec` | **Date**: 2026-05-11

---

## 1. Compose Canvas for 2D Game Rendering

**Decision**: Use `androidx.compose.foundation.Canvas` composable with `DrawScope` for all
city rendering.

**Rationale**: `DrawScope` supports arbitrary line drawing including diagonal roads natively
via `drawLine(color, start, end, strokeWidth)` — no coordinate clamping to grid. The full
set of primitives needed (lines, circles, rectangles, paths) is available. No external
rendering library is required, which aligns with Principle II (Compose Multiplatform First).

**Game-loop → UI integration pattern**:
```kotlin
// In GameViewModel (app layer)
val gameState: StateFlow<GameState> = _gameState.asStateFlow()

// In GameScreen (ui layer)
val state by viewModel.gameState.collectAsState()
Canvas(modifier = Modifier.fillMaxSize()) {
    drawCity(state.city)
    drawVehicles(state.vehicles)
    drawGreenways(state.greenways)
}
```
The simulation tick runs on `Dispatchers.Default`, writes an immutable `GameState` snapshot,
and emits it to a `MutableStateFlow`. Compose collects the flow on the Main dispatcher and
triggers a single recomposition per frame. This keeps the 8 ms simulation tick budget
independent of Compose frame scheduling.

**Desktop frame-rate note**: Compose Desktop targets 60 FPS by default via V-sync. Avoid
calling `invalidate()` or forcing recomposition more than once per simulation tick; extra
emissions on Default that arrive before the next vsync are coalesced by `StateFlow`'s
conflation semantics — the UI always sees the latest state, never a stale one.

**Alternatives considered**:
- LibGDX: rejected — large dependency, Java-centric API, conflicts with Kotlin-First principle.
- Skiko (raw Skia): rejected — low-level, no Compose integration, significant boilerplate.

---

## 2. Green-Wave Phase-Offset Algorithm

**Decision**: Implement the classic offset formula per link, normalising all intersections in
a greenway to a shared cycle length.

**Algorithm**:

Given a greenway with intersections `[I₁, I₂, …, Iₙ]` and a desired travel speed `v`:

1. **Normalise cycle length**: All intersections in the greenway MUST share the same
   `cycleLength`. Use `max(cycleLengths)` rounded up to the nearest integer. Store this
   as `Greenway.cycleLength`.

2. **Compute travel time** between consecutive intersections:
   ```
   travelTime(i) = distance(Iᵢ, Iᵢ₊₁) / v
   ```
   where `v` = road speed limit on the connecting segment (or the minimum speed limit
   if multiple segments connect them).

3. **Assign phase offset** for each intersection `Iᵢ` (I₁ has offset 0):
   ```
   offset(I₁) = 0
   offset(Iᵢ₊₁) = (offset(Iᵢ) + travelTime(i)) mod cycleLength
   ```

4. **Apply offset**: Each intersection's green phase for the greenway direction starts
   at `offset(Iᵢ)` seconds into the cycle. Conflicting phases are shifted accordingly.

**Conflict resolution**: If an intersection is already a node of a different greenway, the
two phase assignments conflict. The player is notified and must choose which greenway takes
priority (FR-023). The lower-priority greenway is paused (not deleted) until the conflict
is resolved.

**Alternatives considered**:
- MAXBAND/PASSER optimisation (maximise bandwidth across all offsets simultaneously):
  rejected — computationally expensive, over-engineered for a game with ≤ 20 greenway nodes.

---

## 3. Session Persistence with kotlinx.serialization

**Decision**: `expect/actual` `PlatformIO` interface; atomic write (write-to-temp then rename);
JSON format via `kotlinx.serialization`.

**Pattern**:
```kotlin
// commonMain (domain/persistence)
expect object PlatformIO {
    fun savePath(): String
}

// desktopMain
actual object PlatformIO {
    actual fun savePath(): String =
        System.getProperty("user.home") + "/.syncro/session.json"
}

// androidMain
actual object PlatformIO {
    actual fun savePath(): String = context.filesDir.absolutePath + "/session.json"
    // Context injected via companion object / DI at app startup
}
```

**Atomic write** (prevent corruption on crash/close):
```kotlin
suspend fun saveSession(state: SessionState) = withContext(Dispatchers.IO) {
    val target = File(PlatformIO.savePath())
    val tmp = File(target.parent, "session.tmp")
    tmp.writeText(Json.encodeToString(SessionState.serializer(), state))
    tmp.renameTo(target)   // atomic on POSIX; best-effort on Windows
}
```

**Sealed class serialisation**: All sealed hierarchies annotated with
`@Serializable` + `@SerialName` per subtype. Value classes (`@JvmInline`) use the
default serialiser for their underlying type (no custom serialiser needed if the
underlying type is primitive or already `@Serializable`).

**Alternatives considered**:
- SQLite/Room: rejected — relational model adds schema migration risk; JSON is simpler for
  a single save-slot game.
- DataStore: rejected — Android-specific; not available in commonMain.

---

## 4. A* Pathfinding on a Mixed Orthogonal/Diagonal Graph

**Decision**: Standard A* on a weighted directed graph; edge weight = `segment.length / segment.speedLimit` (travel time in in-game seconds); heuristic = Euclidean distance to destination.

**Diagonal edge length**: Calculated geometrically from node positions — no approximation.
A 45° diagonal between two nodes 100 units apart horizontally has length 141.4 units, so
its travel time is correctly longer than a same-distance orthogonal road.

**Route re-computation trigger**: Re-route a vehicle when:
1. Its current route segment is blocked (accident, redevelopment).
2. It has been stationary for > `BalanceConfig.reroute​Threshold​Seconds` (prevents
   vehicles from waiting forever in a dead-end queue).

**Performance bound**: With ≤ 300 intersections at peak, worst-case A* is O(300 log 300)
per vehicle. At 200 vehicles rerouting simultaneously the total cost is well within the
8 ms tick budget. Route computation is dispatched to `Dispatchers.Default` and the result
applied to `Vehicle` state atomically.

---

## 5. 2D Gaussian Spatial Probability Map

**Decision**: Evaluate a 2D isotropic Gaussian at each building's world position; multiply
by per-building-type time-of-day weight; normalise across all candidate buildings.

**Formula**:
```
spatialWeight(b) = exp(−(‖b.position − cityCenter‖²) / (2σ²))
sigma = BalanceConfig.gaussianBaseSigma × (cityRadius / BalanceConfig.referenceRadius)
P(b) = normalize(spatialWeight(b) × typeWeight(b.type, timeOfDay))
```

**Pre-computation**: Recompute the weight table nightly (after city expansion updates
`cityRadius`). Cache as a `Map<BuildingId, Float>`. Cost is O(B) where B ≤ ~500 buildings
— negligible.

**Return-destination split**: For evening return trips, the weight table is rebuilt with
`Residential` and `MultiLevelGarage` types having non-zero weights; all other types are
zeroed. Home (`Residential` matching `vehicle.homeBuilding`) receives an additional
`BalanceConfig.homeReturnBonus` multiplier to make it strongly preferred.

---

## 6. Nagel–Schreckenberg Physics Parameters

**Decision**: Two global constants in `BalanceConfig` — `vMax: Float` (maximum speed in
cells per tick) and `dawdlingProbability: Float` (spontaneous deceleration probability `p`).
All edges share these defaults in the skeleton branch.

**NS model step sequence** (per vehicle, per tick):
1. **Accelerate**: `v ← min(v + 1, vMax)`
2. **Brake for gap**: `v ← min(v, gap_ahead)` where `gap_ahead` = cells to next occupied
   cell or edge boundary
3. **Dawdle**: with probability `p`, `v ← max(v − 1, 0)`
4. **Move**: advance vehicle by `v` cells

**Calibration baseline**: `vMax = 5` cells/tick, `p = 0.1` produces realistic stop-and-go
waves. With `ticksPerInGameSecond = 10` and a typical road edge of 20 cells, a vehicle
traverses the edge in ~4 in-game seconds at free flow — plausible for a city block.

**Future extension**: Per-edge overrides will be introduced when FR-037 (road speed-limit
upgrades) is implemented. The design is: `TopologyEdge` gains an optional `vMaxOverride:
Float?`; the simulation uses it if set, otherwise falls back to `BalanceConfig.vMax`.

**Alternatives considered**:
- Storing `vMax` in `TopologyEdge` from the start: rejected for skeleton scope — premature
  complexity; global defaults are sufficient until road upgrade mechanics are implemented.
