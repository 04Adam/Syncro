# Feature Spec: Vehicle Movement Rendering Redesign

**Branch**: `feat/vehicle-movement-rendering`
**Created**: 2026-05-26
**Status**: Complete — all §1–6 implemented
**Scope**: Rendering architecture redesign — `composeApp/` (primary), `app/` (`GameLoop`), `domain/` (`BalanceConfig`).

## Implementation Progress

| § | Description | Status |
|---|---|---|
| 1 | Timing calibration (`ticksPerInGameDay` 480, `NORMAL_TICKS_PER_SEC` 2) | ✅ Done |
| 2 | Road-to-intersection lane geometry continuity (offset fix already in place; T030 test added) | ✅ Done |
| 3 | `LaneGeometry.interpolate()` binary search; T029 test added | ✅ Done |
| 4 | `VehicleRenderedPath` data class + `VehiclePathCache`; T031–T034 tests added | ✅ Done |
| 5 | `VehiclePathCache` wired into `VehicleLayer` via `LaunchedEffect`; verified no GameLoop lag | ✅ Done |
| 6 | `arcLengthHermite` + Fritsch–Carlson clamp; replace `sameEdgeHermite`/`crossEdgeHermite` | ✅ Done |
| 7 | Roundabout smooth entry/exit: three-segment path (right-turn connector → ring arc → right-turn connector) | ✅ Done |
| 8 | Building entrance/exit lateral offset: slight perpendicular pull-out/pull-in movement accompanying rotation | ✅ Done |

**Notes on §2**: the `offset = LANE_OFFSET_TILES` fix was already applied in commit `e52626f` on the previous branch. No code change was needed; only the endpoint-continuity test was added.

**Notes on §5 wiring**: `VehiclePathCache` lives in `composeApp/ui` (arc-length data derives from `LaneGeometry`, which is inaccessible to the `app` layer). Wiring is done in `VehicleLayer` via `LaunchedEffect(nextSnapshot)` + `withContext(Dispatchers.Default)`. The old `sameEdgeHermite`/`crossEdgeHermite` interpolation is still active; `pathCache.paths` is populated but not yet consumed by the renderer.

**Notes on §6 implementation**: A post-implementation bug was discovered and fixed: vehicles stuttered for 2 ticks on every intersection crossing because `remainingRoute` drops consumed edges on each edge advance (`dropWhile { it != targetEdgeId }`), causing `prevState.position.edgeId` to be absent from the current `renderedPath.routeSignature` → `prevIdx == -1` → fallback to `frameForSingleState`. Fix: `VehicleState.Moving` received a new upstream `wholeRoute: List<EdgeId>` field (set once at schedule/reroute time, same reference propagated by `applyMove`). `routeSignature` now holds `wholeRoute` (the full scheduled route). Cache invalidation is `existing.routeSignature === moving.wholeRoute` — O(1) reference equality. `prevState.position.edgeId` is now always found in `routeSignature` during normal driving.

## Context

