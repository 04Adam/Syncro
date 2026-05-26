# Feature Spec: Vehicle Movement Rendering Improvements

**Branch**: `feat/vehicle-movement-rendering`
**Created**: 2026-05-26
**Status**: Draft
**Scope**: Rendering-only smoothness improvements — `composeApp/` (primary) and `app/` (minor).
No domain-layer changes.

## Context

The NS model simulation and the full vehicle rendering pipeline were implemented in branch
`005-ns-vehicle-movement` (merged via PR #7). All tasks T001–T043 are complete.

Three polish items from Phase 8 of that branch remain open and are the focus of this spec:

- **T047**: Tune `VehicleRenderConfig.VELOCITY_TO_TANGENT_SCALE` from placeholder `1.0f`
- **Geometry gap at road-to-intersection boundaries**: `LaneGeometryBuilder` uses `offset=0f`
  for intersection internal paths but `offset=LANE_OFFSET_TILES` for road lanes. This produces
  a small but visible position jump whenever a vehicle crosses a topology node.
- **v=0 Hermite degenerate behaviour**: Both the departure animation starting point and the
  case where a vehicle was blocked and then resumes produce a Hermite tangent magnitude of 0.
  The resulting curve (smooth-step from p0 to p1 with zero-speed departure) is physically
  correct but its visual impact under the current VELOCITY_TO_TANGENT_SCALE needs validation.

---

## Delta: What Changes

All changes are confined to `composeApp/src/commonMain/kotlin/syncro/ui/game/` unless noted.

### 1. Road-to-intersection lane geometry continuity (`LaneGeometryBuilder.kt`)

`internalPathGeometry` currently calls `entryExitPoints(tilePos, ..., offset = 0f)`.
Road-lane geometry calls the same function with `offset = LANE_OFFSET_TILES`.
When a vehicle crosses from a road edge to an intersection internal-path edge (or vice versa),
the last `PathPoint` of the road lane and the first `PathPoint` of the internal path are at
different tile-grid positions, producing a visible positional discontinuity.

**Fix**: Change `internalPathGeometry` to call `entryExitPoints` with `offset = LANE_OFFSET_TILES`
for both the entry and exit points of intersection internal paths (straight-through and
right/left-turn arcs). The arc geometry remains correct at this offset because the corner
used as the arc centre (`intersectionTurnArcCorner`) is equidistant from the offset entry and
offset exit points by symmetry — the proof is in the Research section below.

For roundabouts the discrepancy is structurally different (the ring radius is an independent
constant, not derived from the lane offset) and is **deferred** to a follow-up spec.

**Scope**: `LaneGeometryBuilder.internalPathGeometry` only. The road-lane geometry path,
the `LANE_OFFSET_TILES` constant, and `entryExitPoints` itself are unchanged.

### 2. Hermite tangent scale tuning (`VehicleRenderConfig.kt`)

`VELOCITY_TO_TANGENT_SCALE` is currently `1.0f` — a placeholder value documented in the
original spec as "to be determined." The correct value is the one that makes apparent vehicle
speed look continuous and natural at `vMax = 5` cells/tick at `7` ticks/second.

The Hermite tangent at `t=0` is computed as:
```
m0 = prevVelocity * tileLength / cellCount * VELOCITY_TO_TANGENT_SCALE
```
With scale `1.0f`, a vehicle at max speed moves `5 * tileLength / cellCount` tile-units/tick
as its Hermite tangent magnitude. For straight tiles: `tileLength ≈ 1`, `cellCount = 3` →
tangent ≈ `1.67` tile-units/tick. This is the physically correct value and is a reasonable
starting point; however, the visual appearance depends on whether the Hermite curve overshoots
between cells at this scale.

This constant **must be set via visual observation on the desktop app**. The spec mandates
the value be chosen so that: (a) no visible overshoot occurs between consecutive positions
at any velocity in `[1, vMax]`; (b) the apparent speed at `t=0` and `t=1` is visually
continuous at a tick boundary (no speed jump when the snapshot pair rolls over).

Overshoot condition: at the midpoint `t=0.5`, the interpolated x/y position must remain
between the two endpoint positions along the lane direction. Formally, for a same-edge
straight-lane case, `x(0.5) ∈ [min(p0.x, p1.x), max(p0.x, p1.x)]`.

A scale above `1.0f` increases overshoot; below `1.0f` reduces it. The value must satisfy
the no-overshoot constraint for all integer velocities in `[1, 5]`. The theoretical
no-overshoot upper bound for a same-edge Hermite with equal tangent magnitudes is `m ≤ 1.5 *
|p1 - p0|`, giving an upper bound on scale that can be verified analytically once the lane
geometry is fixed by change 1 above.

### 3. v=0 Hermite edge case documentation and test (`VehiclePainter.kt`)

When `prevVelocity = 0` (vehicle was blocked at tick N-1) and `nextVelocity > 0` (vehicle
starts moving at tick N), the Hermite tangent at `t=0` is `0`. The resulting cubic eases
from p0 with zero initial speed, reaching p1 at the configured `nextVelocity` tangent. This
is the physically correct behaviour.

No code change is required. A targeted unit test must confirm that:
- `sameEdgeHermite(prevVelocity=0, nextVelocity=1, prevCell=C, nextCell=C+1)` returns
  `p0` at `t=0`, `p1` at `t=1`, and an interpolated frame between `p0` and `p1` at `t=0.5`
  that is strictly between the two (no overshoot, smooth ease-in).
- The returned heading at `t=0` equals the lane heading at `p0` (tangent vector for zero-speed
  case falls back to `lerpAngle(h0, h1, 0) = h0` via the existing `atan2` guard in
  `hermitePoint`).

---

## Research

### Geometry correctness proof for offset-invariant arc centres (intersection turns)

For a right-turn internal path (entry from N arm, exit to E arm) on a tile at column `c`,
row `r`:

- Entry point with lane offset `ε` (travel south, right-hand lane is west of centre):
  `entry = (c + 0.5 − ε, r)`
- Exit point with lane offset `ε` (exit heading east, right-hand lane is south of centre):
  `exit = (c + 1, r + 0.5 + ε)`
- Arc centre (NE corner): `corner = (c + 1, r)`

Distance from corner to entry:
`√((c+1 − (c+0.5−ε))² + (r−r)²) = √((0.5+ε)²) = 0.5 + ε`

Distance from corner to exit:
`√((c+1 − (c+1))² + (r − (r+0.5+ε))²) = √((0.5+ε)²) = 0.5 + ε`

Both distances equal `0.5 + ε` regardless of `ε`. The arc centre is equidistant from entry
and exit for **any** lane offset, so the 90° circular arc remains well-defined. The same
analysis applies by symmetry to all four turn combinations and to left-turn internal paths.

### Why offset=0 was used in the original implementation

The original spec research (Decision 5 in `specs/005-ns-vehicle-movement/research.md`)
stated that `offset=0` was required "so that a single circular-arc center exists for
right/left turns." This was a conservative assumption that has since been disproved by the
symmetry argument above. The visual discontinuity at road–intersection boundaries was
accepted as "intentional" without verifying whether offset consistency was achievable.

### Roundabout ring gap (deferred)

For roundabouts, the approach road's exit point (at `LANE_OFFSET_TILES` from centre) and
the roundabout ring's entry point (at radius `ROUNDABOUT_RING_RADIUS` from tile centre, snapped
to arm angle) lie at structurally different positions. Fixing this requires either
repositioning the ring entry based on the lane-exit coordinates or interpolating a short
joining curve. This is a larger change with its own geometry considerations and is deferred.

