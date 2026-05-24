# Research: Road Topology Graph

**Branch**: `003-road-topology-graph` | **Date**: 2026-05-24

## Finding 1 — Turn Tiles Are Road Tiles, Not Intersections (Critical Bug)

**Decision**: Turn tiles (`TurnNE`, `TurnNW`, `TurnSE`, `TurnSW`) MUST be treated as road tiles, not intersection tiles.

**Rationale**: The existing `HardCodedCityGenerator.isIntersectionType()` returns `true` for all four turn variants, causing the topology builder to create port nodes and internal path edges at each turn. This is wrong: turns are road tiles traversed by road-lane edges; they change the direction of travel and contribute cells to the edge, but they are not graph nodes. The road-lane tracing loop in `HardCodedCityGenerator` uses `isRoadOnly()` to determine whether to keep traversing, but that function returns `false` for turn tiles, causing the tracer to stop at every turn and produce zero-cell edges.

**Fix**:
- `TileType.isIntersectionType()` → only `IntersectionX`, `IntersectionT`, `Roundabout`
- `TileType.isRoadTile()` → `StraightH`, `StraightV`, `TurnNE`, `TurnNW`, `TurnSE`, `TurnSW`
- Promote `isIntersectionType()`, `isRoadTile()`, `connectedArms()`, `TilePos.step()`, `CardinalDir.opposite()` from private helpers inside `HardCodedCityGenerator` to public extension functions on their respective types, accessible by the new `TopologyBuilder`.

**Alternatives considered**: Keeping turns as "mini-intersections" with 2-arm ports — rejected because it creates spurious Dijkstra nodes, inflates the graph, and contradicts FR-003 which lists turn tiles as road tiles traversed during road-lane edge construction.

---

## Finding 2 — Cell Count Algorithm for Road-Lane Edges

**Decision**: When tracing a directed road-lane edge, accumulate cell counts tile-by-tile. Straight tiles contribute 3 cells. Turn tiles contribute either 3 (right turn = inner arc) or 4 (left turn = outer arc) cells, depending on the turn direction relative to the vehicle's direction of travel.

**Turn direction derivation** (entry arm = `dir.opposite()`; exit arm = the other arm of the turn tile):

| TileType | Entry arm | Travel direction | Exit arm | Exit direction | Turn | Cells |
|----------|-----------|-----------------|----------|----------------|------|-------|
| TurnNE | N | South→ | E | →East | Left | 4 |
| TurnNE | E | West→ | N | →North | Right | 3 |
| TurnNW | N | South→ | W | →West | Right | 3 |
| TurnNW | W | East→ | N | →North | Left | 4 |
| TurnSE | S | North→ | E | →East | Right | 3 |
| TurnSE | E | West→ | S | →South | Left | 4 |
| TurnSW | S | North→ | W | →West | Left | 4 |
| TurnSW | W | East→ | S | →South | Right | 3 |

Right turn: clockwise in right-hand traffic (e.g., going north and turning east, inner arc).
Left turn: counterclockwise (e.g., going north and turning west, outer arc).

**Tracing algorithm** (`TopologyBuilder`):
```
fun traceEdge(start: TilePos, startArm: CardinalDir, tiles, config): EdgeTrace {
    var pos = start.step(startArm)
    var direction = startArm
    val segments = mutableListOf<TileSegment>()  // (tilePos, cellsInTile)
    while (tiles[pos].isRoadTile()) {
        val tile = tiles[pos]!!
        val entryArm = direction.opposite()
        val (cells, exitArm) = tile.cellsAndExit(entryArm, config)
        segments += TileSegment(pos, cells)
        direction = exitArm
        pos = pos.step(exitArm)
    }
    val endIntersectionPos = pos  // must be an intersection tile
    return EdgeTrace(segments, endIntersectionPos, direction.opposite())
}
```

The traced edge runs from `start`'s output port (arm=`startArm`) to `endIntersectionPos`'s input port (arm=`direction.opposite()`). The reverse edge is traced from `endIntersectionPos` going `direction.opposite().opposite() = direction`... actually the reverse edge is a separate trace from the other intersection in the opposite direction. Since each intersection arm is traced once as an output, all directed edges are discovered naturally.

**Deduplication**: The current code uses `if (eid !in edges)` to avoid creating duplicate edges. The new builder must similarly guard against reverse-direction traces creating a duplicate edge-id. Unique edge IDs are formed from both endpoint intersection positions and the arm direction.

