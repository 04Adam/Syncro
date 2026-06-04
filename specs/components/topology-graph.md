# TopologyGraph — Component Deep Dive

## Why This Component Exists

The tile grid is a *layout* — a 2D array of tile types suited for generation and rendering, but useless for simulation. It has no concept of direction, lane identity, or traversal order. `TopologyGraph` is the city's *behaviour* representation: a directed graph where nodes are intersection ports, edges are fixed-length sequences of NS cells, and every routing, movement, and rendering query runs through it. The tile grid is never consulted again once the topology is built.

## What Breaks When This Goes Wrong

- **Wrong cell counts**: queues form in the wrong places; signal timing the player carefully tuned becomes incorrect.
- **Missing a road-lane edge**: the routing algorithm finds no path; vehicles never spawn on that segment. The player sees a mysteriously quiet city.
- **Wrong entrance/exit cells**: vehicles spawn mid-intersection, or pass their destination and loop forever, accumulating stationary ticks and triggering game over through no fault of the player.
- **Non-deterministic construction**: saved sessions load incorrectly; replays diverge.

## The Conceptual Model

**Cells** are the atomic unit of vehicle position — one indivisible slot per lane, either empty or occupied by exactly one vehicle. They are identified by which edge they belong to and their index within it; they carry no world-space coordinates.

**Edges** are directed sequences of cells. Two kinds exist:
- *Road-lane edges* span a corridor of road tiles between two intersections. Each corridor is two directed edges — one per direction of travel.
- *Internal path edges* are confined to one intersection tile, connecting an input approach to an output approach. These are the paths signal phases control: a green phase grants right-of-way to a subset of them.

**Nodes** are the doorways of an intersection — one input node and one output node per connected side. A vehicle leaving a road-lane edge arrives at an input node, then traverses an internal path edge to the corresponding output node, then enters the next road-lane edge. There is no special logic for "crossing an intersection" — it is just more edges.

## How the City Maps to the Graph

**Intersection tiles** are the vertices of the network. Internal path counts follow from approach count: 4-way cross → 4 × 3 = 12 paths; T-junction → 3 × 2 = 6 paths. A roundabout has the same structure as a cross but with a single phase where all paths are simultaneously green.

**Dead-end tiles** are classified as intersection tiles (`isIntersectionTile() == true`, `isRoadTile() == false`), so `traceEdge` terminates at them exactly as it does at any other intersection. The dead-end record has one input/output node pair for its single open arm and zero internal paths or phases. No vehicle ever occupies the dead-end tile itself; road-lane cells terminate at the input node.

**Turn and straight road tiles** produce no nodes; they contribute cells to road-lane edges during tracing. A turn tile contributes more cells on its outer (longer) arc and fewer on its inner arc. All cell-count values live in `BalanceConfig`.

## Building Entry and Exit: The Spawn/Arrival Contract

Each directed lane through a building entrance tile produces two special cells:

- **Exit cell** — the last cell of the lane within that tile. A departing vehicle appears here, already moving in the lane's direction.
- **Entrance cell** — the first cell of the lane within that tile. A vehicle occupying it is considered arrived and leaves the simulation.

These are stored in two disjoint precomputed maps: `exitMap` (building → spawn cells) and `entranceMap` (cell → building). Arrival detection is therefore an O(1) map lookup each tick. Disjointness is enforced at construction time — a cell on an entrance tile can be one or the other, never both, so a freshly spawned vehicle cannot immediately re-trigger its own arrival.

**Dead-end exit-cell suppression**: on the *forward* road-lane edge of a dead-end spur (the edge travelling from the main intersection toward the dead-end), exit cells are suppressed entirely. Only the *backward* edge (dead-end → main intersection) carries exit cells. Rationale: exit cells on the forward edge point toward the dead-end's input node, which has no outgoing edges; `shortestPath` from any such cell returns null for every destination, making `DepartureDecision` unconditionally aborted. Entrance cells are populated on both edges normally — vehicles approaching on the forward edge may still park at spur buildings.

## Construction: Four Phases

**Phase 1 — Intersection ports**: for each intersection tile, create one input node and one output node per connected arm.

**Phase 2 — Internal paths**: for each ordered pair of arms on an intersection, create a directed edge from the first arm's input node to the second arm's output node. Cell count reflects turn geometry: straight-through and right-turn paths get fewer cells; left-turn paths get more.

**Phase 3 — Road-lane tracing**: from each intersection output node, follow road tiles outward — accumulating per-tile cell counts — until reaching another intersection. This produces one directed road-lane edge. Each corridor is traced from both ends, yielding exactly two directed edges per corridor.

**Phase 4 — Building maps** (inline with Phase 3): whenever the trace passes through an entrance tile, record the first cell as an entrance cell and the last as an exit cell, and populate both lookup maps.

## Routing: Multi-Target Dijkstra

A building may have multiple entrance cells (two per entrance tile). The vehicle should reach whichever is nearest. A single forward Dijkstra pass from the source handles this: all candidate destination cells are registered up front, and the pass terminates as soon as any destination is settled — the first one settled is guaranteed nearest.

Edge weight is cell count. No A* heuristic is used because graph nodes carry no spatial coordinates, so no admissible estimate is possible.

The result is an ordered list of edge identifiers plus the exact destination cell that was selected. **That cell must be stored verbatim on the vehicle.** Re-deriving it from the building's entrance map risks selecting a different entrance cell than the one the route ends at — the vehicle will never detect arrival.

If the source is already in the destination list, an empty route is returned immediately. If no destination is reachable, the result is null.

## Cell Counts and Game Feel

Three cells per straight lane tile means a four-tile road segment holds 12 vehicles per direction. At maximum velocity (5 cells/tick), a vehicle crosses that segment in 2–3 ticks — coarse enough for 6–8 ticks/sec operation, fine enough for the NS model to produce realistic stop-and-go waves.

Internal paths mirror road arcs: straight-through and right-turn get 3 cells; left-turn gets 4. Left turns are thus slightly more costly to route through — phases that block them don't just reduce throughput, they lengthen routes.

## Key Invariants and Why They Matter

| Invariant | Consequence of violation |
|-----------|--------------------------|
| Topology derived by `City.create()`, never supplied externally | A generator could produce a graph inconsistent with its own tile grid |
| Exit and entrance cells are disjoint | A spawning vehicle would immediately trigger its own arrival |
| Each road corridor produces exactly two directed edges | A missing direction makes that road one-way; a duplicate creates phantom routing shortcuts |
| Exit cells suppressed on forward edges that terminate at a dead-end tile | A vehicle spawning toward a dead-end has no valid route; departure would unconditionally abort |
| `shortestPath` destination cell must be used verbatim by the caller | Re-deriving it may select a different entrance cell; the vehicle will never arrive |
| `shortestPath` is deterministic | Non-determinism causes simulations to diverge from saved state |
| Immutable after construction | Post-build mutation silently corrupts results for all concurrent callers |