The NS model simulation and rendering pipeline were implemented in branch `005-ns-vehicle-movement`
(merged via PR #7). The original rendering approach — 2D cubic Hermite on (x,y) per edge pair —
has several structural bugs that cannot be fixed by tuning constants:

- **Back-and-forth at v=0**: when a vehicle is blocked (doesn't advance between ticks),
  `prevCell == nextCell` but `prevVelocity > 0`. The Hermite departs with a non-zero tangent
  and must return to the same endpoint — a visible lunge-and-return animation.
- **Intersection skip / spinner**: `crossEdgeHermite` assumes exactly one edge boundary crossing
  per tick. When a fast vehicle traverses a short intersection internal path entirely within one
  tick (e.g. velocity=5, cellsInternalStraight=3, 3 cells remaining on approach → crosses
  internal edge entirely), the function uses a wrong `tCross` value and the wrong destination
  edge geometry, producing a skip or spinning artefact.
- **Multi-edge traversal ignored**: `crossEdgeHermite` splits at one `tCross` value. When a
  vehicle crosses two or more edge boundaries in a single tick (possible at vMax=5 on short
  intersection edges), `tCross` is computed for the first boundary only; the vehicle is placed
  on E2 for all `t > tCross` even if it actually ended up on E3 or E4.
- **Velocity discontinuity at junctions**: the tangent magnitude in `crossEdgeHermite` uses
  `tilePerCellFrom` for the first segment and `tilePerCellTo` for the second; these differ when
  cell arc lengths differ between adjacent edges, producing a speed jerk at the crossing point.
- **Android lag**: `LaneGeometry.interpolate()` uses `indexOfFirst` — O(n) scan over 12+
  arc-sample points, called multiple times per vehicle per frame.

This branch replaces the 2D Hermite approach with **1D Hermite interpolation on arc-length**
along a per-vehicle precomputed route path, eliminating all the above bugs structurally.

---

## Delta: What Changes

### 1. Timing calibration

**File**: `domain/src/commonMain/kotlin/syncro/domain/simulation/BalanceConfig.kt`
`ticksPerInGameDay`: `1260` → `480`

**File**: `app/src/commonMain/kotlin/syncro/app/game/GameLoop.kt`
`NORMAL_TICKS_PER_SEC`: `3` → `2`

Rationale: `vMax=5`, `cellsRoadStraight=3` → `5/3 ≈ 1.67 tiles/tick`. At 2 ticks/sec:
`3.33 tiles/sec` — the intended visual vehicle speed. At 3 ticks/sec vehicles were visually
too fast. One game day = `480 / 2 = 240 real seconds = 4 minutes`.

Note: departure probabilities were tuned for 1260 ticks/day. With 480 ticks/day (38% of
original), per-tick departure probabilities will need rebalancing in a follow-up balance branch
to maintain equivalent daily traffic volume. This spec does not touch departure params.

### 2. Road-to-intersection lane geometry continuity

**File**: `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometryBuilder.kt`

`internalPathGeometry` currently calls `entryExitPoints(tilePos, ..., offset = 0f)`.
Road-lane geometry uses `offset = LANE_OFFSET_TILES`. This produces a positional discontinuity
at road–intersection tile boundaries, visible as a small position jump and also as a gap in the
arc-length path (the precomputed path has a hole at every boundary node).

**Fix**: change `internalPathGeometry` to call `entryExitPoints` with `offset = LANE_OFFSET_TILES`
for both entry and exit of intersection internal paths. The arc geometry remains correct at this
offset — proof in the Research section.

Roundabout ring gap addressed in **§7** (three-segment connector path).

### 3. `LaneGeometry.interpolate()` binary search

**File**: `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometry.kt`

Replace the `indexOfFirst` scan with binary search on the sorted `points` array.
`indexOfFirst` is O(n) over `ARC_SAMPLES_PER_QUARTER` + 1 points per quarter arc. With
50 000+ vehicles each requiring 1–2 geometry lookups per frame at 60 FPS, the scan dominates
per-frame CPU time. Binary search reduces this to O(log n): 3–4 comparisons instead of ~7
on average for 12 samples.

Implementation: use `points.binarySearchBy(progression) { it.progression }` or an equivalent
index-returning lower-bound idiom.

### 4. `VehicleRenderedPath` and `VehiclePathCache`

**New file**: `composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleRenderedPath.kt`

```kotlin
// Precomputed arc-length index for one vehicle's whole scheduled route.
// All arc lengths are in tile units (same coordinate space as LaneGeometry).
data class VehicleRenderedPath(
    // Same reference as VehicleState.Moving.wholeRoute; used for O(1) staleness detection.
    val routeSignature: List<EdgeId>,
    // Cumulative arc length from the start of the route to the start of each edge.
    // Length = routeSignature.size + 1; last entry = totalArcLength.
    val edgeStartArcLengths: FloatArray,
    // Arc length per cell for each route edge (= edgeArcLength / cellCount).
    val arcLengthPerCell: FloatArray,     // length = routeSignature.size
    val totalArcLength: Float,
) {
    // Arc-length position for cell C on route edge at index routeIdx.
    fun arcLengthAt(routeIdx: Int, cell: Int): Float =
        edgeStartArcLengths[routeIdx] + (cell + 0.5f) * arcLengthPerCell[routeIdx]

    // Find the route edge index containing arc-length s via binary search.
    // Returns the index i such that edgeStartArcLengths[i] <= s < edgeStartArcLengths[i+1].
    fun edgeIndexAt(s: Float): Int { /* binary search over edgeStartArcLengths */ }
}
```

**New file**: `composeApp/src/commonMain/kotlin/syncro/ui/game/VehiclePathCache.kt`

Holds a `Map<VehicleId, VehicleRenderedPath>` and computes/invalidates paths:

```kotlin
class VehiclePathCache {
    // Snapshot visible to the rendering thread. Replaced atomically.
    @Volatile var paths: Map<VehicleId, VehicleRenderedPath> = emptyMap()
        private set

    // Called from Dispatchers.Default after each game tick.
    // Computes new paths for spawned vehicles and re-computes for rerouted vehicles.
    // Removes paths for despawned vehicles.
    // Blocks until all new paths are computed (reroutes are infrequent; acceptable latency).
    suspend fun update(
        vehicles: List<Vehicle>,
        topology: TopologyGraph,
        geometry: GeometryCache,
    )
}
```

**Layer**: `VehiclePathCache` lives in `composeApp/ui`. Arc-length data is derived from
`LaneGeometry.tileLength` (already computed in `GeometryCache`), which is only accessible
in `composeApp`. The `app` layer cannot hold this data without importing `LaneGeometry`.

**Computation**: for each route edge, `edgeArcLength = geometry.laneByEdge[edgeId].tileLength`
and `arcLengthPerCell = edgeArcLength / edge.cellCount`. The `edgeStartArcLengths` array is
a prefix sum of edge arc lengths.

**Staleness detection**: `existing.routeSignature === moving.wholeRoute` (reference equality, O(1)).
`wholeRoute` is set once at schedule/reroute time (`SimulationEngineImpl`: `wholeRoute = decision.route`) and the same reference is preserved by `VehicleMovementEngineImpl.applyMove` (`wholeRoute = moving.wholeRoute`) on every tick. The reference only changes on a genuine reroute — not on normal edge advancement. Paths are therefore built from `wholeRoute` (the full planned route from spawn/reroute to destination), covering all edges the vehicle will ever traverse under this schedule.

**Why not `remainingRoute`**: `remainingRoute` shrinks on every edge crossing (`dropWhile { it != targetEdgeId }`). Using it as the cache key caused O(vehicles × ticks) path rebuilds and — more critically — caused `prevState.position.edgeId` to fall off the path on every edge transition, producing 2-tick stutter at each intersection crossing (see Research section).

**Parallelisation**: `update()` uses `coroutineScope { vehicles.map { async { ... } }.awaitAll() }`
on `Dispatchers.Default` to compute all new paths concurrently.

**Reroute policy**: when a reroute is detected, block until the new path is computed before
rendering continues. Reroutes are infrequent (`rerouteThresholdTicks = 150`); one-tick
rendering stall is acceptable and avoids maintaining two rendering code paths.

### 5. 1D arc-length Hermite interpolation

**File**: `composeApp/src/commonMain/kotlin/syncro/ui/game/VehiclePainter.kt`

Remove `sameEdgeHermite` and `crossEdgeHermite`. Replace with `arcLengthHermite`.

`drawVehicle` gains a `renderedPath: VehicleRenderedPath?` parameter. When `null` (path not
yet cached for a newly spawned vehicle), fall back to `frameForSingleState` at the next state's
position.

```kotlin
internal fun arcLengthHermite(
    prev: VehicleState.Moving,
    next: VehicleState.Moving,
    prevRouteIdx: Int,   // index of prev.position.edgeId within renderedPath.routeSignature
    nextRouteIdx: Int,
    t: Float,
    renderedPath: VehicleRenderedPath,
    geometry: GeometryCache,
    topology: TopologyGraph,
): InterpolatedFrame {
    val sN = renderedPath.arcLengthAt(prevRouteIdx, prev.position.cell)
    val sNext = renderedPath.arcLengthAt(nextRouteIdx, next.position.cell)

    // Anti-overshoot guard: vehicle did not advance (blocked or velocity=0).
    if (sNext == sN) return pathLookup(sN, prevRouteIdx, renderedPath, geometry, topology)

    val mN    = prev.velocity  * renderedPath.arcLengthPerCell[prevRouteIdx] * VELOCITY_TO_TANGENT_SCALE
    val mNext = next.velocity  * renderedPath.arcLengthPerCell[nextRouteIdx] * VELOCITY_TO_TANGENT_SCALE

    // Fritsch-Carlson monotone adjustment: clamp tangents so the 1D Hermite is monotone
    // in arc-length, preventing any backward movement in s(t).
    val secant = sNext - sN
    val (m0, m1) = fritschCarlsonClamp(mN, mNext, secant)

    val s = hermite1D(sN, sNext, m0, m1, t.coerceIn(0f, 1f))
    val edgeIdx = renderedPath.edgeIndexAt(s)
    return pathLookup(s, edgeIdx, renderedPath, geometry, topology)
}

// Evaluate the LaneGeometry at arc-length s within the route.
private fun pathLookup(
    s: Float,
    edgeIdx: Int,
    renderedPath: VehicleRenderedPath,
    geometry: GeometryCache,
    topology: TopologyGraph,
): InterpolatedFrame {
    val edgeId = renderedPath.routeSignature[edgeIdx]
    val edgeArcLen = renderedPath.edgeStartArcLengths[edgeIdx + 1] - renderedPath.edgeStartArcLengths[edgeIdx]
    val localProg = if (edgeArcLen <= 0f) 0f else
        ((s - renderedPath.edgeStartArcLengths[edgeIdx]) / edgeArcLen).coerceIn(0f, 1f)
    val geom = geometry.laneByEdge[edgeId]
        ?: return InterpolatedFrame(0f, 0f, 0f)
    val p = geom.interpolate(localProg)
    return InterpolatedFrame(p.x, p.y, p.heading)
}
```

**`hermite1D`**: standard cubic Hermite scalar formula:
```
h00 = 2t³ − 3t² + 1;  h10 = t³ − 2t² + t;  h01 = −2t³ + 3t²;  h11 = t³ − t²
s(t) = h00·s0 + h10·m0 + h01·s1 + h11·m1
```

**`prevRouteIdx` and `nextRouteIdx`** computation: look up `prev.position.edgeId` in
`renderedPath.routeSignature`. Since vehicles advance along the route (never go backward),
cache the last known index as a hint for O(1) amortized lookup.

### 6. Anti-overshoot and monotone interpolation

**Guard** (explicit, handles v=0 stuck case):
```kotlin
if (sNext == sN) return pathLookup(sN, prevRouteIdx, renderedPath, geometry, topology)
```

**Fritsch–Carlson monotone clamp** (general case, prevents overshoot at any velocity):
```kotlin
fun fritschCarlsonClamp(m0: Float, m1: Float, secant: Float): Pair<Float, Float> {
    if (secant == 0f) return Pair(0f, 0f)
    val a0 = m0 / secant
    val a1 = m1 / secant
    val clampedA0 = a0.coerceIn(0f, 3f)
    val clampedA1 = a1.coerceIn(0f, 3f)
    // Reduce both if their sum exceeds 3 (ensures no local minimum/maximum inside [0,1]).
    val sum = clampedA0 + clampedA1
    return if (sum > 3f) {
        val scale = 3f / sum
        Pair(clampedA0 * scale * secant, clampedA1 * scale * secant)
    } else {
        Pair(clampedA0 * secant, clampedA1 * secant)
    }
}
```

This guarantees `s(t) ∈ [s0, s1]` for all `t ∈ [0,1]` — no backward movement along the path,
no overshoot past the destination cell.

### 7. Roundabout smooth entry/exit path geometry

**File**: `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometryBuilder.kt`

#### Problem

`roundaboutArc()` generates a pure circular arc from `armAngle(fromNode.direction)` to
`armAngle(toNode.direction)` on the ring. The ring entry point is
`(cx + R·cos(armAngle), cy + R·sin(armAngle))`. The adjacent road edge endpoint is
`entryExitPoints(tilePos, travelIn).first`. These two points do not coincide:

- Road exit for S arm (travel N): `(cx + LANE_OFFSET_TILES, cy + 0.5)` heading N (−π/2)
- Ring snap for S arm: `(cx, cy + ROUNDABOUT_RING_RADIUS)` = `(cx, cy + 0.30)` heading E (0)

Gap = 0.224 tiles; heading discontinuity = π/2. The result is a visible position jump and a
sudden spin to ring-tangent direction when the vehicle crosses the road–roundabout boundary.

#### Fix: three-segment path

Replace `roundaboutArc()` with a path built from three segments concatenated into one
`LaneGeometry`. Progressions are computed globally by normalising cumulative arc lengths.

```
road exit ──[entry connector, right turn]── ring entry ──[ring arc, left turn]── ring exit ──[exit connector, right turn]── road entry
```

**"Right turn"** at entry/exit: the connector curves clockwise (right-hand drive). With the
45° ring offset the heading change in each connector is ~π/4 rather than π/2, giving a
gentler curve. The remaining π/4 heading change is absorbed by the ring arc at each end.

**"Left turn"** on ring: the ring is counterclockwise; the Hermite tangents at both ring endpoints
already align with the CCW ring tangent, so the arc continues leftward by construction.

---

#### Key geometry points

**Road boundary points** — guaranteed to match the adjacent road edge endpoint exactly (same
function, same `LANE_OFFSET_TILES` constant):

```
travelIn  = fromNode.direction.opposite()
travelOut = toNode.direction
P_road_entry   = entryExitPoints(tilePos, travelIn).first
h_road_entry   = directionHeading(travelIn)
P_road_exit    = entryExitPoints(tilePos, travelOut).second
h_road_exit    = directionHeading(travelOut)
```

**Ring tangent points** — snapped to arm angle and then offset by 45° (π/4) along the ring to
prevent S-curve artifacts in the connectors. Without the offset, the Hermite connector must
turn 90° (from road heading to CCW ring heading) in a very short distance, which causes it
to swing outward through the inner lane before correcting — a visible S-curve. Advancing the
entry point and retreating the exit point by 45° reduces each connector's heading change to
~45°, distributing the turn more gently. The ring arc absorbs the extra 45° at each end.

```kotlin
val aEntry = armAngle(fromNode.direction)
val aExit  = armAngle(toNode.direction)

// Advance entry 45° CCW (subtract; CCW is negative sweep) and retreat exit 45°.
val snapOffset = (PI / 4.0).toFloat()
val adjustedAEntry = aEntry - snapOffset
val adjustedAExit  = aExit  + snapOffset

val pRingEntry = TileF(center.x + R * cos(adjustedAEntry), center.y + R * sin(adjustedAEntry))
val hRingEntry = normaliseAngle(adjustedAEntry - PI / 2)   // CCW tangent at adjusted entry

val pRingExit  = TileF(center.x + R * cos(adjustedAExit),  center.y + R * sin(adjustedAExit))
val hRingExit  = normaliseAngle(adjustedAExit  - PI / 2)   // CCW tangent at adjusted exit
```

---

#### Segment 1 — entry connector (2D Hermite, right turn)

Start: `(pRoadEntry, hRoadEntry)`. End: `(pRingEntry, hRingEntry)`.

Control tangent scale: `s = distance(pRoadEntry, pRingEntry) * 0.6`
(empirically chosen; `1/3` produces too tight a curve when the connector spans ~0.22 tiles)

```kotlin
val m0 = TileF(s * cos(hRoadEntry), s * sin(hRoadEntry))
val m1 = TileF(s * cos(hRingEntry), s * sin(hRingEntry))
```

Position at parameter `u ∈ [0, 1]`:
```
x(u) = h00·P0.x + h10·m0.x + h01·P1.x + h11·m1.x
y(u) = h00·P0.y + h10·m0.y + h01·P1.y + h11·m1.y

h00 = 2u³ − 3u² + 1
h10 = u³ − 2u² + u
h01 = −2u³ + 3u²
h11 = u³ − u²
```

Heading at each sample: `atan2(y'(u), x'(u))` from the curve tangent derivatives.

Sample count: `ARC_SAMPLES_PER_QUARTER / 2` (= 6). Keeps connector cost proportional to ring.

#### Segment 2 — ring arc (CCW circular arc, left turn)

Counterclockwise sweep from `adjustedAEntry` to `adjustedAExit` using `counterClockwiseSweep`.
The ring arc therefore covers the full angular span between the two adjusted snap points,
including the extra 45° absorbed from each connector. Sample count: `ARC_SAMPLES_PER_QUARTER * 2`.

#### Segment 3 — exit connector (2D Hermite, right turn)

Start: `(pRingExit, hRingExit)`. End: `(pRoadExit, hRoadExit)`.

Same Hermite formula as segment 1 (`tangentScale = 0.6`) with `P0 = pRingExit`, `P1 = pRoadExit`.

---

#### Global progression normalisation

Compute approximate arc length of each segment by summing consecutive Euclidean distances
between samples. Normalise all progressions to [0, 1] across the combined point list:

```
arc_e  = sum of distances between entry connector samples
arc_r  = sum of distances between ring arc samples
arc_x  = sum of distances between exit connector samples
total  = arc_e + arc_r + arc_x

progression of connector entry sample i  : cumulative_e_i / total
progression of ring arc sample j         : (arc_e + cumulative_r_j) / total
progression of exit connector sample k   : (arc_e + arc_r + cumulative_x_k) / total
```

Apply `dedupeAndClamp` as usual to fix boundary values and remove duplicates.

---

#### Continuity guarantees

- **C0 entry**: `P_road_entry` = `entryExitPoints(tilePos, travelIn).first` = last point of
  the approach road's `LaneGeometry`. Position matches to float precision.
- **C1 entry**: Hermite tangent at `P_road_entry` = `(cos(h_road_entry), sin(h_road_entry))`
  = heading of road edge endpoint. Heading matches to float precision.
- Same guarantees hold at the exit boundary.
- **Ring continuity**: Hermite endpoint at `pRingEntry` has tangent `hRingEntry` which
  equals `adjustedAEntry − π/2`, the CCW tangent of the ring circle at that adjusted point.
  The ring arc starts with the same tangent. C1 at the connector–ring junction.

---

#### Edge cases

- **Adjacent arms** (90° turn): ring arc sweep = π/2; connectors are short (~0.22 tile each).
- **Opposite arms** (180° U-turn): ring arc sweep = π; connectors reach further into the tile.
- **Same arm** (U-turn, 0° → 360°): `counterClockwiseSweep` returns −2π; the ring arc
  wraps the full ring. Connectors connect road exit back to road entry on the same arm.
  Degenerate path that should not arise in normal routing; no special handling needed.
- **Zero-length connector** (if `ROUNDABOUT_RING_RADIUS` is enlarged so that `P_ring_entry`
  coincides with `P_road_entry`): `s = 0`, Hermite degenerates to linear; no crash.

---

### 8. Building entrance/exit arc animation

**File**: `composeApp/src/commonMain/kotlin/syncro/ui/game/VehiclePainter.kt`,
`composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleRenderConfig.kt`

#### Problem

The original departure/arrival animation kept position fixed at `frame.pos` while rotating
heading and fading alpha — the car appeared to spin in place. Subsequent attempts to add a
lateral perpendicular offset still produced wrong angles and incorrect turn direction.

#### Fix

Replace the lateral-offset approach with a proper circular arc, identical in construction to
an intersection turn tile arc. Only the last `BUILDING_ARC_VISIBLE_FRACTION` (30%) of the arc
is shown, fading in for departure and fading out for arrival. This produces the appearance of a
vehicle completing a right-hand turn out of (or into) a driveway, exactly matching the geometry
of turn tiles.

#### Arc geometry

The road endpoint is `(frame.x, frame.y, frame.heading)` as returned by `frameForSingleState`.

**Arc center**: `BUILDING_ARC_RADIUS` units toward the building side from the road endpoint.
Right-side buildings = clockwise arc (rotSign = +1); left-side = CCW (rotSign = −1).

```
perpRight(h) = (−sin h, cos h)    // unit vector perpendicular-right of heading
center = (frame.x + rotSign·R·(−sin h),  frame.y + rotSign·R·cos h)
```

For right building, heading East: center = `(frame.x, frame.y + R)` (South of road point) ✓  
For left building, heading East: center = `(frame.x, frame.y − R)` (North of road point) ✓

**Full 90° sweep**: clockwise for right buildings, CCW for left:
```
sweep = rotSign * PI/2
endAngle = atan2(frame.y − cy, frame.x − cx)
startAngle = endAngle − sweep
```

Verification (right building, heading East):
- endAngle = atan2(−R, 0) = −PI/2; startAngle = −PI
- At u=0: position = (frame.x − R, frame.y + R), heading = North (vehicle exits building heading toward road) ✓
- At u=1: position = (frame.x, frame.y), heading = East (road heading) ✓

**Visible portion**: only the last `BUILDING_ARC_VISIBLE_FRACTION` (= 0.3) of the arc is shown.

```kotlin
val uStart = 1f - BUILDING_ARC_VISIBLE_FRACTION   // = 0.7
// Departure (arrival=false): t=0 → u=0.7 (alpha=0), t=1 → u=1.0 (road position, alpha=1)
// Arrival   (arrival=true):  t=0 → u=1.0 (road position, alpha=1), t=1 → u=1.3 (alpha=0)
// Arrival uses u>1, continuing the arc FORWARD past the road endpoint into the building.
// (u<1 would reverse the vehicle back along the arc — wrong direction.)
val u = if (!arrival) uStart + BUILDING_ARC_VISIBLE_FRACTION * t
        else          1f + BUILDING_ARC_VISIBLE_FRACTION * t

val arcAngle = startAngle + sweep * u
InterpolatedFrame(
    x       = cx + R * cos(arcAngle),
    y       = cy + R * sin(arcAngle),
    heading = arcAngle + rotSign * PI/2,   // arc tangent direction
)
```

Alpha is still `t` (departure) / `1−t` (arrival), applied outside `buildingAnimFrame`.

**New constants** in `VehicleRenderConfig`:

```kotlin
const val BUILDING_ARC_RADIUS = 0.5f              // matches intersection turn-tile arc feel
const val BUILDING_ARC_VISIBLE_FRACTION = 0.3f    // show last 30% of 90° arc (27°)
```

No changes to data structures; `frame` is still `frameForSingleState(state, topology, geometry)`.

---

## Research

### Why `crossEdgeHermite` fails for multi-edge traversal

`crossEdgeHermite` computes `tCross = remainingCellsOnE1 / tickVelocity` and uses E1's geometry
for `t ∈ [0, tCross]` and E2's geometry for `t ∈ [tCross, 1]`. It implicitly assumes the vehicle
is on exactly two edges — its `prevEdge` and `nextEdge`.

At `vMax=5`, `cellsInternalStraight=3`:
- Vehicle at cell 2 of a road edge (cellsRoadStraight=3): 1 remaining cell on E1.
- Moves 5 cells total: 1 cell to exit E1, 3 cells to cross the internal path E2 (3 cells), 1 cell
  into the next road edge E3.
- `next.position.edgeId = E3`, not E2. `crossEdgeHermite` receives `geomFrom=E1, geomTo=E3`,
  computes `tCross = 1/5 = 0.2`, and for `t > 0.2` interpolates from the start of E3 to cell 1
  of E3 — completely skipping E2's geometry. The vehicle appears to teleport through the
  intersection.

With the 1D arc-length approach: `s_prev = arcLengthAt(E1-routeIdx, cell=2)`,
`s_next = arcLengthAt(E3-routeIdx, cell=1)`. The Hermite interpolates between these two scalars.
At `t=0.2`, `s(0.2)` might fall inside E2's arc-length range; `pathLookup` binary-searches
`edgeStartArcLengths`, finds E2, and correctly places the vehicle on E2's geometry. No special
casing, no assumption about edge count.

### Geometry correctness proof for offset-invariant arc centres

(Unchanged from previous spec version — see below.)

For a right-turn internal path (entry from N arm, exit to E arm) on a tile at column `c`, row `r`:
- Entry with offset `ε`: `(c + 0.5 − ε, r)`
- Exit with offset `ε`: `(c + 1, r + 0.5 + ε)`
- Arc centre (NE corner): `(c + 1, r)`

Distance corner→entry: `√((0.5+ε)²) = 0.5 + ε`
Distance corner→exit:  `√((0.5+ε)²) = 0.5 + ε`

Equidistant for any `ε`. The same analysis holds for all four turn combinations and left turns.

### Why `offset=0` was used originally

Decision 5 in `specs/005-ns-vehicle-movement/research.md` stated `offset=0` was required "so
that a single circular-arc center exists for right/left turns." This was a conservative assumption
disproved by the symmetry argument above.

### Binary search pointer hint (not implemented — future optimisation)

Within a single tick, `s(t)` is monotone increasing. Between ticks, `s_prev` at tick N+1 equals
`s_next` at tick N. A pointer hint caching the last found `edgeIdx` would reduce binary search
from O(log n) to O(1) amortised for consecutive frames of the same vehicle. At 20 route edges,
binary search costs 4–5 comparisons; the hint saves 3–4. For 50 000 vehicles at 60 FPS this is
measurable (~9M saved comparisons/sec) but trivial compared to draw-call overhead at that vehicle
count. Not implemented in this branch; add a `// TODO: add hint cache if edge-lookup appears
in profiling` comment at the binary search site.

### `VELOCITY_TO_TANGENT_SCALE` role in the new design

`VELOCITY_TO_TANGENT_SCALE` now scales the 1D Hermite tangent magnitude:
`m = velocity * arcLengthPerCell * VELOCITY_TO_TANGENT_SCALE`

The Fritsch–Carlson clamp ensures no overshoot regardless of scale, so the scale is purely a
visual smoothness knob: scale < 1 produces a more "ease-in/ease-out" feel; scale = 1 is
physically correct (apparent speed at tick boundaries equals actual NS velocity); scale > 1
is disallowed by the clamp (clamped to the monotone limit). Start with `1.0f` and validate
visually.

### Intersection stutter root cause and fix

After §6 was implemented, vehicles stuttered for exactly 2 consecutive ticks on every intersection crossing. Root cause:

`VehicleMovementEngineImpl.applyMove` drops consumed edges with:
```kotlin
moving.remainingRoute.dropWhile { it != intent.targetPos.edgeId }
```
So `remainingRoute` always starts with the current edge. When a vehicle crosses from E_road into E_internal, the next snapshot has `remainingRoute = [E_internal, E_road_next]`. The path cache was built from `remainingRoute`, so `routeSignature = [E_internal, E_road_next]`. In `drawVehicle`, `prevState.position.edgeId = E_road` → `indexOf(E_road)` in `[E_internal, E_road_next]` = -1 → fallback to `frameForSingleState(next)` — vehicle teleports to next tick's position for the entire tick. Two edge transitions per intersection (enter + exit) = 2 stuttery ticks.

**Fix**: `VehicleState.Moving` gained `wholeRoute: List<EdgeId>` upstream. `routeSignature` is now set to `moving.wholeRoute` (the full planned route from scheduling). `prevState.position.edgeId` is always in `routeSignature` during normal driving, so `prevIdx != -1` and `arcLengthHermite` runs correctly across all edge transitions.

**Rejected intermediate approach**: a suffix-check `isCurrent(remainingRoute)` (O(n) per tick) was implemented and then discarded when `wholeRoute` was introduced upstream.

### Stopped-queue spacing — deferred NS variant

Red-light queues appear visually over-dense because the standard NS braking step allows
`gap = 0` (bumper-to-bumper packing). Flowing traffic is not the problem — vehicles in motion
naturally space out. The fix is to use `gap − 1` (clamped to 0) as the effective gap in the
braking step regardless of velocity, so queued vehicles settle at 1 free cell between them.
This is a domain change (maximum road density halves) and is **out of scope for this branch**.
It should be implemented in a dedicated `[domain]` branch.

---

## Test Specifications

All tests live in `composeApp/src/commonTest/kotlin/syncro/ui/game/` unless noted.

### `LaneGeometryTest.kt`

**Binary search equivalence**: for a sample `LaneGeometry` with 13 points, assert that
`interpolate(p)` returns the same result before and after the binary-search refactor, for
`p ∈ {0f, 0.1f, 0.5f, 0.9f, 1f}`.

**Road-to-intersection endpoint continuity**: after the offset fix, the last `PathPoint` of
a road-lane edge must coincide with the first `PathPoint` of the connected intersection
internal-path edge (position within `1e-3f` tiles, heading within `1e-3f` radians).

Required scenario: straight approach road → IntersectionX → straight departure road.
Assert `roadEdge.interpolate(1f)` matches `internalPathEdge.interpolate(0f)`.

### `VehicleRenderedPathTest.kt`

**T031 Arc-length monotonicity**: for a route with 3 edges [E1, E2, E3], assert
`arcLengthAt(0, 0) < arcLengthAt(0, cellCount-1) < arcLengthAt(1, 0) < ... < arcLengthAt(2, cellCount-1)`.

**T032 Edge index binary search**: `edgeIndexAt(edgeStartArcLengths[i] + epsilon) == i` for each i;
`edgeIndexAt(totalArcLength - epsilon) == routeSize - 1`.

**T033 Multi-edge arc-length**: for a straight road → intersection internal → straight road route,
verify `arcLengthAt(1, 0)` equals the arc length of E1 (first road edge's `tileLength`).

**T034 Cache invalidates on `wholeRoute` reference change**: spawn vehicle with `wholeRoute = W`.
Advance across E1 → E2 → E3 (each tick `remainingRoute` shrinks, `wholeRoute` reference unchanged)
— path reused (reference equality holds). Simulate reroute by assigning new `wholeRoute` reference
— path rebuilt.

### §7 — Roundabout geometry (`LaneGeometryTest.kt`)

**T039 Entry C0 continuity**: for each of the four approach arms (N/S/E/W), build a
roundabout `LaneGeometry`. Assert that `roundaboutEdge.interpolate(0f)` position matches
`entryExitPoints(tilePos, travelIn).first` within 1e-3 tiles.

**T040 Entry C1 continuity**: assert that the heading at `interpolate(0f)` matches
`directionHeading(travelIn)` within 1e-3 radians.

**T041 Exit C0 continuity**: assert that `roundaboutEdge.interpolate(1f)` position matches
`entryExitPoints(tilePos, travelOut).second` within 1e-3 tiles.

**T042 Exit C1 continuity**: assert heading at `interpolate(1f)` matches
`directionHeading(travelOut)` within 1e-3 radians.

**T043 Ring monotone heading**: for the N-entry → E-exit case, sample the roundabout geometry
at 20 evenly spaced progression values spanning the ring segment (approximately
`arc_e/total` to `(arc_e + arc_r)/total`). Assert headings decrease monotonically
(counterclockwise = decreasing angle), with each successive heading ≤ previous.

### §8 — Building arc animation (`VehiclePainterTest.kt`)

**T044 Departure ends at road position**: `buildingAnimFrame(frame, rotSign=+1f, t=1f, arrival=false)`:
assert returned position == `frame.pos` and heading == `frame.heading` (within 1e-4).

**T045 Departure starts off road position**: same, `t=0f`. Assert position ≠ `frame.pos`
(vehicle is 30% before road endpoint on the arc). Distance from `frame.pos` ≈
`2 * R * sin(0.3 * PI/4)` (chord of 27° arc at radius R).

**T046 Arrival starts at road position**: `buildingAnimFrame(frame, rotSign=+1f, t=0f, arrival=true)`:
assert returned position == `frame.pos` and heading == `frame.heading` (within 1e-4).

**T047 Arrival ends past road position**: same, `t=1f`. Assert position ≠ `frame.pos` and that
it is further along the arc (past the road endpoint), not behind it — verify the vehicle has
moved forward into the building side (for heading=0 East, right building: x increases, y increases).

**T048 Arc center on building side**: for heading=0 (East), RIGHT building (rotSign=+1),
assert arc center = `(frame.x, frame.y + BUILDING_ARC_RADIUS)` (South of road point, within 1e-4).
For LEFT building (rotSign=−1), assert center = `(frame.x, frame.y − BUILDING_ARC_RADIUS)` (North).

**T049 Heading at t=0 departure toward road**: for heading=0 (East), RIGHT building, `t=0f`:
returned heading is in `(−PI/2, 0)` — the vehicle faces between North and East, approaching the
road from the building side.

### `VehiclePainterTest.kt`

**v=0 anti-overshoot guard**: `arcLengthHermite` with `prev.velocity=0, next.velocity=0,
prevCell=C, nextCell=C` returns the same position at all `t ∈ {0f, 0.5f, 1f}`.

**Velocity-0 departure ease-in**: `arcLengthHermite` with `prev.velocity=0, next.velocity=1`:
- `t=0` returns position at `sN` (not `sNext`)
- `t=1` returns position at `sNext`
- `t=0.5` returns position strictly between `sN` and `sNext` (no overshoot)

**Multi-edge interpolation correctness**: construct a route [E1(3 cells), E2(3 cells), E3(3 cells)]
with known arc lengths. Set `prevCell=2` on E1, velocity=5, `nextCell=1` on E3 (crosses E1 and
E2 entirely in one tick). Assert:
- `t=0` → position on E1 at cell 2
- `t=0.2` → position inside E2 (not on E1 or E3)
- `t=1` → position on E3 at cell 1
- Arc-length `s(t)` is monotone for all `t ∈ [0, 1]`

**Monotone clamp**: `fritschCarlsonClamp` with `m0=10, m1=10, secant=1` returns both tangents
scaled to produce a sum ≤ 3 × secant. Assert `s(t) ∈ [s0, s1]` for `t ∈ {0f, 0.25f, 0.5f, 0.75f, 1f}`.

---

## Edge Cases

- **Vehicle parked at exactly the route start** (cell=0 of first edge): `arcLengthAt(0, 0) = 0.5 * arcLengthPerCell[0]`. Path lookup returns the first edge's geometry at `prog ≈ 0.5 / cellCount`.
- **Route with a single edge** (vehicle spawns within one edge of its destination): `edgeStartArcLengths = [0f, edgeArcLength]`. `edgeIndexAt` always returns 0. Full path behaves like `sameEdgeHermite` in the old design.
- **`arcLengthPerCell = 0`** (degenerate zero-length edge, should not occur given topology invariants): guard with `if (arcLengthPerCell[i] <= 0f) use 0.5f` to avoid divide-by-zero.
- **`VehicleRenderedPath` stale during reroute**: the `update()` call blocks and replaces the entry before the next frame is drawn. The `null` path fallback in `drawVehicle` is not exercised during reroutes.
- **`t_cross` at 0 or 1** (old concern): no longer relevant — the 1D formulation has no `tCross`.
- **Roundabout internal paths**: §7 redesigns the `roundaboutArc()` geometry to include entry/exit connectors. The arc-length path in `VehicleRenderedPath` continues to work unchanged — it sums `laneGeometry.tileLength` per edge; the longer three-segment geometry simply increases the roundabout edge's `tileLength` proportionally, which is correct.

---

## Out of Scope

- **Stopped-queue spacing NS variant**: the visual problem is stopped vehicles in red-light queues
  appearing bumper-to-bumper with no gaps. Flowing traffic is fine. The fix is a NS variant where
  the braking step uses `gap − 1` as the effective gap (clamped to 0), applying even when
  velocity = 0, so queued vehicles maintain one free cell between them at equilibrium. This halves
  maximum road density from 1 vehicle/cell to 1 vehicle/2 cells. Domain change; separate
  `[domain]` branch.
- **`ticksPerInGameDay` departure probability rebalancing**: the NS tick rate and per-phase
  departure params need co-tuning after the 1260→480 change. Deferred to a balance branch.
- **`LaneGeometry.points` as primitive `FloatArray`s**: micro-optimisation for cache locality
  during binary search; deferred.
- **Path highlight rendering**: precomputed `VehicleRenderedPath` already contains all data needed
  to draw a route highlight line (iterate `routeSignature` edges from current arc-length to end,
  draw `laneGeometry` sample points). No data structure changes required when this feature is added.

---

## Assumptions

- `LANE_OFFSET_TILES = 1f / 10f`. Geometry proofs above use this constant.
- `ARC_SAMPLES_PER_QUARTER = 12` is sufficient; not changed in this branch.
- `VELOCITY_TO_TANGENT_SCALE = 1.0f` is the starting value; validated visually and left at `1.0f`
  unless overshoot or sluggishness is observed. The Fritsch–Carlson clamp prevents overshoot at
  any scale value, so visual validation only needs to check for smoothness, not correctness.
- The desktop app (`./gradlew :composeApp:run`) is the primary target for visual validation.
  Android performance is validated qualitatively by scrolling the city with 20 000+ vehicles.

---

## Files Changed

| File | Change | Status |
|---|---|---|
| `domain/src/commonMain/kotlin/syncro/domain/simulation/BalanceConfig.kt` | `ticksPerInGameDay`: 1260 → 480 | ✅ |
| `domain/src/commonMain/kotlin/syncro/domain/vehicle/VehicleState.kt` | Add `wholeRoute: List<EdgeId>` to `Moving`; set once at schedule, propagated by reference | ✅ |
| `domain/src/commonMain/kotlin/syncro/domain/simulation/VehicleMovementEngineImpl.kt` | `applyMove`: pass `wholeRoute = moving.wholeRoute` | ✅ |
| `app/src/commonMain/kotlin/syncro/app/game/GameLoop.kt` | `NORMAL_TICKS_PER_SEC`: 3 → 2 | ✅ |
| `app/src/commonMain/kotlin/syncro/app/game/SimulationEngineImpl.kt` | Spawn: set `wholeRoute = decision.route` (same reference as `remainingRoute`) | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometry.kt` | `interpolate()`: replace `indexOfFirst` with binary search | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometryBuilder.kt` | `internalPathGeometry`: offset fix already present (commit `e52626f`) | ✅ no-op |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleRenderedPath.kt` | New file: data class + `arcLengthAt` + `edgeIndexAt`; `routeSignature` = `wholeRoute` ref | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/VehiclePathCache.kt` | New file: async cache; invalidation via `routeSignature === wholeRoute` (O(1)) | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleLayer.kt` | Wire `VehiclePathCache` via `LaunchedEffect` + `withContext(Default)`; pass `renderedPath` | ✅ |
| `composeApp/src/commonTest/kotlin/syncro/ui/game/LaneGeometryTest.kt` | T029 binary search correctness + T030 road-to-intersection continuity | ✅ |
| `composeApp/src/commonTest/kotlin/syncro/ui/game/VehicleRenderedPathTest.kt` | New file: T031–T033 arc-length correctness; T034 `wholeRoute` reference invalidation | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/VehiclePainter.kt` | Replace `sameEdgeHermite`/`crossEdgeHermite` with `arcLengthHermite`; add `renderedPath` param | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleRenderConfig.kt` | Retain `VELOCITY_TO_TANGENT_SCALE`; no unused constants | ✅ no-op |
| `composeApp/src/commonTest/kotlin/syncro/ui/game/VehiclePainterTest.kt` | New file: T035 v=0 guard + T036 ease-in + T037 multi-edge interpolation + T038 monotone clamp | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometryBuilder.kt` | `roundaboutArc()`: three-segment Hermite-connector + ring arc + Hermite-connector path | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleRenderConfig.kt` | Add `BUILDING_ARC_RADIUS = 0.5f`, `BUILDING_ARC_VISIBLE_FRACTION = 0.3f` | ✅ |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/VehiclePainter.kt` | `buildingAnimFrame()`: circular arc geometry; last 30% of 90° turn with fade | ✅ |
| `composeApp/src/commonTest/kotlin/syncro/ui/game/LaneGeometryTest.kt` | Add T039–T043 roundabout continuity + heading monotone tests | ✅ |
| `composeApp/src/commonTest/kotlin/syncro/ui/game/VehiclePainterTest.kt` | Add T044–T049 building lateral offset + heading-direction tests | ✅ |