**Alternatives considered**: Pre-computing a geometric graph and deriving cell counts from segment lengths — rejected (over-engineered; tile-type constants are sufficient and spec-mandated).

---

## Finding 3 — Cell Counts for Internal Intersection Path Edges

**Decision**: Internal path cell counts are determined by the (input arm → output arm) path geometry:
- Straight-through (input arm → opposite output arm): 3 cells (`BalanceConfig.cellsInternalStraight`)
- Right turn (input arm → right-turn output arm): 3 cells (`BalanceConfig.cellsInternalRight`)
- Left turn (input arm → left-turn output arm): 4 cells (`BalanceConfig.cellsInternalLeft`)

**Right-turn output arm** from input arm (in right-hand traffic):
- N_in → W_out (vehicle going south turns right = goes west)
- S_in → E_out (vehicle going north turns right = goes east)
- E_in → N_out (vehicle going west turns right = goes north)
- W_in → S_out (vehicle going east turns right = goes south)

Formula: `rightOutputOf(arm) = arm.rotate90CCW()` (N→W→S→E→N counterclockwise on compass).

**Straight-through output arm**: `arm.opposite()`.

**Left-turn output arm**: `arm.rotate90CW()` (N→E→S→W→N clockwise on compass).

These values are stored in `BalanceConfig` to enable balance tuning without modifying construction logic. No runtime override per edge is in scope.

---

## Finding 4 — TileLocation Index Construction

**Decision**: Build a `Map<CellPos, TileLocation>` during edge tracing by tracking, for each tile segment, which global cell indices within the edge correspond to that tile.

**Algorithm**:
```
var globalCell = 0
for ((tilePos, cellsInTile) in segments) {
    for (localCell in 0 until cellsInTile) {
        val cellPos = CellPos(edgeId, globalCell + localCell)
        val progression = (localCell + 1).toFloat() / cellsInTile.toFloat()
        cellPosIndex[cellPos] = TileLocation(tilePos, edgeId, progression)
    }
    globalCell += cellsInTile
}
```

Progression is in (0.0, 1.0]: cell 0 of N cells → 1/N; cell N-1 → 1.0. This means progression 1.0 is tile exit, values near 0 are tile entry.

Internal path edges are also included in the `cellPosIndex` since `cellPosToTileLocation` must work for any road-lane cell (spec FR-007 restricts to road-lane cells; internal path cells return null per spec — but the spec says "For a `CellPos` whose `EdgeId` does not exist in the graph, the method MUST return null", so existing internal path CellPos values will be found but are not part of the building maps).

**Decision refined**: Only road-lane edges are added to `cellPosIndex`. Internal path cells are not added because they are not road-lane cells and `cellPosToTileLocation` is specified for road-lane cells only. If called with an internal path `CellPos`, the method returns null (EdgeId not in index).

---

## Finding 5 — Building Entrance / Exit Map Construction

**Decision**: Derived during edge tracing. For each traced road-lane edge, check whether any tile segment's `tilePos` matches a building entrance tile. If so, use the first and last cell indices within that tile segment.

**Algorithm** (in `TopologyBuilder.buildBuildingMaps()`):
1. For each `(buildingId, building)` in buildings:
2. For each `entranceTilePos` in `building.entrances`:
3. For each road-lane edge, scan tile segments for `tilePos == entranceTilePos`.
4. When found on edge E with segment starting at globalCell G and having N cells:
   - Entrance cell = `CellPos(edgeId, G)` — first cell in direction of travel → `entranceMap[CellPos] = buildingId`
   - Exit cell = `CellPos(edgeId, G + N - 1)` — last cell in direction of travel → append to `exitMap[buildingId]`
5. Repeat for both directed edges passing through the entrance tile (one per direction of travel).

**Invariants enforced**:
- Exit cells must NOT appear in entrance map; entrance cells must NOT appear in exit map.
- For a building with K entrance tiles: `exitMap[id].size == 2K` and `entranceMap` contains 2K entries pointing to this building.

---

## Finding 6 — Multi-Target Dijkstra

**Decision**: Standard forward Dijkstra from `from`, with per-edge weight = `edge.cellCount`. Maintain a `Set<CellPos>` of destinations. When any destination is `settled` (popped from the priority queue), stop and reconstruct the path.

**Kotlin stdlib PriorityQueue** is suitable; `PriorityQueue<Pair<Int, NodeId>>` ordered by distance. No external graph library needed.

