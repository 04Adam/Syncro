# Data Model: Road Topology Graph

**Branch**: `003-road-topology-graph` | **Date**: 2026-05-24

## Entities

### TileLocation *(new type in `Topology.kt`)*

Returned by `TopologyGraph.cellPosToTileLocation()`. Carries everything the rendering layer needs to interpolate a vehicle's visual position within a tile without additional graph queries.

| Field | Type | Description |
|-------|------|-------------|
| `tilePos` | `TilePos` | Grid position of the tile the cell physically occupies |
| `edgeId` | `EdgeId` | Directed road-lane edge the cell belongs to; uniquely identifies the directed lane through the tile and its geometric path |
| `progression` | `Float` | Position within the tile along the lane path. Range `(0.0, 1.0]`: near 0.0 = tile entry, 1.0 = tile exit. For a tile with N cells, cell i has progression `(i+1)/N` |

**Validation**: `progression` must be in `(0.0, 1.0]`; enforced at construction in `TopologyBuilder`.

---

### TopologyGraph *(updated in `Topology.kt`)*

Immutable graph constructed from `City`'s tile grid and building registry. Rebuilt from scratch when the city changes (city growth, future branches).

#### Existing fields (retained)

| Field | Type | Description |
|-------|------|-------------|
| `nodes` | `Map<NodeId, TopologyNode>` | All port nodes (intersection inputs and outputs) |
| `edges` | `Map<EdgeId, TopologyEdge>` | All directed edges (road-lane + internal intersection paths) |
| `intersections` | `Map<IntersectionId, TopologyIntersection>` | Intersection tiles with phase stubs (construction-time only) |

#### New fields

| Field | Type | Description |
|-------|------|-------------|
| `cellPosIndex` | `Map<CellPos, TileLocation>` | Precomputed O(1) lookup: cell → tile and progression. Road-lane cells only; internal path cells are absent (returning null from `cellPosToTileLocation`). |
| `exitMap` | `Map<BuildingId, List<CellPos>>` | Per building: all exit cells across all entrance tiles (2 per entrance tile = 2N for N tiles). Used by simulation to select spawn cell. |
| `entranceMap` | `Map<CellPos, BuildingId>` | Each entrance cell → its building. Used by simulation to detect vehicle arrival. Exit cells never appear here; entrance cells never appear in `exitMap`. |

#### Query methods (extension functions in `Topology.kt`)

```kotlin
fun TopologyGraph.cellPosToTileLocation(pos: CellPos): TileLocation? =
    cellPosIndex[pos]

data class ShortestPathResult(val route: List<EdgeId>, val destination: CellPos)

fun TopologyGraph.shortestPath(
    from: CellPos,
    destinations: List<CellPos>,
): ShortestPathResult?
```

`shortestPath` — multi-target Dijkstra. Returns `null` if no destination is reachable. Returns `ShortestPathResult(emptyList(), from)` if `from ∈ destinations`. Otherwise returns a `ShortestPathResult` where:
- `route` is an ordered `List<EdgeId>` that includes `from.edgeId` as the first element (even if `from` is not at cell 0) followed by each subsequent edge the vehicle must traverse.
- `destination` is the exact `CellPos` from `destinations` that was selected by Dijkstra as the nearest reachable target. Callers must use this cell (not a re-derived approximation) as `Vehicle.currentDestination` so that the route and the arrival-detection cell are guaranteed to agree.

---

### TopologyEdge *(unchanged shape, construction corrected)*

| Field | Type | Description |
|-------|------|-------------|
| `id` | `EdgeId` | Unique identifier: `"road_<col1>_<row1>_<arm>_<col2>_<row2>"` for road-lane; `"<col>_<row>_<fromArm>_<toArm>"` for internal paths |
| `from` | `NodeId` | Source topology node |
| `to` | `NodeId` | Destination topology node |
| `cellCount` | `Int` | Total NS cells on this edge. For road-lane edges: sum of per-tile cell counts across all traversed tiles. For internal paths: 3 (straight), 3 (right turn), or 4 (left turn) per `BalanceConfig`. |
| `isIntersectionPath` | `Boolean` | `true` = internal intersection path; `false` = road-lane edge |

