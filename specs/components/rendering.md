# Rendering Pipeline — Component Deep Dive

## What this file is for

This file explains *why* the rendering pipeline is designed the way it is, what player-visible problems each design decision solves, and what breaks when any of the invariants are violated. Type signatures and interface contracts live in `specs/core_architecture.md`; implementation details live in the code. This file is the answer to "what is this component *for* and how does it *think*?"

---

## The Fundamental Problem: Two Clocks

The simulation runs at a fixed tick rate (currently 2 ticks/sec at normal speed). The display runs at the monitor's refresh rate — 60 Hz, 120 Hz, 144 Hz, whatever the hardware provides. These two clocks are unrelated and must stay that way: the simulation tick rate is a game-balance constant that controls how fast vehicles move and how quickly phases cycle; it must not change just because someone has a faster monitor.

The solution is snapshot interpolation. After every simulation tick, the game loop captures `prevSnapshot` (the state before the tick) and `nextSnapshot` (the state after). Every display frame, the renderer computes `α = (frameTime − lastTickTime) / tickInterval` and draws vehicles at a position that is `α` of the way between their tick-N-1 position and their tick-N position. The simulation is never touched by the renderer; the renderer is never blocked by the simulation.

This is why `RenderFrame` exists and why it carries `lastTickNs` and `tickIntervalNs` as dynamically measured wall-clock timestamps. Using a fixed constant for `tickIntervalNs` (e.g. `1_000_000_000 / 7`) would produce the correct `α` only at exactly the calibrated tick rate. Any deviation — a slow GC pause, a speed multiplier change, a hiccup — would cause vehicles to stutter or jump. Dynamic measurement is not a micro-optimisation; it is the correct design.

---

## Why the Old 2D Hermite Approach Failed

The original implementation (`sameEdgeHermite` and `crossEdgeHermite`) interpolated vehicle positions by treating each tick as a 2D Hermite curve between the previous and next (x, y) positions, with the NS velocity as the tangent magnitude. This produced four structural bugs that could not be fixed by tuning constants:

**Back-and-forth at v=0.** When a vehicle is blocked (`velocity=0` in both snapshots), `prevCell == nextCell` but the previous snapshot may have `prevVelocity > 0` from a tick ago. The Hermite curve departs with a non-zero tangent (proportional to `prevVelocity`) and must return to the same endpoint — a visible lunge-and-snap-back animation that repeats every tick while the vehicle is queued.

**Intersection skip.** `crossEdgeHermite` computed `tCross = remainingCells / velocity` and used `edgeFrom`'s geometry for `t ∈ [0, tCross]` and `edgeTo`'s geometry for `t ∈ [tCross, 1]`. This assumed the vehicle crossed exactly one edge boundary per tick. At `vMax=5` with 3-cell road edges and 3-cell intersection internal paths, a fast vehicle can exit the approach road, traverse the entire intersection internal path, and land on the next road edge — all in one tick. `crossEdgeHermite` received `geomFrom = E_road_approach, geomTo = E_road_next`, computed a wrong `tCross`, and rendered the vehicle on the second road edge without ever passing through the intersection geometry. The vehicle appeared to teleport through the intersection.

**Velocity discontinuity at junctions.** The tangent magnitude in `crossEdgeHermite` used `tilePerCell_from` for the first segment and `tilePerCell_to` for the second. When arc lengths differ between adjacent edges (turn tiles vs. straight tiles), this introduced a speed jump at the crossing point. Players experienced this as a visible jerk each time a vehicle entered or left an intersection.

**Android O(n) lag.** `LaneGeometry.interpolate()` used `indexOfFirst` — a linear scan over `ARC_SAMPLES_PER_QUARTER + 1` sample points, called multiple times per vehicle per frame. With tens of thousands of vehicles, this dominated per-frame CPU time.

---

## The 1D Arc-Length Hermite Approach

The fix is conceptually simple: instead of interpolating a 2D (x, y) position, interpolate a single scalar `s` — the vehicle's arc-length position along its entire planned route. The route geometry is precomputed as a single path through all edges from spawn/reroute point to destination. The interpolated `s(t)` is then mapped back to an (x, y, heading) using that precomputed path.