**Path reconstruction**: Maintain a `prev: Map<NodeId, Pair<NodeId, EdgeId>>` table. On settling a destination, trace back from the destination's node to the source, collecting `EdgeId` values, then reverse.

**Same-cell fast path**: if `from` is in `destinations`, return `emptyList()` immediately before running Dijkstra.

**Source node resolution**: `from.edgeId` identifies a road-lane edge; the edge's `to` node is the entry point into Dijkstra's graph (vehicles are already on the edge and heading toward its end). The source distance is pre-seeded as `edge.cellCount - from.cell` (remaining cells in the current edge). This is the "head start" distance: the vehicle only needs to traverse remaining cells in its current edge, then traverses full subsequent edges.

Actually, this needs more thought. The spec says `shortestPath` takes `from: CellPos` and `destinations: List<CellPos>`. The path is a list of `EdgeId`s. The vehicle traverses each referenced edge's cells in sequence.

For the Dijkstra source:
- `from.edgeId` is the edge the vehicle is on
- The remaining distance within the current edge is `edge.cellCount - from.cell`
- Dijkstra starts by seeding the `to` node of `from.edgeId` with distance `edge.cellCount - from.cell`
- The result path starts with `from.edgeId` (since the vehicle starts on it)

For destinations: each `CellPos` in `destinations` has an `EdgeId`. A destination is reached when its edge's `from` node is settled with distance D, meaning total distance = D + dest.cell. The algorithm needs to check, on settling any node N, whether any destination whose edge starts at N is reached, and compute the arrival distance.

Actually, for simplicity: at graph level, destinations are on road-lane edges. When we reach the `from` node of a destination's edge (having settled that node), we can access the destination with additional cost `dest.cell + 1` cells within that edge. But the spec says "shortest path" is "minimizing total cell count" — so the total is: remaining cells in from-edge + all cells in intermediate edges + cells up to and including the destination cell.

For implementation, the cleanest approach:
- Pre-process: for each destination `CellPos(edgeId, cell)`, register a "target" at the edge's `from` node with remaining cost = `cell + 1` (cells 0..cell inclusive within that edge = cell+1 cells)
- Dijkstra runs on topology nodes
- When a node is settled, check if any registered target starts there; if so, total distance = settled_distance + remaining_cost; track the minimum
- After settling all relevant nodes (or all destinations reached), reconstruct path

Actually even simpler: treat each destination's edge start-node as a virtual destination. When Dijkstra settles any node, if a destination `CellPos(edgeId, cell)` has its edge starting at that node (`edge.from == settledNode`), then we've found a candidate path with total cost = `settledDistance + (cell + 1)`. Track minimum and corresponding path. Continue Dijkstra (since other paths might be shorter). Stop when the settled distance exceeds the best candidate's total cost (optimal pruning).

**Alternatives considered**: Bidirectional Dijkstra — rejected (overkill for this city scale; 200 calls in 130ms is trivially achievable with standard Dijkstra on O(100) nodes).

---

## Finding 7 — Thread Safety

**Decision**: No synchronization primitives needed. `TopologyGraph` is a Kotlin `data class` (all vals, no mutable state after construction). All maps (`cellPosIndex`, `exitMap`, `entranceMap`) are populated once during `TopologyBuilder.build()` and wrapped in `Map` (read-only view). Kotlin's read-only `Map` interface provides safe concurrent reads from multiple threads. `shortestPath` uses only local variables (no shared mutable state). Thread safety is guaranteed by immutability alone.

**Alternatives considered**: `ConcurrentHashMap` — rejected; unnecessary for read-only maps accessed after full publication.

---

## Finding 8 — City.create() Factory Pattern

**Decision**: Convert `City` from a plain `data class` to a class with a `companion object` factory `City.create(tiles, buildings, day, config)` that constructs the `TopologyGraph` before instantiating `City`. The primary constructor remains internal (or keeps a secondary constructor for test-only use with an explicit topology). The `HardCodedCityGenerator` calls `City.create()`.

**Rationale**: FR-001 requires topology to be derived inside `City` initialization, not inside any generator. Moving construction to a factory on `City` achieves this while preserving the data-class-like value semantics (all fields are `val`).

**Alternatives considered**: Making `City` a regular class — rejected (data class `copy()` and structural equality are used in tests and persistence); making topology construction a top-level function — rejected (obscures ownership and violates the FR-001 intent that `City` always derives its own topology).
