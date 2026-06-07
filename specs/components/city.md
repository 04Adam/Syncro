# City Component

> Read `specs/core_architecture.md` first for type signatures, field definitions, and the
> `CityGenerator` interface contract. This file explains **why** the design is what it is and
> **how** any generator (hard-coded or procedural) must reason about tile layout.

---

## Why City and Topology Are Always Co-Derived

`City.create()` is the only constructor. It unconditionally calls `TopologyBuilder` and
`GaussianSpatialMap.compute()`. No caller may supply a pre-built topology.

The reason is a silent correctness failure that appears when topology and tiles are managed
independently: if a cached `TopologyGraph` is reused after a nightly expansion, the cached
nodes and edges describe road geometry that no longer matches the new tile map. Vehicles follow
routes into phantom intersections, stop at cells that now sit inside buildings, or never reach
entrance cells that moved when the edge was rebuilt. The mismatch does not throw — it produces
wrong vehicle positions silently for many ticks before the simulation state becomes incoherent.

Rebuilding unconditionally at construction is cheap: `City.create()` is called only at session
start and once per night. The hot path (every simulation tick) reads a single pre-built `City`.
There is no performance reason to cache topology separately.

---

## The Tile Grammar

A tile layout is valid when every tile correctly describes the road connections it claims **and**
every neighbouring tile corroborates that claim. `TopologyBuilder` does not validate this — it
silently drops arms that lead nowhere. The generator is responsible for producing coherent
layouts, and the rules below define what coherent means.

### Coordinate conventions

`TilePos(col, row)` with col increasing East and row increasing South.
`TilePos.step(N)` = `TilePos(col, row − 1)`. The grid is sparse: keys absent from the map
are treated as `Empty`.

### Road tile compatibility

A road tile at position P with entry arm D must have, at `P.step(D)`, a tile that accepts
traffic from `D.opposite()`. The full routing table:

| Tile | Entry → Exit |
|---|---|
| `StraightH` | W → E and E → W |
| `StraightV` | N → S and S → N |
| `TurnNE` | N → E and E → N |
| `TurnNW` | N → W and W → N |
| `TurnSE` | S → E and E → S |
| `TurnSW` | S → W and W → S |

A road tile whose exit direction faces `Empty`, `BuildingPart`, or any tile that does not
accept that entry direction is **dangling**. `TopologyBuilder.traceEdge()` returns `null` for
dangling roads. No exception is raised; the edge simply does not exist. Any building with an
entrance on a dangling road is unreachable — the departure pipeline silently skips it. The
generator must not produce dangling roads.

### Intersection arm rules

`TileType.connectedArms()` determines which arms `TopologyBuilder` will trace roads from. For
every arm D declared by the tile at P, the generator must guarantee:

1. `P.step(D)` is a road tile or another intersection tile.
2. If `P.step(D)` is a road tile, `traceEdge` can follow road tiles to some intersection Q
   that has arm `D.opposite()` in its `connectedArms()`.
3. If `P.step(D)` is directly another intersection tile Q (zero road tiles between them), Q
   must have `D.opposite()` in its `connectedArms()`. This is a valid zero-length segment.

Arms that fail rule 1 or 2 are silently ignored; no edge is created. An `IntersectionX` with
one arm pointing into empty space silently functions as a 3-way intersection in the simulation —
a confusing failure that produces no error log.

**Use `IntersectionT(missingArm = D)`** at every junction where direction D has no road.
`connectedArms()` excludes `missingArm`, making the omission explicit and correct. Never use
`IntersectionX` at a 3-way junction; do not rely on the arm being ignored silently.

### Segment length

A road segment between two intersections can be zero tiles long (intersections directly
adjacent). The meaningful range and its gameplay implications:

| Length (tiles) | Effect |
|---|---|
| 0 | Intersections share a boundary; vehicles transition between signal phases in one cell. Dense; high interaction. |
| 1 | Minimal queue space. One road tile between signals. Tight but playable. |
| 2–5 (recommended) | Natural queue depth. Vehicles can stack without spilling into the upstream intersection. Player has clear signal-timing leverage. |
| 6+ | Long free-flow stretches. Lowers intersection density per city area; the player has fewer upgrade targets per square. Appropriate for arterial roads or outer ring roads. |

### Turn tiles inside segments

A turn tile inside a segment creates an L-shaped road. It contributes `cellsRoadTurnInner` or
`cellsRoadTurnOuter` cells depending on traversal direction (see `TileType.roadCells()`). The
`LaneGeometryBuilder` in the UI layer handles turns within segments correctly, so this is
structurally valid.

**Forbidden**: a U-turn within a segment — two consecutive turn tiles that together reverse
direction (e.g., `TurnNE` at P and `TurnSW` at `P.step(E)`). `traceEdge` would trace forward
then immediately backward, producing an edge whose cells map to tiles in contradictory
directions. `cellPosIndex` and rendering would be incorrect. Verify no pair of adjacent tiles
in the same segment reverses direction.

