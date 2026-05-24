# Feature Specification: Road Topology Graph

**Feature Branch**: `003-road-topology-graph`
**Created**: 2026-05-24
**Status**: Draft
**Input**: User description: "Topology graph — construct TopologyGraph from City, TilePos/CellPos conversion methods, and Dijkstra shortest path between two CellPos values; domain-only, fully unit-tested."

## User Scenarios & Testing *(mandatory)*

### User Story 1 — Topology Derived at City Construction (Priority: P1)

When a new `City` object is produced by any `CityGenerator` implementation, the simulation
system immediately has a fully constructed `TopologyGraph` available. The graph encodes every
road lane and internal intersection path in the city as a directed, cell-counted edge network.
From this point on, no tile-grid scanning is needed for routing or position queries; all
downstream systems work exclusively through the topology graph's interface.

**Why this priority**: The topology graph is the routing and position foundation for every
future system — vehicle pathfinding, building entrance resolution, signal-phase conflict
detection. Without a correct graph, none of those systems can be built or tested.

**Independent Test**: Construct the `TopologyGraph` from the hard-coded city returned by
`HardCodedCityGenerator`. Verify via unit tests that: (a) every intersection tile in the hard-coded
city contributes the correct number of input/output port nodes and internal path edges
(X-intersection: 12 internal paths, T-intersection: 6, Roundabout: all-paths single phase);
(b) every pair of adjacent intersections connected by road tiles is represented by exactly two
directed road-lane edges (one per direction of travel); (c) the total cell count on each road-lane
edge matches the cell-count rules (straight tile = 3 per lane; turn outer = 4, turn inner = 3).

**Acceptance Scenarios**:

1. **Given** the hard-coded city from `HardCodedCityGenerator`, **When** the `TopologyGraph`
   is constructed from it, **Then** every `IntersectionX` tile is represented by 4 input nodes,
   4 output nodes, and 12 directed internal path edges.
2. **Given** the hard-coded city, **When** the topology is inspected, **Then** every
   `IntersectionT` tile (in any rotation) is represented by 3 input nodes, 3 output nodes,
   and 6 directed internal path edges.
3. **Given** the hard-coded city, **When** the topology is inspected, **Then** every
   `Roundabout` tile is represented by the correct number of port nodes and a single set of
   simultaneously active internal paths (all green at once).
4. **Given** two adjacent intersection tiles connected by a straight road segment of N tiles,
   **When** the topology is inspected, **Then** the connecting road-lane edges each carry
   `N × 3` cells per directed lane.
5. **Given** a turn tile connecting two road segments, **When** the topology is inspected,
   **Then** the edge traversing the outer arc of that turn carries 4 cells and the edge
   traversing the inner arc carries 3 cells.

---

### User Story 2 — Building Entrance and Exit Cell Lookup, and Position Resolution (Priority: P2)

At city construction time, the topology graph precomputes two distinct sets of cells per
building entrance tile. **Exit cells** are the last cells in the direction of travel on each
directed lane through the entrance tile — these are where vehicles spawn onto the road when
departing a building. **Entrance cells** are the first cells in the direction of travel on
each directed lane through the entrance tile — these are where a vehicle is considered to have
arrived and left the road when entering a building. A straight entrance tile with 3 cells per
directed lane yields exactly two exit cells (one per lane direction) and two entrance cells
(one per lane direction). Separately, the rendering system converts any vehicle's `CellPos`
into its tile, lane, and precise position within that tile (a 0.0–1.0 progression factor)
for smooth visual interpolation.

**Why this priority**: The exit cell map (`BuildingId → List<CellPos>`) gates all vehicle
spawning; the entrance cell map (`CellPos → BuildingId`) gates all arrival detection.
The `cellPosToTileLocation` method gates all vehicle rendering. All three are blocking
dependencies for future simulation and UI branches.

**Independent Test**: For every building in the hard-coded city: (a) look up its exit cells
in the `BuildingId → List<CellPos>` map and verify the count equals 2 × (number of entrance
tiles); (b) verify each exit cell is the last cell of its directed lane within the entrance
tile; (c) for each entrance tile, verify the two corresponding entrance cells are recorded in
the `CellPos → BuildingId` map and resolve back to the correct building; (d) verify no exit
cell appears in the entrance map and no entrance cell appears in the exit map.
For every road-lane cell in the hard-coded city's topology, call `cellPosToTileLocation`
and verify it returns a `TileLocation` with progression strictly within (0.0, 1.0].

