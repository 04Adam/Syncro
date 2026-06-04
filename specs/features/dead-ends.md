# Feature Spec: Dead-End Tiles

**Branch**: `feat/dead-ends`
**Created**: 2026-06-04
**Status**: Complete — all PRs implemented, pending graduation to `core_architecture.md`
**Scope**: New `TileType` variant + topology integration + rendering wire-up + one cul-de-sac example in `HardCodedCityGenerator`. Touches `domain/` (primary) and `composeApp/` (rendering).

---

## Implementation Plan

Three sequential PRs. PR 1 is the load-bearing step; PRs 2 and 3 depend on it and can be done in either order.

```
PR 1 [domain]  ──► PR 2 [app]
                └► PR 3 [ui]
```

| PR | Layer | Title | Status |
|---|---|---|---|
| PR 1 | `[domain]` | Tile type, topology, generator | ✅ Implemented |
| PR 2 | `[app]` | Validation guards for non-controllable intersections | ✅ Implemented |
| PR 3 | `[ui]` | Dead-end visual rendering | ✅ Implemented |

### PR 1 — `[domain]` Tile type, topology, generator

**Modules touched**: `domain/` only.

**Files**:

| File | Change |
|---|---|
| `domain/.../city/TileType.kt` | Add `DeadEnd` variant; update `isIntersectionTile()`, `connectedArms()`; add `isControllableIntersection()` |
| `domain/.../city/TopologyBuilder.kt` | Exit-cell suppression for dead-end-facing edges (Phase 3+4) |
| `domain/.../city/HardCodedCityGenerator.kt` | NE cul-de-sac: `IntersectionX` at `(18,6)`, spur + `DeadEnd(E)` at `(22,6)`, buildings `b_ne1`/`b_ne2`/`b_ne3`, remove `b05`; update layout comment |

**Exact changes in `TileType.kt`**:

1. Add to the `TileType` sealed interface:
   ```kotlin
   data class DeadEnd(val closedSide: CardinalDir) : TileType
   ```

2. In `isIntersectionTile()`: add `is TileType.DeadEnd -> true` (alongside `IntersectionX`, `IntersectionT`, `Roundabout`).

3. In `connectedArms()`: add `is TileType.DeadEnd -> setOf(closedSide.opposite())`.

4. New extension function (domain defines it; app consumes it in PR 2):
   ```kotlin
   fun TileType.isControllableIntersection(): Boolean = when (this) {
       TileType.IntersectionX, is TileType.IntersectionT -> true
       else -> false
   }
   ```

**Exact changes in `TopologyBuilder.kt`** (inside `build()`, Phase 3+4, before the segment loop):

```kotlin
val isDeadEndEdge = tiles[trace.endPos] is TileType.DeadEnd
```

Then in the inner building-mapping loop, wrap the `exitMap` write:

```kotlin
if (!isDeadEndEdge) exitMap.getOrPut(bid) { mutableListOf() }.add(exitCell)
```

**Tests required before merge**: T1, T2, T3, T4, T7, T8, T9 (see Test Specifications section).

---

### PR 2 — `[app]` Validation guards for non-controllable intersections

**Modules touched**: `app/` only. Depends on PR 1 (`isControllableIntersection()` must be merged).

**Files**: the app-layer action handler (wherever `UpgradeSignalTier`, `AddAutomation`, `SetPhaseDuration`, and `DrawGreenway` preconditions are enforced).

**Change**: for each of the four actions above, add an early-return guard before the existing tier/currency checks:

```kotlin
val tileType = state.city.tiles[intersectionId.tilePos]
if (tileType?.isControllableIntersection() != true) {
    emitFeedback(UserFeedback.ValidationError("..."))
    return@handle
}
```

Apply the same guard to `DrawGreenway` for every `IntersectionId` in the provided list.

**Tests required before merge**: T5.

---

### PR 3 — `[ui]` Dead-end visual rendering

**Modules touched**: `composeApp/` only. Depends on PR 1 (the new `TileType` variant must be on the classpath). Independent of PR 2.

**Files**: `composeApp/.../ui/game/LaneGeometryBuilder.kt`.