**Cell count invariants**:
- `cellCount ≥ 1` for all edges
- Road-lane edges: `cellCount = sum of cellsForTile(tileType, entryArm)` across all road tiles traversed
- Internal paths: `cellCount ∈ {3, 4}` per turn direction

---

### TopologyNode *(unchanged)*

| Field | Type | Description |
|-------|------|-------------|
| `id` | `NodeId` | `"<col>_<row>_<arm>_in"` or `"…_out"` |
| `intersectionId` | `IntersectionId` | Owning intersection tile |
| `direction` | `CardinalDir` | Cardinal side of the tile this port serves |
| `isInput` | `Boolean` | `true` = incoming vehicles; `false` = departing vehicles |

**Note**: Port nodes exist only for `IntersectionX`, `IntersectionT`, and `Roundabout`. Turn tiles (`TurnNE`, etc.) produce no nodes.

---

### TopologyIntersection *(retained as stub; signal fields out of scope for this branch)*

| Field | Type | Scope |
|-------|------|-------|
| `id` | `IntersectionId` | In scope |
| `inputs` | `Map<CardinalDir, NodeId>` | In scope |
| `outputs` | `Map<CardinalDir, NodeId>` | In scope |
| `internalPaths` | `Set<EdgeId>` | In scope |
| `phases` | `List<SignalPhase>` | Stub (single phase, all paths green) |
| `conflicts` | `Set<Pair<EdgeId, EdgeId>>` | Stub (`emptySet()`) |
| `signalTier` | `SignalTier` | Stub (`ManualControl`) |
| `automations` | `Set<IntersectionAutomation>` | Stub (`emptySet()`) |
| `currentPhaseIndex` | `Int` | Stub (`0`) |
| `phaseElapsedTicks` | `Int` | Stub (`0`) |

---

### BalanceConfig *(6 new fields)*

All cell-count constants added to `BalanceConfig` so balance tuning requires no code changes.

| New field | Type | Default | Description |
|-----------|------|---------|-------------|
| `cellsRoadStraight` | `Int` | `3` | Cells per lane per straight road tile (`StraightH`, `StraightV`) |
| `cellsRoadTurnOuter` | `Int` | `4` | Cells for the outer arc (left turn) of a turn road tile |
| `cellsRoadTurnInner` | `Int` | `3` | Cells for the inner arc (right turn) of a turn road tile |
| `cellsInternalStraight` | `Int` | `3` | Cells for a straight-through internal intersection path |
| `cellsInternalRight` | `Int` | `3` | Cells for a right-turn internal intersection path (inner arc) |
| `cellsInternalLeft` | `Int` | `4` | Cells for a left-turn internal intersection path (outer arc) |

---

### TileType — new extension functions *(promoted from `HardCodedCityGenerator`)*

| Function | Signature | Description |
|----------|-----------|-------------|
| `isIntersectionTile()` | `TileType.() → Boolean` | `true` only for `IntersectionX`, `IntersectionT`, `Roundabout`. Turn tiles return `false`. |
| `isRoadTile()` | `TileType.() → Boolean` | `true` for `StraightH`, `StraightV`, `TurnNE`, `TurnNW`, `TurnSE`, `TurnSW`. |
| `connectedArms()` | `TileType.() → Set<CardinalDir>` | Arms of an intersection tile (empty for non-intersections). |
| `roadExitDir()` | `TileType.(entryArm: CardinalDir) → CardinalDir` | For road tiles: exit cardinal direction given entry arm. Straight tiles: same direction. Turn tiles: the other arm. |
| `roadCells()` | `TileType.(entryArm: CardinalDir, config: BalanceConfig) → Int` | Cell count for a road tile given the entry arm and turn direction. |

---