**Acceptance Scenarios**:

1. **Given** a building with one entrance tile on a straight road running east–west, **When**
   the `BuildingId → List<CellPos>` exit map is queried, **Then** the result contains exactly
   two `CellPos` values: the last cell of the eastbound lane within that tile and the last
   cell of the westbound lane within that tile.
2. **Given** the same entrance tile, **When** the `CellPos → BuildingId` entrance map is
   queried for the first cell of the eastbound lane on that tile, **Then** it returns the
   correct `BuildingId`; and the same holds for the first cell of the westbound lane.
3. **Given** both maps are populated at construction, **When** queried concurrently from
   multiple threads, **Then** all callers receive correct, consistent results with no
   observable interference.
4. **Given** any road-lane cell `CellPos` in the topology graph, **When** `cellPosToTileLocation`
   is called, **Then** the returned `TileLocation` contains the correct `TilePos`, the lane
   identifier for the directed edge, and a progression value in (0.0, 1.0] reflecting how
   far into the tile that cell sits.
5. **Given** a `CellPos` whose `EdgeId` is not present in the graph, **When**
   `cellPosToTileLocation` is called, **Then** the method returns null and does not throw.

---

### User Story 3 — Shortest-Path Route Between Two Positions (Priority: P3)

When a vehicle needs to plan a journey from its current `CellPos` to a destination `CellPos`,
the simulation queries the topology graph for the shortest path by total cell count. The
returned path is an ordered sequence of topology edges that the vehicle follows from source
to destination. If no path exists (isolated subgraph), the method communicates that clearly.

**Why this priority**: Route computation is the core of vehicle simulation (FR-008 in spec 001).
It must be correct and fast enough for many concurrent routing requests — one per vehicle
navigating the city.

**Independent Test**: Using the hard-coded city's topology graph (which is fully connected per
FR-003 in spec 002), select pairs of entrance cells from different buildings and call the
shortest-path method for each pair. Verify via unit tests that: (a) every pair of entrance
cells in the fully-connected hard-coded city yields a non-null path; (b) the path starts
at or near the source cell and ends at the destination cell; (c) the total cell count along
the returned path is less than or equal to the total cell count of any alternative route
between the same endpoints (verified for a manually computed known-shortest route in the
hard-coded city).

**Acceptance Scenarios**:

1. **Given** a source `CellPos` and a destination `CellPos` on the same edge, **When** the
   shortest-path method is called, **Then** the result contains only that edge (or the
   minimal sub-path within it), with total cell count equal to the difference in cell indices.
2. **Given** a source and destination on different edges in a fully-connected topology,
   **When** the shortest-path method is called, **Then** the result is an ordered sequence
   of edges forming a valid traversal from source to destination.
3. **Given** two disconnected subgraphs (hypothetical topology with no route between them),
   **When** the shortest-path method is called across the disconnection, **Then** the method
   returns a sentinel value indicating no path exists (null or equivalent).
4. **Given** source and destination are the same `CellPos`, **When** the shortest-path
   method is called, **Then** an empty list is returned — zero edges to traverse — and no
   error is raised.
5. **Given** multiple concurrent callers each invoking the shortest-path method with
   different source/destination pairs, **When** all queries complete, **Then** each caller
   receives a correct, consistent result with no interference between callers.

---

### Edge Cases

- What happens when a turn tile's inner-lane and outer-lane edges belong to different directed
  road-lane edges? (Each directed road-lane edge is one unidirectional lane; the inner and
  outer arcs are separate edges with different cell counts — 3 and 4 respectively — derived
  at construction time from the tile type and the direction of travel.)
- What happens if the topology graph is queried with a `CellPos` whose `EdgeId` does not
  exist in the graph? (The method returns an empty result or null; no exception is thrown.)
- What happens when a road segment connects two ports of the same intersection (a loop)?
  (The resulting edge is a valid self-loop in the graph; routing through it is possible and
  the edge weight equals the cell count of that segment.)
- What happens when the shortest-path source is on an internal intersection path (not a road
  lane)? (The source cell is treated as the starting point; the path continues from the exit
  port of that internal path edge onward.)
- What happens when the city is replaced (e.g., after nightly growth in a future branch)?
  (A new `TopologyGraph` is constructed from scratch from the new `City`; the old graph object
  is no longer referenced and is eligible for garbage collection. No incremental update of an
  existing graph is performed.)

## Requirements *(mandatory)*

### Functional Requirements

**Topology Construction**