The key insight is that arc length is monotonically increasing along any forward-traversed route. A vehicle can only move forward. This means:
- `s_prev ≤ s_next` always (assuming no backward movement, which the NS model guarantees).
- Multi-edge crossings are automatically handled: if `s(t)` for some `t` falls in the arc-length range of edge E2 (between E1 and E3), `pathLookup` places the vehicle on E2's geometry. No special-casing, no `tCross`.
- The v=0 case collapses to `s_prev == s_next` — a trivial guard returns the same position for all `t`.

The Fritsch–Carlson monotone clamping is what makes this robust at all velocity combinations. The cubic Hermite formula, applied naively to 1D, can overshoot: if the tangent magnitudes are large relative to the chord (`s_next − s_prev`), the curve rises above `s_next` before returning, meaning the vehicle appears to briefly advance past its tick-N position and then snap back. The Fritsch–Carlson clamp ensures the interpolated `s(t)` stays within `[s_prev, s_next]` by scaling down tangents whenever their sum exceeds 3× the secant. With the clamp in place, `VELOCITY_TO_TANGENT_SCALE` is purely a visual smoothness knob — values below 1 produce a more "ease-in/ease-out" feel; value 1 is physically accurate.

`LaneGeometry.interpolate()` now uses binary search over the sorted `points` array instead of `indexOfFirst`. The arc-length lookup within `pathLookup` also uses binary search over `edgeStartArcLengths`. At 12 sample points per quarter arc, the average saving per lookup is 4 comparisons. At 50,000 vehicles × 60 FPS × 2 lookups per frame, this prevents ~24 million unnecessary comparisons per second.

---

## VehicleRenderedPath and VehiclePathCache

`VehicleRenderedPath` is a precomputed index into a vehicle's whole planned route. It holds:
- `routeSignature`: the same `List<EdgeId>` reference as `VehicleState.Moving.wholeRoute`. Used for O(1) staleness detection.
- `edgeStartArcLengths`: a prefix-sum array of cumulative arc lengths at the start of each route edge. Enables O(log n) lookup of which edge contains arc-length position `s`.
- `arcLengthPerCell`: the arc length per NS cell for each edge (`edgeArcLength / cellCount`). Converts an NS cell position to an arc-length position.