**Change**: in `tileLaneSegment()`, add a branch for `is TileType.DeadEnd` that delegates to the same `straightTileSegment()` path used for `StraightH`/`StraightV`, selecting the axis based on `closedSide`:

```kotlin
is TileType.DeadEnd -> straightTileSegment(
    tilePos,
    if (tile.closedSide == CardinalDir.N || tile.closedSide == CardinalDir.S) Axis.Vertical
    else Axis.Horizontal
)
```

(Adjust to match the actual `straightTileSegment` signature.)

**Verification**: run `./gradlew :composeApp:run`, open the hardcoded city, and confirm that the NE cul-de-sac renders as a short horizontal road ending cleanly at `(22, 6)` with three residential buildings around it. No vehicle should appear on the dead-end tile itself.

---

## Context

A dead-end tile closes one arm of an otherwise straight road. It serves two roles in city growth:

1. **Residential cul-de-sac**: a short spur off a main road, fronted by small housing estates. Buildings on this spur are reachable as trip destinations and depart back onto the main network.
2. **Growth direction hint**: arterial road segments whose far end has not yet connected to any intersection signal to the procedural generator that the city wants to grow in that direction at the next nightly expansion.

The `ProceduralCityGenerator` (a separate branch) also relies on this tile to express corridor endpoints whose backing arm does not yet connect to a real intersection — dead-end tiles make those configurations topologically valid rather than rejected by arm-consistency validation.

---

## New Tile Type

```kotlin
data class DeadEnd(val closedSide: CardinalDir) : TileType
```

`closedSide` names the direction of the closed wall. Intuitively: a car entering this tile from a neighbouring road tile travels in the direction of `closedSide` and hits the wall. The single open arm is `closedSide.opposite()`.

The four distinct tiles and their orientation:

| Variant | Closed wall | Open arm | Visual analogy |
|---|---|---|---|
| `DeadEnd(N)` | North | South | StraightV, wall on top |
| `DeadEnd(S)` | South | North | StraightV, wall on bottom |
| `DeadEnd(E)` | East | West | StraightH, wall on right |
| `DeadEnd(W)` | West | East | StraightH, wall on left |

---

## Intersection Eligibility

Not all tiles that produce a `TopologyIntersection` are equal from the player's perspective. The table below is the authoritative rule for which features each intersection-bearing tile type supports:

| Feature | `IntersectionX` | `IntersectionT` | `Roundabout` | `DeadEnd` |
|---|:---:|:---:|:---:|:---:|
| Signal tier upgrades (`UpgradeSignalTier`) | ✓ | ✓ | ✗ | ✗ |
| Cycle length / split control (`SetPhaseDuration`) | ✓ | ✓ | ✗ | ✗ |
| Automation modules (`AddAutomation`) | ✓ | ✓ | ✗ | ✗ |
| Greenway membership (`DrawGreenway`) | ✓ | ✓ | ✗ | ✗ |

**Roundabout**: has one phase (all ring paths always green) and is never advanced by `PhaseScheduler`. Signal tier, cycle length, and automation concepts are meaningless for a roundabout — there is nothing to time or coordinate.

**DeadEnd**: has no internal paths and no phases. It is purely a topological terminus. Signal control concepts do not apply; it is never a meaningful waypoint for greenwave coordination.

The app-layer validation for `UpgradeSignalTier`, `AddAutomation`, `SetPhaseDuration`, and `DrawGreenway` must reject any `IntersectionId` that does not correspond to an `IntersectionX` or `IntersectionT` tile, emitting `UserFeedback.ValidationError`. The check belongs alongside the existing precondition guards in the action handler and can be implemented as a helper:

```kotlin
fun TileType.isControllableIntersection(): Boolean = when (this) {
    TileType.IntersectionX, is TileType.IntersectionT -> true
    else -> false
}
```

Called in the app layer as `city.tiles[intersectionId.tilePos]?.isControllableIntersection() == true`.

---

## Topology Integration

### Classification

`DeadEnd` is an **intersection-like** tile, not a road tile:

- `isIntersectionTile()` — add `is TileType.DeadEnd -> true`
- `isRoadTile()` — already returns `false` for `DeadEnd` via the existing `else` branch; no change needed
- `connectedArms()` — add `is TileType.DeadEnd -> setOf(closedSide.opposite())`