- **FR-001**: `TopologyGraph` MUST be derived inside `City` initialization — not inside any
  `CityGenerator` implementation. `CityGenerator` implementations are responsible only for
  producing the tile grid and building registry; they MUST NOT supply, inject, or substitute
  a `TopologyGraph`. The `City` type itself MUST always trigger topology derivation from its
  own tile grid and building registry as part of its initialization, ensuring that every `City`
  object carries a topology that is consistently and deterministically derived from its data,
  regardless of which generator produced it.
- **FR-001a**: Once constructed, `TopologyGraph` MUST be fully immutable. No field or
  precomputed index may be mutated after `City` initialization completes.
- **FR-002**: Topology construction MUST scan all intersection tiles in the city grid and
  create typed input/output port nodes for each connected cardinal side, following the
  port model from spec 001: `IntersectionX` produces 4 input + 4 output nodes and 12 directed
  internal path edges; `IntersectionT` (in any rotation) produces 3 input + 3 output nodes
  and 6 directed internal path edges; `Roundabout` produces the appropriate input/output nodes
  for each connected side with all internal paths forming a single simultaneously-active set.
- **FR-003**: Topology construction MUST trace directed road-lane edges between adjacent
  intersection port nodes by following contiguous sequences of road tiles (`StraightH`,
  `StraightV`, `TurnNE`, `TurnNW`, `TurnSE`, `TurnSW`). Each road corridor between two
  intersection ports MUST be represented as exactly two directed edges (one per direction of
  travel).
- **FR-004**: The cell count of each edge MUST be derived from the tile types that edge spans,
  as specified in spec 001 (FR-057): straight road tile = 3 cells per lane; turn tile outer
  lane = 4 cells; turn tile inner lane = 3 cells. These counts MUST be determined at
  construction time solely from `TileType` values; no runtime configuration or override is in
  scope for this branch.
- **FR-005**: All topology construction logic MUST reside in the `domain` module. No app-layer,
  UI-layer, or platform-specific code may participate in construction. `CityGenerator`
  implementations MUST be limited to producing tile grids and building registries; the
  topology construction algorithm is not a concern of any generator.

**Building Entrance Maps and Position Resolution**

- **FR-006**: At construction time, `TopologyGraph` MUST derive and store two precomputed maps
  from the city's building registry and the entrance tiles in `Building.entrances`. Building
  entrance tiles are always straight road tiles whose road direction is parallel to the
  building's adjacent side wall. For each directed lane passing through an entrance tile:
  - The **first cell** of that lane within the tile (in the direction of travel) is an
    **entrance cell** — the cell at which an arriving vehicle is considered to have left the
    road and entered the building.
  - The **last cell** of that lane within the tile (in the direction of travel) is an
    **exit cell** — the cell at which a departing vehicle appears on the road when leaving
    the building.
  A straight entrance tile with 3 cells per directed lane produces exactly 2 entrance cells
  and 2 exit cells (one of each per lane direction). The two required maps are:
  (a) **Exit map** (`BuildingId → List<CellPos>`): maps each building to all its exit cells
  across all its entrance tiles. Used by the simulation to select a spawn cell when a vehicle
  departs a building. For a building with N entrance tiles, this list contains 2N exit cells.
  (b) **Entrance map** (`CellPos → BuildingId`): maps each entrance cell to its building.
  Used by the simulation to detect vehicle arrival — a vehicle occupying a cell present in
  this map has reached the corresponding building.
  Exit cells MUST NOT appear in the entrance map; entrance cells MUST NOT appear in the exit
  map. Both maps MUST support O(1) lookup.
- **FR-007**: `TopologyGraph` MUST expose a method `cellPosToTileLocation(CellPos)` that
  returns a `TileLocation` for any road-lane cell. A `TileLocation` contains:
  (a) the `TilePos` of the tile that cell physically occupies;
  (b) the `EdgeId` of the road-lane edge the cell belongs to, identifying which directed lane
  through that tile the cell is on and allowing the rendering layer to look up the edge's
  full geometric path;
  (c) a progression factor (Float, range (0.0, 1.0]) indicating how far into the tile the cell
  sits along the lane's geometric path, where values near 0.0 are tile entry and 1.0 is tile exit.
  This information enables rendering systems to compute smooth vehicle positions without
  additional graph queries. The method MUST execute in O(1) time using a precomputed index
  built at construction. For a `CellPos` whose `EdgeId` does not exist in the graph, the method
  MUST return null.

**Shortest-Path Computation**