`VehiclePathCache` holds a `Map<VehicleId, VehicleRenderedPath>` updated once per simulation tick from `Dispatchers.Default`. New vehicle paths are computed concurrently via `coroutineScope { async { ... } }`. When the renderer reads `paths`, it sees either an existing path (for vehicles already in motion) or `null` (for a newly spawned vehicle that hasn't been cached yet). The `null` fallback is handled by `drawVehicle` falling back to `frameForSingleState`, which places the vehicle at its tick-N position without interpolation for that one frame.

**Why `VehiclePathCache` lives in `composeApp/ui`, not `app/`.** The arc-length computation requires `LaneGeometry.tileLength`, which is derived from `LaneGeometryBuilder` — a composable-layer concern. Moving the cache to `app/` would require importing `LaneGeometry` into the app layer, violating the layer model. The cache is a rendering concern; it belongs where rendering lives.

---

## The wholeRoute / remainingRoute Distinction

This distinction is load-bearing for correctness and is easy to misunderstand.

`remainingRoute` is the vehicle's route truncated to the current edge and everything after it. The NS movement engine drops consumed edges with `dropWhile { it != targetEdgeId }` on each edge advance. So on tick N, if the vehicle is on E3, `remainingRoute = [E3, E4, ...]`.

`wholeRoute` is the full route from the moment the vehicle was scheduled or rerouted. It never changes between schedule events. At construction, `wholeRoute === remainingRoute` (same list reference).

If the route cache used `remainingRoute` as its key and built paths from it, `prevState.position.edgeId` would fall off the path on every edge transition: the previous snapshot's edge is no longer in `remainingRoute` at the next tick. The renderer would find `indexOf(prevEdge) == -1`, fall back to `frameForSingleState(nextState)`, and produce a 1-frame teleport. Two edge crossings per intersection (enter internal path, exit to road) meant exactly 2 stutter-ticks per intersection crossing — visible to players, difficult to diagnose.

The fix uses `wholeRoute` for both the cache key and path construction. `wholeRoute` covers all edges from the vehicle's spawn/reroute origin to its destination. `prevState.position.edgeId` is always in `routeSignature` during normal driving. Staleness detection is `existing.routeSignature === moving.wholeRoute` — reference equality, O(1).

**The propagation invariant**: `VehicleMovementEngineImpl.applyMove` must always propagate `wholeRoute` unchanged: `wholeRoute = moving.wholeRoute`. `SimulationEngineImpl` sets it once at spawn/reroute: `wholeRoute = decision.route`. Any deviation — accidentally re-deriving `wholeRoute` from `remainingRoute`, or constructing a new list with the same edges — breaks reference equality and causes the cache to rebuild every tick, producing O(vehicles × ticks) work and the stutter bug on every crossing.

---

## LaneGeometry Continuity at Tile Boundaries

Every road-lane `LaneGeometry` segment is offset from the tile centreline by `LANE_OFFSET_TILES` (= 1/10 of a tile width). The endpoint of a road-lane edge at the boundary of intersection tile must match the startpoint of the intersection's internal-path `LaneGeometry` exactly, or the precomputed arc-length path will have a discontinuity — the vehicle will jump at the boundary.

A key geometric fact (proved in the feature spec's Research section): offsetting the entry/exit points of a turn-tile arc by any constant `ε` along the perpendicular keeps both endpoints equidistant from the arc centre. The offset does not distort the arc. This means `internalPathGeometry` can use `offset = LANE_OFFSET_TILES` (matching road lanes) and still produce a geometrically correct arc.

The original implementation used `offset = 0` for internal paths, based on a mistaken concern that the arc centre would shift. This produced a small but visible position jump at every road–intersection tile boundary.

---

## Roundabout Three-Segment Geometry

A pure circular arc from one arm angle to another on the roundabout ring does not meet the adjacent road-lane endpoint. The road lane exits toward the tile centre from `entryExitPoints(tilePos, travelIn)`, which is at `(cx + LANE_OFFSET_TILES, cy + 0.5)` for a south approach. The ring snap point at the south arm is at `(cx, cy + R)` where `R = ROUNDABOUT_RING_RADIUS ≈ 0.30`. These points do not coincide — the gap is approximately 0.22 tiles and the heading changes by π/2 instantaneously. Players see a hard jump and a sudden spin.

The fix replaces the pure arc with a three-segment path:

```
road exit ──[entry connector]── ring entry ──[ring arc]── ring exit ──[exit connector]── road entry
```

Each connector is a 2D Hermite curve between the road endpoint and an adjusted ring snap point. The adjusted snap point is offset 45° (π/4) along the ring from the true arm angle. This reduces each connector's heading change from 90° to approximately 45°, giving a gentle right-hand turn feel. The ring arc absorbs the extra 45° at each end and continues to sweep the full angular span between the two adjusted snap points.

The 45° offset matters because the Hermite connector must turn by its full heading change over a very short distance (~0.22 tiles). Without the offset, the connector must turn 90° in that short span, which causes it to swing outward through the inner lane before correcting — a visible S-curve. With the offset, the 45° turn is smooth at the 0.6 tangent scale.

Continuity guarantees at all boundaries are by construction: the connector's start point is exactly `entryExitPoints(tilePos, travelIn).first` (same function, same constant), so C0 and C1 continuity with the road edge are guaranteed to floating-point precision. The connector endpoint is the adjusted ring snap point, and the Hermite tangent at that point matches the CCW ring tangent at the adjusted angle — C1 continuity into the ring arc.

---

## Building Entrance/Exit Animation

When a vehicle spawns from or arrives at a building, it needs an animation that explains how it got onto or off the road. The original implementation kept the vehicle at the road endpoint while rotating its heading and fading alpha — visually, the car spun in place. A subsequent attempt at lateral offset still produced wrong angles and incorrect turn direction.

The correct model is a circular arc identical in construction to a turn-tile arc. The road endpoint `(frame.x, frame.y, frame.heading)` is the arc's end point for departure and start point for arrival. The arc center lies `BUILDING_ARC_RADIUS` (= 0.5 tile) toward the building side from the road endpoint — clockwise (right) for buildings to the right of the lane, counterclockwise (left) for buildings to the left.

Only the last 30% of a full 90° arc is shown (`BUILDING_ARC_VISIBLE_FRACTION = 0.3f`), producing the appearance of a vehicle completing a driveway turn onto or off the road. The invisible 70% of the arc would place the vehicle deep inside the building footprint, which is off-screen.

For arrival, the vehicle continues forward past the road endpoint along the arc (parameter `u > 1`), not backward along the arc (`u < 1`). Backward continuation would show the vehicle reversing into the building. Forward continuation keeps the vehicle moving in its travel direction as it disappears into the building tile. Alpha fades to 0 as `u` increases past 1.

---

## What Breaks Without These Invariants

| Invariant violated | Visible symptom |
|---|---|
| `tickIntervalNs` is a constant | Vehicles stutter at any speed other than the calibrated normal; `α` is wrong at all other speeds |
| `wholeRoute` reference not preserved by `applyMove` | 2-frame teleport at every intersection crossing (once on entry, once on exit) |
| `VehiclePathCache` built from `remainingRoute` | Same as above — cache misses on every edge advance |
| `LaneGeometry` recomputed per frame | Frame budget exceeded; unacceptable jank at any vehicle count |
| `internalPathGeometry` uses `offset = 0` | Visible position jump at road–intersection tile boundaries |
| Roundabout pure arc (no connectors) | Position jump + heading spin on every roundabout entry/exit |
| Building animation uses backward arc continuation | Vehicle reverses into building (wrong direction) |
| Fritsch–Carlson clamp removed | Vehicles overshoot destination cell at high velocities; lunge-and-return artifact |

---

## Timing Calibration Rationale

`ticksPerInGameDay = 480` and `NORMAL_TICKS_PER_SEC = 2` were calibrated jointly:

- `vMax = 5`, `cellsRoadStraight = 3` → `5/3 ≈ 1.67 tiles/tick` visual speed.
- At 2 ticks/sec: `3.33 tiles/sec` — subjectively correct for a city-scale vehicle.
- One in-game day: `480 / 2 = 240 real seconds = 4 minutes`. Sufficient for meaningful rush-hour dynamics within a single session.

The previous calibration (`ticksPerInGameDay = 1260`, `NORMAL_TICKS_PER_SEC = 3`) produced vehicles that moved too fast visually, and a game day that lasted 7 minutes. The departure probability params in `BalanceConfig` were tuned for 1260 ticks/day and will need rebalancing in a follow-up branch to maintain equivalent daily traffic volume at the new tick rate.

---

## Deferred Work

- **Stopped-queue spacing NS variant**: at red lights, vehicles pack bumper-to-bumper (gap = 0) which looks too dense. The fix is a domain-level NS variant using `gap − 1` (clamped to 0) in the braking step, so queued vehicles maintain one free cell at equilibrium. This halves maximum road density and is a domain change; deferred to a separate branch.
- **Binary search hint cache**: `edgeIndexAt` could cache the last result and start binary search from there, reducing most lookups from O(log n) to O(1). At 20 route edges, binary search costs ~5 comparisons; the saving is measurable at extreme vehicle counts. Add a `// TODO: add hint cache if edge-lookup appears in profiling` comment at the binary search site.
- **`LaneGeometry.points` as primitive `FloatArray`s**: replacing the `List<PathPoint>` with parallel `FloatArray`s for `progression`, `x`, `y`, `heading` would improve cache locality during binary search. Deferred.
- **Route highlight rendering**: `VehicleRenderedPath` already carries all data needed — iterate `routeSignature` edges from the current arc-length forward, draw `laneGeometry` sample points. No new data structures required when this feature is added.
- **Departure probability rebalancing**: the 1260→480 tick change reduces per-tick departure probability need by ~38% to match original daily traffic volume. Deferred to a balance branch.