### Bidirectional roads

Each physical road between intersections A and B produces two directed topology edges:

- A→B: traced from A's output port in direction D.
- B→A: traced from B's output port in direction `D.opposite()`.

Both edges traverse the same physical tiles in opposite order. `CellPos` values include
`edgeId`, so the two directions never conflict. The default road model is therefore two-way.

A one-way road is possible by using `IntersectionT(missingArm = D.opposite())` at one end so
that the reverse-direction arm is not declared. In practice this constrains routing
significantly and is not used in the current city.

---

## Building Placement Rules

Buildings fill the blocks between roads. Their entrances are road tiles that `TopologyBuilder`
converts into spawn and arrival cells.

### Entrance cell capacity

For each entrance tile T on edge E, `TopologyBuilder` assigns:
- **Exit cell**: the last cell of tile T's contribution to E. Vehicles spawning from the
  building depart from this cell.
- **Entrance cells**: cells 0, 1, 2… of tile T's contribution, one per building that lists T
  in its `entrances`.

A tile with N buildings on it must have at least N + 1 cells, because the exit cell must
differ from all entrance cells. Cell counts by tile type:

| Tile type | Cells | Max buildings per entrance tile |
|---|---|---|
| `StraightH` / `StraightV` | `cellsRoadStraight` = 3 | 2 |
| Turn, outer arc | `cellsRoadTurnOuter` = 3 | 2 |
| Turn, inner arc | `cellsRoadTurnInner` = 2 | 1 |

Violating this limit crashes `City.create()` with an assertion failure at construction time.

### Entrance tile adjacency

A building's `entrances` list contains road tiles. Each must be directly (N/S/E/W) adjacent
to at least one tile in `occupiedTiles`. The road tile must also be part of at least one
topology edge — i.e., it must not be dangling.

Every building must have at least one entrance in its list. Buildings with no entrances are
unreachable: the departure pipeline skips them with no error, meaning they neither generate
trips nor receive them. They consume city area without contributing to traffic.

Prefer two entrances per building on different road sides so that the building can receive
traffic from multiple approach directions. A building served by a single one-way road segment
is a bottleneck and a routing dead end on the return trip.

### Block structure

The canonical pattern:
1. A region of `BuildingPart` tiles fully enclosed by road tiles and grid boundaries.
2. One or more `Building` records whose `occupiedTiles` partition that region.
3. At least one entrance tile per building on each adjacent road side.

The region does not need to be rectangular. Any contiguous set of `BuildingPart` tiles is
valid. The constraint is that every tile in `Building.occupiedTiles` must appear in
`City.tiles` as `BuildingPart` — this is enforced by the `CityGenerator` test contract.

---

## Procedural Generation Rules

A procedural generator produces a different city on each run (using a seed). It must still
satisfy all tile grammar rules above. This section collects the additional rules that are easy
to violate during generation and hard to detect without explicit checks.

### The generation pipeline

The recommended order:

```
1. Lay the road skeleton (intersection positions and segment routes).
2. Assign tile types to every road position based on neighbours.
3. Verify arm consistency (every declared arm has a valid road trace to another intersection).
4. Fill blocks with BuildingPart tiles.
5. Place buildings and assign entrance tiles.
6. Verify entrance cell capacity (per-tile building count ≤ cellsInTile − 1).
7. Call City.create() — topology is derived automatically here.
```

Steps 3 and 6 are checks that must pass before step 7. Calling `City.create()` with a broken
layout does not throw for arm violations (they are silently dropped) but does throw for
entrance-capacity violations.

### Tile type assignment from local neighbourhood

Given that a road position P is connected in directions D₁ and D₂, the tile type is
determined entirely by those two directions:

| Connected arms | Tile type |
|---|---|
| N and S | `StraightV` |
| E and W | `StraightH` |
| N and E | `TurnNE` |
| N and W | `TurnNW` |
| S and E | `TurnSE` |
| S and W | `TurnSW` |
| 3 arms, missing D | `IntersectionT(missingArm = D)` |
| 4 arms | `IntersectionX` |
| Exactly 4 arms, roundabout preferred | `Roundabout` |

A road tile with exactly one arm (a dead end) has no valid tile type in the current model. The
generator must ensure all road positions connect in at least two directions.

### Connectivity verification

After laying the road skeleton, run a BFS from any road tile. Every other road tile must be
reachable. Disconnected road islands produce unreachable intersections in the topology — the
departure pipeline never routes to them.

### Expansion attachment points

Growth is additive: `CityExpansion.newTiles` must contain only positions absent from the
current `City.tiles`. The generator cannot upgrade a tile type (e.g., `IntersectionT` →
`IntersectionX`) via an expansion — that would require overwriting an existing key.