This classification ensures `traceEdge` in `TopologyBuilder` terminates cleanly when it reaches a dead-end tile: the road-tile walk loop exits (not a road tile) and the subsequent `isIntersectionTile()` guard succeeds.

### Intersection Record

`TopologyBuilder` Phase 1+2 requires no code changes. With a single-arm dead-end, the existing logic produces:

- One input node and one output node for the single open arm.
- `internalPaths = emptySet()` — the `fromArm == toArm` guard skips the only possible pairing.
- `phases = emptyList()` — falls through to the existing `else` branch.
- `cellConflicts = emptyMap()` — `buildIntersectionCellConflicts` on an empty path set returns an empty map.

Result:

```kotlin
TopologyIntersection(
    id = IntersectionId(deadEndPos),
    inputs  = mapOf(closedSide.opposite() to inputNodeId),
    outputs = mapOf(closedSide.opposite() to outputNodeId),
    internalPaths = emptySet(),
    phases = emptyList(),
    cellConflicts = emptyMap(),
)
```

The dead-end tile contributes **zero NS cells** to the topology. Road-lane edges terminate at the dead-end's input/output nodes; no vehicle ever occupies the dead-end tile itself.

### Road-Lane Edges and Exit Cell Suppression

For a spur `Intersection(A) → [road tiles R₁…Rₙ] → DeadEnd(D)`, Phase 3+4 produces two road-lane edges:

**Forward edge A → D** (traced from A's arm outward):
- `from`: A's output node; `to`: D's input node.
- `entranceMap`: entrance cells populated for buildings on R₁…Rₙ. ✓
- `exitMap`: **suppressed** — no exit cells added. See rationale below.

**Backward edge D → A** (traced from D's open arm outward):
- `from`: D's output node; `to`: A's input node.
- Both `entranceMap` (entrance cells) and `exitMap` (exit cells) populated for buildings on R₁…Rₙ. ✓

**Rationale for suppression**: the departure scheduler picks the first available exit cell via `exitMap[building].firstOrNull { it !in occupiedCells }`. An exit cell on the forward edge (A→D) points toward the dead-end's input node, which has no outgoing edges. `shortestPath` from that cell returns `null` for every cross-city destination, causing `DepartureAborted(NO_ROUTE)` unconditionally. Suppressing forward-edge exit cells ensures all exit cells in `exitMap` lead to the real road network.

**Implementation** — in `TopologyBuilder.build()`, Phase 3+4, before the segment loop:

```kotlin
val isDeadEndEdge = tiles[trace.endPos] is TileType.DeadEnd
```

Then in the building mapping inner loop, guard the `exitMap` write:

```kotlin
if (!isDeadEndEdge) exitMap.getOrPut(bid) { mutableListOf() }.add(exitCell)
```

`entranceMap` is written unconditionally: vehicles approaching on the forward edge may still park at buildings on the spur.

---

## Building Interaction

Buildings place their `entrances: List<TilePos>` on **road tiles** adjacent to the building footprint — never on the dead-end tile itself (which is an intersection-type tile, not a road tile). This matches the existing `CityGenerator` constraint and requires no change to `Building` or the constraint check.

Buildings on a dead-end spur behave identically to buildings on any straight road: they are valid trip destinations reachable from the main network (via the forward edge), and they spawn departing vehicles onto the backward edge which carries traffic back to the main network.

---

## Rendering

Initial rendering: draw a dead-end tile visually identically to `StraightH` (for E/W-closed variants) or `StraightV` (for N/S-closed variants). No wall marker is rendered in this version.

**`LaneGeometryBuilder`**: add a case for `is TileType.DeadEnd` in `tileLaneSegment()` that delegates to the same `straightTileSegment()` call used for `StraightH`/`StraightV`, selecting horizontal or vertical geometry based on whether `closedSide` is E/W or N/S.

Since dead-end tiles have no internal paths, no internal-path vehicle geometry needs to be produced.

---

## `HardCodedCityGenerator` — NE Cul-de-Sac

Replace building `b05` (MultiLevelGarage, cols 19–26, rows 3–9) with a small residential housing estate on a dead-end spur.

### Road changes

- Change `TilePos(18, 6)` from `IntersectionT(E)` (open arms: N/S/W) to `IntersectionX` (open arms: N/S/E/W). This opens an East arm at the existing row-6 intersection.
- Add a 3-tile horizontal spur at row 6: `StraightH` at cols 19, 20, 21.
- Add `DeadEnd(closedSide = E)` at `TilePos(22, 6)`.

Updated `addRowSix`:

```kotlin
private fun addRowSix(t: MutableMap<TilePos, TileType>) {
    t[TilePos(9, 6)]   = TileType.IntersectionT(W)   // opens N/S/E
    t[TilePos(12, 6)]  = TileType.IntersectionX
    t[TilePos(18, 6)]  = TileType.IntersectionX       // was IntersectionT(E); East arm now opens into cul-de-sac
    hRoad(t, 6, 10..17, skip = setOf(12))
    hRoad(t, 6, 19..21)                               // dead-end spur
    t[TilePos(22, 6)]  = TileType.DeadEnd(E)
}
```

### Building changes

Remove `b05`. Add three residential buildings (`b_ne1`, `b_ne2`, `b_ne3`):

| ID | Type | Cols | Rows | Entrance(s) |
|---|---|---|---|---|
| `b_ne1` | Residential | 19–20 | 3–5 | `TilePos(19, 6)` — S face on spur |
| `b_ne2` | Residential | 21–22 | 3–5 | `TilePos(21, 6)` — S face on spur |
| `b_ne3` | Residential | 19–21 | 7–9 | `TilePos(20, 6)` — N face on spur |

Buildings `b_ne1` and `b_ne2` sit north of the spur; `b_ne3` sits south. `b_ne2` extends to col 22, whose south neighbour is the dead-end tile — the entrance is deliberately on `TilePos(21, 6)` (a road tile), not on the dead-end tile.

The remaining area (cols 23–26, rows 3–9, previously part of b05) becomes open empty tiles, available for nightly city growth.

Update the layout comment at the top of `HardCodedCityGenerator` to reflect the change.

---

## Test Specifications

All tests run via `./gradlew :domain:check` unless noted.

### T1 — Dead-end intersection record

```kotlin
// Given a city with a single dead-end tile DeadEnd(closedSide = E) at (5, 5),
// with a StraightH road at (4, 5) connecting to an IntersectionX at (3, 5):
//
// Note: the intersection at (3,5) must have an E arm to trace east to the dead-end.
// IntersectionT(W) (opens N/S/E) also works as a minimal variant.
val city = City.create(tiles = mapOf(
    TilePos(0, 5) to TileType.IntersectionT(CardinalDir.W),   // opens N/S/E; far anchor for T4
    TilePos(1, 5) to TileType.StraightH,
    TilePos(2, 5) to TileType.StraightH,
    TilePos(3, 5) to TileType.IntersectionX,                  // main intersection
    TilePos(4, 5) to TileType.StraightH,
    TilePos(5, 5) to TileType.DeadEnd(CardinalDir.E),
), buildings = emptyMap(), day = 1)

val deadEndId = IntersectionId(TilePos(5, 5))
val record = city.topology.intersections[deadEndId]!!
assert(record.internalPaths.isEmpty())
assert(record.phases.isEmpty())
assert(record.cellConflicts.isEmpty())
assert(record.inputs.keys == setOf(CardinalDir.W))   // open arm = closedSide.opposite()
assert(record.outputs.keys == setOf(CardinalDir.W))
```

### T2 — Forward edge has no exit cells; backward edge has exit cells

```kotlin
// Same city, with a Residential building whose entrance is TilePos(4, 5) (the StraightH tile):
val building = Building(BuildingId("b_test"), BuildingType.Residential,
    entrances = listOf(TilePos(4, 5)), occupiedTiles = setOf(TilePos(4, 4)))
val city = City.create(tiles = ..., buildings = mapOf(BuildingId("b_test") to building), day = 1)

// The forward edge runs from IntersectionX(3,5) → DeadEnd(5,5).
// No exit cells for b_test on this edge.
val forwardEdge = city.topology.edges.values.single { edge ->
    !edge.isIntersectionPath &&
    edge.from == city.topology.intersections[IntersectionId(TilePos(3, 5))]!!.outputs[CardinalDir.E]
}
val exitCells = city.topology.exitMap[BuildingId("b_test")] ?: emptyList()
assert(exitCells.none { it.edgeId == forwardEdge.id })

// The backward edge runs from DeadEnd(5,5) → IntersectionX(3,5).
// Exit cells for b_test DO exist on this edge.
val backwardEdge = city.topology.edges.values.single { edge ->
    !edge.isIntersectionPath &&
    edge.from == city.topology.intersections[IntersectionId(TilePos(5, 5))]!!.outputs[CardinalDir.W]
}
assert(exitCells.any { it.edgeId == backwardEdge.id })
```

### T3 — Entrance cells exist on both edges

```kotlin
// Using same city as T2:
val entranceCells = city.topology.buildingEntrancesMap[BuildingId("b_test")] ?: emptyList()
assert(entranceCells.any { it.edgeId == forwardEdge.id })
assert(entranceCells.any { it.edgeId == backwardEdge.id })
```

### T4 — shortestPath from backward-edge exit cell succeeds

```kotlin
// Using the same city as T2 plus a second building on the westward road.
// b_far has its entrance at TilePos(1, 5), reachable via IntersectionX(3,5) → westward road.
val bFar = Building(BuildingId("b_far"), BuildingType.Residential,
    entrances = listOf(TilePos(1, 5)), occupiedTiles = setOf(TilePos(1, 4)))
// (city constructed with both b_test and b_far in the buildings map)

val exitCell = exitCells.first { it.edgeId == backwardEdge.id }
val destinations = city.topology.buildingEntrancesMap[BuildingId("b_far")] ?: emptyList()
assert(city.topology.shortestPath(exitCell, destinations) != null)
```

### T5 — Signal control actions rejected for dead-end intersections

```kotlin
// Dispatching UpgradeSignalTier, AddAutomation, SetPhaseDuration, or DrawGreenway
// with an IntersectionId pointing at a DeadEnd tile must:
//   - leave SessionState unchanged
//   - emit exactly one UserFeedback.ValidationError on the feedback flow
// (Same test shape applies to Roundabout IntersectionIds.)
```

### T7 — exitMap ∩ entranceMap invariant still holds

```kotlin
// The build-time overlap check in TopologyBuilder must pass with dead-end tiles present.
// (This is asserted inside City.create() itself — the test just proves create() does not throw.)
assertDoesNotThrow { city }
```

### T8 — HardCodedCityGenerator connectivity (existing test, must still pass)

```kotlin
// BFS from any road tile reaches all other road tiles.
// Dead-end tiles are intersection-type tiles and are excluded from this BFS;
// the road tiles on the cul-de-sac spur (cols 19–21, row 6) must be reachable
// from the rest of the network via the IntersectionX at (18, 6).
```

### T9 — HardCodedCityGenerator determinism (existing test, must still pass)

```kotlin
val c1 = HardCodedCityGenerator().generate()
val c2 = HardCodedCityGenerator().generate()
assert(c1.tiles == c2.tiles)
assert(c1.buildings == c2.buildings)
```

---

## Edge Cases

- **Dead-end at a corner of the grid**: valid — the open arm connects to a road tile; the closed arm faces the grid boundary. No special handling required.
- **Dead-end adjacent to another dead-end**: not a planned layout pattern, but topologically legal. Two dead-ends cannot share a road-lane edge between them (neither is an intersection that initiates `traceEdge` outward, so no edge is ever traced).
- **Building entrance on the dead-end tile itself**: forbidden by the existing constraint ("every `Building.entrances` entry must be a road tile"). `TopologyBuilder` never adds entrance or exit cells for the dead-end tile (it produces no cells). Enforced passively; no new check needed.
- **`shortestPath` from a dead-end's input node**: returns `null` for any external destination — the input node has no outgoing road-lane edges (suppressed) and no internal paths. This is the intended behaviour: the routing algorithm naturally ignores dead-end streets as intermediate hops.