### CardinalDir — new extension functions *(promoted from `HardCodedCityGenerator`)*

| Function | Signature | Description |
|----------|-----------|-------------|
| `opposite()` | `CardinalDir.() → CardinalDir` | N↔S, E↔W |
| `rotate90CW()` | `CardinalDir.() → CardinalDir` | N→E→S→W→N |
| `rotate90CCW()` | `CardinalDir.() → CardinalDir` | N→W→S→E→N |

### TilePos — new extension function

| Function | Signature | Description |
|----------|-----------|-------------|
| `step()` | `TilePos.(dir: CardinalDir) → TilePos` | Move one tile in direction `dir`. Promoted from private to public. |

---

## TopologyBuilder Internal Algorithm *(new file `TopologyBuilder.kt`)*

`TopologyBuilder` is an internal class (not part of the public API) used exclusively by `City.create()`. It takes `tiles: Map<TilePos, TileType>`, `buildings: Map<BuildingId, Building>`, and `config: BalanceConfig`.

### Construction phases

```
Phase 1: Create intersection nodes
  For each intersection tile T at pos P:
    For each arm A in T.connectedArms():
      Create NodeId in  = "<col>_<row>_<arm>_in"
      Create NodeId out = "<col>_<row>_<arm>_out"
      Register TopologyNode for each

Phase 2: Create internal path edges
  For each intersection tile T at pos P:
    For each fromArm, toArm in T.connectedArms() where fromArm ≠ toArm:
      cells = internalPathCells(fromArm, toArm, config)
      Create TopologyEdge(inputs[fromArm] → outputs[toArm], cells, isIntersectionPath=true)

  internalPathCells(from, to, config):
    when:
      to == from.opposite() → config.cellsInternalStraight
      to == from.rotate90CCW() → config.cellsInternalRight   // right turn
      else → config.cellsInternalLeft                         // left turn

Phase 3: Trace road-lane edges
  For each intersection tile T at pos P:
    For each arm A in T.connectedArms():
      Trace from output port (P, A) in direction A:
        var dir = A; var current = P.step(A); segments = []
        while tiles[current].isRoadTile():
          entryArm = dir.opposite()
          cells = tiles[current].roadCells(entryArm, config)
          exitDir = tiles[current].roadExitDir(entryArm)
          segments += TileSegment(current, cells)
          dir = exitDir; current = current.step(exitDir)
        // current is now an intersection tile
        endIntersectionPos = current
        endInputArm = dir.opposite()
        Create EdgeId = "road_<P.col>_<P.row>_<A.name>_<end.col>_<end.row>"
        if edgeId not already created:
          totalCells = segments.sumOf { it.cells }
          Create TopologyEdge(outputs[P][A] → inputs[endIntersectionPos][endInputArm], totalCells, false)
          Build cellPosIndex entries for this edge and its tile segments
          Check each segment tile against building entrance tiles → populate exitMap/entranceMap

Phase 4: Build building maps (done inline in Phase 3 — see Phase 3 last step)
  For each segment (tilePos, cellsInTile, startGlobalCell) of each road-lane edge:
    If tilePos is an entrance tile for building B:
      entranceCellPos = CellPos(edgeId, startGlobalCell)
      exitCellPos     = CellPos(edgeId, startGlobalCell + cellsInTile - 1)
      entranceMap[entranceCellPos] = B.id
      exitMap[B.id] += exitCellPos
      (Assert: these two CellPos values are disjoint)
```

---

## State Transitions

`TopologyGraph` has no state transitions — it is fully immutable after `build()` completes. `City.create()` is the single point of construction. When the city changes (nightly growth, future branches), a new `City` is created via `City.create()`, producing a new `TopologyGraph`; the old object is eligible for GC.

---

## Contracts Directory

No external API contracts required. `TopologyGraph` is a pure domain type consumed exclusively by other `domain` and `app` layer code. Its public interface is documented in `Topology.kt` via type signatures; no separate contract file is needed.