Two strategies for attaching growth without overwriting:

**Strategy A — Pre-baked attachment arms**: place `IntersectionX` tiles at positions intended
as future growth hooks. One arm of the X currently faces empty space and produces no edge (arm
silently ignored). When growth adds a road in that direction, the X now has all four arms
connected and no tile change is needed. The generator knows which arms are "live" and which are
"future" by design.

**Strategy B — T-intersection with reserved arm**: place `IntersectionT(missingArm = D)` at
the growth frontier. The missing arm faces the direction of future growth. When growth
connects a road in direction D, the tile at that position must change to `IntersectionX` (or
`IntersectionT` with a different missing arm). Currently `CityExpansion` has no `modifiedTiles`
field, so this strategy requires a future extension to `CityExpansion` — add
`modifiedTiles: Map<TilePos, TileType>` and apply it in `revealExpansion()` before the `+`
merge. Until that extension exists, Strategy A is the only option.

### Growth difficulty calibration

The difficulty curve is driven by two independent axes:
- **Intersection count**: each new intersection is a new signal-management responsibility.
  Adding intersections faster than the player can upgrade them creates pressure.
- **Vehicle count**: the departure pipeline scales with `vehicleCountBase + vehicleCountGrowthPerDay × day`.
  More buildings = more potential departure sources.

A growth round that adds one new intersection and two new buildings per night maintains a
roughly constant intersections-per-building ratio and produces a linear difficulty ramp. Adding
intersections without buildings (e.g., only road infrastructure) spikes signal complexity
without increasing trip volume. Adding buildings without intersections increases trip volume
without increasing the number of controllable bottlenecks. Both variations are valid design
levers.

---

## GaussianSpatialMap — Spatial Destination Bias

The `GaussianSpatialMap` is a precomputed weight table over all tile positions, used by
`VehicleDestinationSelector` to bias trips toward city-centre buildings.

### Why spatial weighting

Without spatial bias, all buildings attract trips proportional to their `BuildingType` weight
alone. Traffic distributes uniformly across city area. This misses the most important feature
of real urban traffic: downtown areas receive disproportionately more trips than the periphery
because more destinations cluster there. The Gaussian approximates this gradient with a single
tunable parameter (sigma) and no per-building data beyond position.

### Computation and sigma scaling

The weight at each tile position is the isotropic 2D Gaussian evaluated at the tile's distance
from the city bounding box centre:

```
σ = gaussianBaseSigmaTiles × (cityRadius / referenceRadiusTiles)
weight(pos) = exp(−(dx² + dy²) / (2σ²))
```

where `cityRadius = max(cityWidth, cityHeight) / 2`.

Sigma scales linearly with city radius so the spatial distribution stays consistent as the city
grows. A fixed sigma on a small city would create an extremely sharp concentration at the exact
centre (essentially, all trips go to the 1–2 most central buildings). As the city grows nightly,
sigma expands proportionally, spreading the gradient outward while still making central
buildings more attractive than peripheral ones.

At `gaussianBaseSigmaTiles = 20` and `referenceRadiusTiles = 50`, a city with radius 13 tiles
(the hardcoded starter) has `σ ≈ 5.2 tiles` — tight enough that the player quickly sees one
or two central intersections as the obvious first upgrade target. A city grown to radius 50
tiles has `σ = 20 tiles` — the weight drops to ~14% at 20 tiles from centre, maintaining a
clear centre/periphery gradient at city scale.

### Recomputation on growth

`GaussianSpatialMap.compute()` is called inside every `City.create()`, including
`revealExpansion()`. As the city's bounding box grows and shifts nightly, the Gaussian centre
and sigma update automatically. Generators do not manage the map; it is a derived product of
the tile grid.

---

## Failure Modes

| What the generator does wrong | What happens at runtime |
|---|---|
| Road tile whose exit faces Empty | `traceEdge` returns null; arm silently dropped; no edge; buildings on that arm unreachable. |
| `IntersectionX` with one arm facing Empty | Arm silently ignored; X behaves as T in the simulation; signal phase set still has 4 phases but one phase never becomes active. |
| Two turn tiles reversing direction in a segment | Edge cells map to tiles in contradictory directions; vehicle positions in `cellPosIndex` are wrong; rendering places vehicles at impossible screen positions. |
| N buildings on a tile with only N cells | `City.create()` crashes at construction with an assertion failure. |
| Building with no entrance tiles | Building never generates or receives trips; city area is wasted. |
| Expansion tile overwrites an existing tile | `revealExpansion` silently replaces the tile; topology is rebuilt from the corrupted map; vehicles previously on that intersection teleport or disappear. |
| New tiles disconnected from existing road network | `TopologyBuilder` produces isolated graph components; vehicles can never route to the new intersections. |