- **FR-008**: `TopologyGraph` MUST expose a method that accepts a source `CellPos` and a
  destination `CellPos` and returns the shortest path between them. Shortest path is defined
  as minimising total cell count across all traversed edges. The returned value MUST be an
  ordered `List<EdgeId>` — the caller traverses each referenced edge's cells in sequence to
  follow the full path. If no path exists, the method MUST return null.
- **FR-009**: The shortest-path algorithm MUST be Dijkstra's algorithm operating on the
  topology graph with per-edge weights equal to each edge's cell count. No heuristic
  (A*) is required for this branch.
- **FR-010**: For a source and destination on the same edge, the shortest-path method MUST
  return a path that reflects traversal within that single edge without unnecessary detours.
- **FR-011**: The shortest-path method MUST be deterministic: identical inputs always produce
  identical outputs. No random tie-breaking is permitted.

**Thread Safety**

- **FR-012**: All public methods of `TopologyGraph` — topology construction aside, which is
  single-threaded — MUST be safe to call concurrently from multiple threads without external
  synchronisation. The immutability of the graph data (precomputed at construction, never
  mutated) MUST be the mechanism guaranteeing thread safety. No locks, mutexes, or
  synchronisation primitives are required or permitted on query paths.

**Testing**

- **FR-013**: Every public behaviour of `TopologyGraph` — construction correctness, conversion
  methods, and shortest-path computation — MUST be covered by domain unit tests runnable via
  `./gradlew :domain:check` with no UI, platform, or app-layer dependencies.

### Key Entities

- **TopologyGraph**: The central domain component for routing and position resolution.
  Constructed from a `City` and immutable thereafter. Contains all directed topology edges
  (road lanes and internal intersection paths) indexed by `EdgeId`; a precomputed
  `CellPos → TileLocation` index for rendering; an exit map (`BuildingId → List<CellPos>`)
  of vehicle spawn cells per building; an entrance map (`CellPos → BuildingId`) for vehicle
  arrival detection. Exposes three public capabilities: building exit/entrance lookup,
  `cellPosToTileLocation`, and shortest-path computation. All public methods are thread-safe
  by virtue of immutability.
- **TopologyNode**: Represents one directional port of an intersection tile — either an input
  port (vehicles arriving from a road lane) or an output port (vehicles departing to a road
  lane). Identified by the intersection's `TilePos` and the cardinal direction of the
  connected road. Serves as the graph vertex for Dijkstra traversal.
- **TopologyEdge**: A single directed edge in the topology graph. Two subtypes: a **road-lane
  edge** spanning a sequence of road tiles between two intersection ports, and an **internal
  path edge** confined to a single intersection tile connecting an input port to an output
  port. Carries an `EdgeId`, an ordered sequence of Nagel–Schreckenberg cells (fixed count
  from tile types), and a reference to its head and tail `TopologyNode`.