---

## Test Specifications

All tests live in `composeApp/src/commonTest/kotlin/syncro/ui/game/`.

### Road-to-intersection endpoint continuity (`LaneGeometryTest.kt`)

After the offset fix, the last `PathPoint` of a road-lane edge must coincide with the first
`PathPoint` of the connected intersection internal-path edge (position within `1e-3f` tiles,
heading within `1e-3f` radians).

Required scenario: straight approach road → IntersectionX → straight departure road.
Assert that `roadEdge.interpolate(1f)` matches `internalPathEdge.interpolate(0f)` in
position and heading, and that `internalPathEdge.interpolate(1f)` matches the departure
`roadEdge.interpolate(0f)`.

### Hermite overshoot (`VehiclePainterTest.kt`)

For all integer velocities `v ∈ [1, 5]` and the final value of `VELOCITY_TO_TANGENT_SCALE`,
assert that `sameEdgeHermite` on a straight-lane edge produces `x(0.5)` that lies strictly
between `x(0)` and `x(1)` (no overshoot along lane direction).

### v=0 ease-in (`VehiclePainterTest.kt`)

Assert `sameEdgeHermite(prevVelocity=0, nextVelocity=1, prevCell=C, nextCell=C+1)`:
- returns `p0` at `t=0` and `p1` at `t=1` (within float tolerance)
- returns a frame strictly between `p0` and `p1` at `t=0.5` (smooth ease-in, no overshoot)
- heading at `t=0` equals the lane heading at `p0`

---

## Edge Cases

- **Straight-through intersection path**: `travelIn.opposite() == travelOut`, offset applied
  to both entry and exit of the straight path. Position matches road lane endpoints. No arc
  geometry involved.
- **t_cross at or very near 0 or 1**: The existing `coerceIn(0f, 1f)` guard in `crossEdgeHermite`
  handles degenerate tick velocities. The offset fix does not affect this logic.
- **Vehicle at cell 0 of an internal path**: `cell=0` on an intersection internal-path edge.
  After the offset fix, cell 0 starts at the corrected offset position, matching the road
  edge's endpoint. No special handling needed.

---

## Assumptions

- `LANE_OFFSET_TILES = 1f / 10f` (changed from `1f / 14f`). All geometry correctness proofs above
  use this constant. Any change to this constant requires re-verifying the arc-center
  equidistance property.
- `ARC_SAMPLES_PER_QUARTER = 12` is sufficient; increasing it is not required for this branch.
- The desktop app at `./gradlew :composeApp:run` is the primary vehicle for visual validation
  of `VELOCITY_TO_TANGENT_SCALE`. The final value must be committed to `VehicleRenderConfig.kt`.
- Roundabout ring geometry gap is out of scope; TODO comments are not required (no committed
  code path forces the gap to be visible — roundabouts are an optional tile type).

---

## Files Changed

| File | Change |
|---|---|
| `composeApp/src/commonMain/kotlin/syncro/ui/game/LaneGeometryBuilder.kt` | `internalPathGeometry`: change `offset = 0f` → `offset = LANE_OFFSET_TILES` for entry/exit |
| `composeApp/src/commonMain/kotlin/syncro/ui/game/VehicleRenderConfig.kt` | Set `VELOCITY_TO_TANGENT_SCALE` to the tuned value (placeholder `1.0f`) |
| `composeApp/src/commonTest/kotlin/syncro/ui/game/LaneGeometryTest.kt` | Add road-to-intersection endpoint continuity test |
| `composeApp/src/commonTest/kotlin/syncro/ui/game/VehiclePainterTest.kt` | New file: overshoot test + v=0 ease-in test |