- **TileLocation**: The return value of `cellPosToTileLocation`. Carries the `TilePos` of
  the tile a cell occupies, the `EdgeId` of the road-lane edge the cell belongs to (uniquely
  identifying the directed lane through that tile and linking to the edge's geometry), and a
  progression factor (Float, (0.0, 1.0]) indicating position along the lane's geometric path
  within that tile. Used by the rendering layer to interpolate vehicle positions between
  simulation ticks without additional graph queries.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: The `TopologyGraph` is constructed from the hard-coded city in under 500
  milliseconds on a reference development machine, supporting the expectation that topology
  derivation (triggered at each city construction, approximately every 3 in-game minutes)
  does not meaningfully delay session resumption.
- **SC-002**: Building entrance map lookups (in both directions) and `cellPosToTileLocation`
  queries each return in constant time with no per-query graph traversal, confirmed by the
  precomputed-index implementation verified in unit tests.
- **SC-003**: A shortest-path query between any two entrance cells in the hard-coded city
  (which is fully connected) always returns a valid, non-null path. This is verified by a
  unit test that exercises all pairs of building entrance cells from the hard-coded city.
- **SC-004**: All TopologyGraph behaviours (construction, conversion, shortest path) are
  exercised by automated unit tests that pass within the `:domain:check` Gradle task with
  no UI, platform, or app-layer involvement.
- **SC-005**: For every road-lane `CellPos` in the hard-coded city's topology graph,
  `cellPosToTileLocation` returns a non-null `TileLocation` with progression strictly within
  (0.0, 1.0]. For every building in the hard-coded city, the exit map contains 2 × (entrance
  tile count) exit cells and the entrance map contains 2 × (entrance tile count) entrance
  cells; no cell appears in both maps. Both invariants are verified by a unit test iterating
  all road-lane edges and all building entrance tiles.

## Assumptions

- `City` initialization always produces a complete `TopologyGraph` from its tile grid and
  building registry. `CityGenerator` implementations provide only the tile grid and buildings;
  topology is never their responsibility. Graph construction does not need to handle partially
  constructed or malformed cities — generators are assumed to produce valid, fully connected
  tile grids (as required by spec 002 FR-003).
- City growth (adding new tiles nightly) is handled by constructing a fresh `TopologyGraph`
  from the new `City`; incremental graph updates are out of scope for this branch.
- Internal intersection path edges encode only the fixed structural paths determined by tile
  type and rotation; signal phases (which paths are green at any moment) are a concern of
  the simulation layer, not the topology graph.
- Roundabouts are modelled as described in spec 001: one signal phase with all internal paths
  simultaneously active; no conflict matrix. This is reflected in the topology edges produced
  during construction but does not affect shortest-path computation.
- The Dijkstra implementation uses edge cell count as edge weight. Per-edge weight overrides
  (e.g., for speed-limit road upgrades from spec 001 FR-037) are deferred to a future branch.
- The shortest-path method takes `CellPos` arguments. When routing a vehicle to a building,
  callers select a destination cell from the exit map (`BuildingId → List<CellPos>`); no
  public `TilePos`-to-`CellPos` conversion method is needed or provided.
- Orchestration of concurrent shortest-path computation (e.g., dispatching many vehicle route
  calculations in parallel) is out of scope for this branch; only the thread-safety of the
  query methods themselves is required here.
- All domain unit tests for this branch use the hard-coded city from `HardCodedCityGenerator`
  as the primary test fixture, supplemented by small synthetic topologies constructed
  directly in tests for targeted edge-case coverage.

## Clarifications

### Session 2026-05-24

- Q: What should the shortest-path method return — edge identifiers the caller uses to look up cells, a flat list of all cells, or a structured path object? → A: `List<EdgeId>`. The caller traverses each referenced edge's cells in sequence. A flat cell list would be large and redundant; a structured type is out of scope. When no path exists, the method returns null.
- Q: Should `tilePosToCellPos` be a public method, or replaced with a more purpose-specific construct? → A: Replaced by two precomputed maps inside `TopologyGraph`: `BuildingId → List<CellPos>` (for vehicle destination selection) and `CellPos → BuildingId` (for arrival detection). `tilePosToCellPos` is an internal construction helper only and is not part of the public API.
- Q: What should `cellPosToTileLocation` return, and is it needed publicly? → A: Yes, it remains public. It returns a `TileLocation` — containing `TilePos`, a lane identifier, and a Float progression factor (0.0–1.0) — so the rendering layer can compute smooth vehicle positions within a tile without additional graph queries.
- Architecture decision: `TopologyGraph` derivation is owned by `City` initialization, not by any `CityGenerator` implementation. `CityGenerator.generate()` (spec 002 FR-001) returns a `City`, but generators supply only the tile grid and building registry; `City` always derives its `TopologyGraph` from those inputs during initialization using fixed domain logic. This ensures topology is consistent and deterministic regardless of which generator produced the city layout, and no generator can provide, substitute, or bypass topology construction.
- Q: What type is the lane identifier in `TileLocation`? → A: `EdgeId` of the road-lane edge. It uniquely identifies the directed lane through the tile and lets the rendering layer look up the edge's full geometry. Since `CellPos` already carries `EdgeId`, `TileLocation` is self-contained without requiring the caller to retain the original `CellPos`.
- Q: What should `shortestPath(from, to)` return when `from == to`? → A: An empty list `[]`. The vehicle is already at its destination; zero edges need to be traversed. Returning a single-element list would force callers to special-case the trivial path and could cause a vehicle to re-traverse its current edge.
- Q: Which cells on a road-lane edge's entrance tile become entrance/exit cells in the topology maps? → A: For each directed lane through a straight entrance tile, the **first cell** in the direction of travel is the entrance cell (stored in `CellPos → BuildingId`; marks vehicle arrival) and the **last cell** in the direction of travel is the exit cell (stored in `BuildingId → List<CellPos>`; marks vehicle spawn point). A straight tile with 3 cells per directed lane yields 2 entrance cells and 2 exit cells per entrance tile (one of each per lane direction). No cell may appear in both maps.
