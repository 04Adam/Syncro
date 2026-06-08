# feat/city-generation — Feature Spec

> Living document for branch `feat/city-generation`. Describes only what is *changing* from the
> current codebase and `core_architecture.md`. Read `core_architecture.md` first.

---

## Goal

Add `ProceduralCityGenerator` — a deterministic, seeded city generator that becomes the default
at the injection site. `HardCodedCityGenerator` is **retained** in the codebase as a test
fixture and is not removed. The new generator:
1. Produces the starting city for a session from a seed.
2. Evolves the city each night via additive growth, tile promotions, and occasional regional
   reconstruction.

Layer scope: `domain/` for all generator logic; `app/DayCycleOrchestrator` for vehicle
redistribution on building removal.

---

## Research Questions — All Resolved

All four algorithm questions have been researched and decided. Findings are in §Decisions below.

| # | Question | Decision |
|---|---|---|
| R1 | Initial layout algorithm | Enhanced R1: arterial pre-sketch + frontier extension |
| R2 | Nightly expansion attachment | Re-derived growth hooks from tile map each night (no persistent state) |
| R3 | Reconstruction interior patterns | Arterial consolidation |
| R4 | CityExpansion rename/structure | Unified `CityEvolution` type (additive + modify + remove) |
| R5 | Building type distribution ratios | See §Decisions → R5 |

---

## Decisions

### R1 — Initial layout: arterial pre-sketch + frontier extension

Generation runs in two passes. The pre-sketch establishes a hierarchical skeleton; the
frontier-extension pass fills in the local street network branching from it.

**Pass 1 — Arterial pre-sketch**

Lay 1–2 straight arterial corridors through the city centre before any frontier-extension
begins:

1. Choose the city's target bounding box from `BalanceConfig` (or derive it from the minimum
   intersection count × average segment length).
2. Lay one horizontal arterial corridor and one vertical arterial corridor, both passing
   through or near the bounding-box centre. Each corridor is a straight run of `StraightH` /
   `StraightV` tiles; the crossing tile becomes `IntersectionX`.
3. Place `IntersectionX` tiles at each end of each corridor arm (the four boundary points). Tag
   all open arms of these corner intersections as growth hooks for Pass 2.

The crossing `IntersectionX` at the city centre is guaranteed to exist after Pass 1. This
anchor intersection is the primary greenway target — the player will upgrade it first.

**Pass 2 — Frontier extension**

Maintain a `frontier` set of `IntersectionX`/`IntersectionT` tiles that have at least one open
arm. Seed the frontier from the arterial endpoint intersections produced in Pass 1. Each
iteration:

1. Pick a frontier tile, weighted toward quadrants of the bounding box that are
   under-populated (fewest existing intersections in that quadrant) to keep growth isotropic.
2. Pick one open arm direction from that tile.
3. **Cross-street scan**: examine each intermediate position `p = h.pos.step(h.dir, i)` for
   `i ∈ 1..L` before placing any tiles:
   - If `p` is empty: will receive a straight segment tile (`StraightH` or `StraightV`).
   - If `p` holds the perpendicular straight tile (StraightV for an E/W extension, StraightH
     for an N/S extension): mark `p` as a cross-street — it will be promoted to `IntersectionX`
     instead of the normal segment tile.
   - If `p` holds any other tile type: discard hook, continue the outer loop.
4. Place segment tiles at empty intermediate positions; place `IntersectionX` at cross-street
   positions. Place a new `IntersectionT` or `IntersectionX` at the terminal position, register
   its open arms in the frontier.
5. **Source tile update (Option B)**: after placing the segment and terminal, recompute the type
   of `h.pos` from its actual current neighbours:
   ```kotlin
   val backed = CardinalDir.entries.filter { dir ->
       tiles[h.pos.step(dir)]?.let { it.isRoadTile() || it.isIntersectionTile() } == true
   }.toSet()
   if (backed.isNotEmpty()) tiles[h.pos] = inferTileType(backed)
   ```
   This keeps `h.pos` accurately typed throughout Pass 2 — no `IntersectionX` endpoint silently
   retains dangling arms until the strip pass. Because source tile demotions (e.g.
   `IntersectionX` → `TurnNE` when a single hook is extended) are visible to the loop count
   immediately, the loop exits when the tile map already represents the post-strip topology
   intersection count.
6. Continue until `initialMinIntersections` is satisfied.

Every tile type along each segment is assigned from the neighbourhood lookup table. Dead ends
cannot arise because the rule "never extend a segment unless both endpoints are intersections"
is enforced structurally.

If the post-generation BFS connectivity check fails, restart with a salted seed
(`seed + retryCount`) — never patch a disconnected layout.

**Result**: 2–3 `IntersectionX` tiles cluster in the centre (short segments, high interaction,
obvious first upgrade target); periphery intersections are naturally `IntersectionT` with longer
free-flow segments. Cross-streets between perpendicular segments produce additional `IntersectionX`
tiles in the interior naturally. The centre/periphery gradient emerges without L-system
complexity or grid-snapping logic.

---

### R2 — Nightly expansion: re-derived growth hooks

Growth hooks are re-derived from the live tile map on every `generateEvolution()` call — no
persistent generator state required. Any road or intersection tile with an unconnected direction
facing empty space qualifies. Formally, `GrowthHook(pos, dir)` is valid when:

- `tiles[pos]` is a traversable tile (not `BuildingPart` or `Empty`).
- `dir !in tiles[pos].allConnectedArms()` — the direction is not currently connected by the tile.
- `tiles[pos].step(dir) !in tiles` — the adjacent position in that direction is empty.

This covers all naturally arising boundary tile types:

| Tile type | Growth directions |
|---|---|
| `StraightH` | N, S |
| `StraightV` | E, W |
| `TurnNE` | S, W |
| `TurnNW` | S, E |
| `TurnSE` | N, W |
| `TurnSW` | N, E |
| `IntersectionT(missingArm=D)` | D only |
| `DeadEnd(closedSide=D)` | D and its 2 perpendiculars (all non-connected directions) |
| `IntersectionX` | (none — all arms connected) |

"Buildings in the way" is handled naturally by the cross-street scan: `BuildingPart` is not a
perpendicular straight tile, so any occupied intermediate position that is not a perpendicular
straight blocks the extension and causes the hook to be skipped.

Re-deriving hooks each night from the tile map (rather than maintaining a frontier in generator
state) means the hook set is always consistent with the current city, survives
save/load cycles without any state restoration, and automatically reflects changes from
reconstruction.

Hook selection uses the same quadrant-weighted pick as Pass 2: hooks from the least-populated
quadrant of the bounding box are preferred to keep city growth isotropic over time.

### R3 — Reconstruction: arterial consolidation

The cleared region is regenerated as a network of `StraightH`/`StraightV` corridors connecting
all boundary entry points (intersection arms that faced inward before clearing):

1. Collect required boundary entry points (intersection arms that pointed into the cleared region).
2. Route one horizontal corridor through every N/S boundary entry point; one vertical corridor
   through every E/W entry point. Every H-V crossing becomes an `IntersectionX`.
3. Boundary entry points not on a natural corridor alignment are connected by a short
   straight + turn stub to the nearest corridor.
4. Verify BFS connectivity of the new interior to the surviving network. If any boundary
   intersection remains unreachable, add a direct stub and retry.

**Building type shift**: at least one block inside the cleared region is converted toward
commercial use. The block closest to the Gaussian centre → `Office`; mid-distance blocks →
`ShoppingMall`. One conversion per reconstruction. This creates a detectable morning-rush shift
at the newly placed arterial intersections, giving the player a reason to upgrade them quickly.

### R5 — Building type distribution

**Initial city targets** (≥ 8–12 buildings total):

| Type | Initial count |
|---|---|
| Residential | 4 |
| Office | 2 |
| ShoppingMall | 1 |
| MultiLevelGarage | 1 |
| CarDealership | 1 |

A 2:1 residential-to-office ratio produces a concentrated but non-trivial morning rush. One
dealership is permanent (adding a second before day 5 would double vehicle introduction rate
faster than the difficulty curve intends).

**Per-night growth** — represented as an integer count (added every night) or a probability
(Bernoulli trial per night for types added less often):

| Type | BalanceConfig field | Default |
|---|---|---|
| Residential | `newResidentialPerNight: Int = 1` | 1 |
| Office | `newOfficeProbabilityPerNight: Float` | `0.5f` (≈ every 2 nights) |
| ShoppingMall | `newShoppingMallProbabilityPerNight: Float` | `0.33f` (≈ every 3 nights) |
| MultiLevelGarage | `newGarageProbabilityPerNight: Float` | `0.25f` (≈ every 4 nights) |
| CarDealership | (none) | 0 (one permanent) |

Probabilities are evaluated as Bernoulli trials using the session `Random` each night. This is
consistent with the existing departure-probability pattern in `VehicleDepartureScheduler`.

**Placement rule (initial generation)**: `Office` and `ShoppingMall` are placed in the blocks
closest to the city centre (smallest `dx² + dy²` from bounding box centre). `Residential`
buildings are placed at the periphery (largest `dx² + dy²`).

**Placement rule (nightly growth)**: candidates span all currently available buildable areas —
both newly opened blocks and previously available but unfilled blocks. Candidates are ranked with
a two-key sort: **BFS distance from the new tile set** (ascending, primary) then **dist² from
city centre** (ascending for commercial, descending for Residential, secondary). This makes the
algorithm eager to fill areas immediately around the new road segment while gracefully falling
back to older available areas when the new growth band is too narrow or already full. The BFS
for new-tile distance seeds from `newTiles.keys` and expands into eligible buildable tiles,
bounded by `buildingBlockDepth`.

When `newTiles` is empty (no road growth this night), the new-tile distance is uniform across
all candidates and the secondary city-centre sort dominates — commercial buildings still drift
inward and Residential outward.

---

## Interface Changes

### 1. Seed Threading (cross-cutting, scoped to this branch)

`SessionState.randomSeed: Long` exists but is not yet threaded consistently into every domain
component that uses randomness. For full session replay (serialize → rerun → same result), all
random decisions must trace back to this seed reproducibly.

**Threading model**: the app layer creates a single `kotlin.random.Random(randomSeed)` at
session start and advances it sequentially through every operation that consumes randomness
within a tick. This means replay requires re-running from tick 0, not seeking to a tick — which
is sufficient for the goal of debuggable determinism.

**For `CityGenerator` specifically**: the generator receives a `kotlin.random.Random` for each
call. The constraint in `core_architecture.md` ("MUST NOT call Random") changes to:

> MUST use only the injected `Random`. MUST NOT instantiate its own `Random` or call
> `kotlin.random.Random.Default`.

The exact threading choice — method parameter (`generate(random)`) vs. constructor injection
(`ProceduralCityGenerator(random)`) — does not affect the semantics described in this spec and
will be resolved during implementation.

### 2. CityEvolution (replaces CityExpansion)

`CityExpansion` is renamed `CityEvolution` and gains modification and removal fields to support
tile promotions and reconstruction. `City.revealExpansion()` is renamed `City.applyEvolution()`.

> **Draft contract**
>
> ```kotlin
> data class CityEvolution(
>     val id: String,
>     val newTiles: Map<TilePos, TileType>,
>     val newBuildings: List<Building>,
>     val modifiedTiles: Map<TilePos, TileType>,     // positions already in City.tiles; promote T→X, Turn→Intersection, etc.
>     val removedTiles: Set<TilePos>,                // cleared by reconstruction; applied before newTiles
>     val removedBuildings: Set<BuildingId>,         // buildings cleared by reconstruction
>     val removedIntersections: Set<IntersectionId>, // reserved for economy-branch refund hook; always populated even before that branch
> ) {
>     companion object {
>         fun empty(id: String = "") = CityEvolution(
>             id, emptyMap(), emptyList(), emptyMap(), emptySet(), emptySet(), emptySet()
>         )
>     }
> }
> ```
>
> Apply order inside `City.applyEvolution()`:
> 1. Remove `removedTiles` keys from current tile map.
> 2. Overwrite with `modifiedTiles` (promotions on surviving tiles).
> 3. Merge in `newTiles` (additive growth; positions not in current map).
> 4. Remove `removedBuildings` from building map; add `newBuildings`.
> 5. Call `City.create()` — topology rebuilt unconditionally.
>
> **Constraint**: `newTiles` keys MUST NOT overlap with current `City.tiles` keys (excluding
> anything in `removedTiles`). `modifiedTiles` keys MUST all be present in current `City.tiles`
> (after step 1). Violations are programmer errors; assert at apply time.

### 3. Updated CityGenerator Interface

> **Draft contract**
>
> **Layer boundary**: `domain` (defines interface and all implementations)
> **Module**: `domain/src/commonMain/kotlin/syncro/domain/city/`
>
> **What**: Produces a `City` for session start and a `CityEvolution` for each nightly
> evolution. **Why**: Decouples the generation strategy from all callers; any implementation
> (hard-coded, procedural, test fixture) is substitutable at the injection site.
>
> ```kotlin
> interface CityGenerator {
>     fun generate(random: Random): City
>     fun generateEvolution(current: City, random: Random): CityEvolution =
>         CityEvolution.empty()
> }
> ```
>
> **Constraints** (updated from core_architecture.md):
> - `generate()` MUST be deterministic: same `Random` state → equivalent City.
> - `generate()` MUST use only the injected `Random`; MUST NOT call `System.*Time*` or network.
> - The returned `City` MUST have a fully derived `TopologyGraph`, non-empty `buildings`, and
>   all road tiles BFS-connected.
> - Every `Building.occupiedTiles` entry MUST correspond to a `BuildingPart` tile.
> - Every `Building.entrances` entry MUST be a road tile directly adjacent to the building footprint.
> - `generateEvolution()` MUST NOT mutate `current`.
> - `generateEvolution()` MUST produce a `CityEvolution` that, after `City.applyEvolution()`,
>   satisfies the connectivity invariant (see §Connectivity Invariant).

`HardCodedCityGenerator` keeps its existing layout and ignores `random` — it is deterministic
by construction. It gains the new method signatures only.

### 4. `isStraightRoadTile` helper + entrance constraint

> **Draft constraint** (to be promoted to `core_architecture.md` on graduation)

Building entrances and exits MUST be placed only on straight road tiles (`StraightH` or
`StraightV`). Turn tiles are `isRoadTile() == true` but a driveway entering a curve has no
physical meaning and looks wrong in the renderer.

Add a helper to `TileType.kt` in `domain/`:

```kotlin
fun TileType.isStraightRoadTile(): Boolean =
    this == TileType.StraightH || this == TileType.StraightV
```

**Usage**:
- `placeBuildings` entrance filter: `tiles[p]?.isStraightRoadTile() == true` (replaces the
  current `isRoadTile()` guard).
- `findBuildableAreas` frontage: a tile is frontage only if it is adjacent to at least one
  `isStraightRoadTile()` tile. Tiles adjacent exclusively to turns, intersections, or dead ends
  are **not** frontage and therefore not eligible for building placement.

**What changes**:
- `TileType.kt`: add `isStraightRoadTile()`. *(implemented)*
- `ProceduralCityGenerator.findBuildableAreas`: restrict frontage to tiles with a straight
  road neighbour. *(implemented)*
- `ProceduralCityGenerator.placeBuildings`: update entrance filter. *(implemented)*
- `core_architecture.md` constraint (line ~825): tighten from "road tile" to "straight road
  tile" on graduation.

**Future work** (not yet implemented — address in a dedicated follow-up):
- `HardCodedCityGenerator`: audit that all declared `Building.entrances` are `isStraightRoadTile()`
  tiles; fix any that sit on turns or intersections.
- `TopologyBuilder`: add a `check` (or validation utility) that every `Building.entrances` entry
  satisfies `isStraightRoadTile()`, so the constraint is enforced at topology-build time for all
  generators, not just `ProceduralCityGenerator`.

### 5. BalanceConfig Additions

> **Draft: new fields**
>
> ```kotlin
> // Initial city minimums
> val initialMinIntersections: Int = 9,
> val initialMinXIntersections: Int = 1,
> val initialMinResidential: Int = 3,
> val initialMinDealerships: Int = 1,
> val initialMinFunctional: Int = 2,              // Office + ShoppingMall combined
>
> // Nightly additive growth
> // Int fields: added every night; Float fields: Bernoulli trial probability per night
> // newIntersectionsPerNight documents the intended rate (1 is optimal); generateEvolution
> // does not loop over it — it always extends exactly one hook per night. See EC-5.
> val newIntersectionsPerNight: Int = 1,
> val newResidentialPerNight: Int = 1,
> val newOfficeProbabilityPerNight: Float = 0.5f,     // ≈ every 2 nights
> val newShoppingMallProbabilityPerNight: Float = 0.33f, // ≈ every 3 nights
> val newGarageProbabilityPerNight: Float = 0.25f,    // ≈ every 4 nights
>
> // Reconstruction
> val reconstructionProbabilityPerNight: Float = 0.1f,
> ```
>
> `newTilesPerNight: Int` is **removed**. All call-sites updated in this branch.
>
> Float probability fields are Bernoulli trials evaluated with the session `Random` each night —
> consistent with `VehicleDepartureScheduler.schedule()`. CarDealership is never added after
> initial generation (one permanent).

---

## Initial City Generation

### Contract

The generator MUST produce a city satisfying every row of this table before calling
`City.create()`:

| Constraint | Source |
|---|---|
| ≥ `initialMinIntersections` intersections total | BalanceConfig |
| ≥ `initialMinXIntersections` of type `IntersectionX` | BalanceConfig |
| ≥ `initialMinResidential` Residential buildings | BalanceConfig |
| ≥ `initialMinDealerships` CarDealership buildings | BalanceConfig |
| ≥ `initialMinFunctional` Office + ShoppingMall buildings | BalanceConfig |
| All road tiles BFS-reachable from any road tile | structural |
| No intersection has a declared arm that traces to nothing | structural |
| All `Building.entrances` are road tiles adjacent to the building footprint | structural |
| Entrance-cell capacity: ≤ (cellsInTile − 1) buildings per entrance tile | structural |

### Generation pipeline

```
1a. Pass 1: arterial pre-sketch — lay H and V corridors through city centre; place IntersectionX
    at the crossing and at each corridor endpoint; tag 12 endpoint open arms as growth hooks
    (3 per endpoint, all non-inward).
1b. Pass 2: frontier extension — branch from growth hooks until initialMinIntersections
    satisfied, with cross-street promotion when a segment crosses a perpendicular straight tile
    and source tile update (Option B) after each extension.
1c. Re-typing pass: correct stale tile types left by Pass 2 ordering effects; see S2-4.25.
2.  Strip pass: iteratively strip intersection tiles whose declared arms fail
    armTracesToIntersection until stable; see S2-4.5.
3.  Validation gates: arm consistency check (safety net), then minimum count checks:
    initialMinIntersections and initialMinXIntersections on the stripped tile map.
4.  Fill enclosed blocks with BuildingPart tiles.
5.  Place Building records (commercial near centre, Residential at periphery); assign
    entrance tiles; verify entrance-cell capacity.
6.  City.create() — topology derived automatically.
```

Steps 3 and 5 are validation gates that MUST pass before step 6. If either fails, the
generator MUST retry with a different Random draw (not silently ignore the violation).

---

## Nightly Evolution

### Additive growth

Each night the generator re-derives **growth hooks** from the live tile map. A growth hook
`(pos, dir)` satisfies:
- `tiles[pos]` is a traversable tile (not `BuildingPart` or `Empty`).
- `dir !in tiles[pos].allConnectedArms()` — the direction is not currently connected.
- `pos.step(dir) !in tiles` — empty space in that direction.

Every road and intersection tile type can contribute hooks via its unconnected directions:
`StraightH` contributes N and S hooks; `StraightV` contributes E and W; Turn tiles contribute
their two non-connected directions; `IntersectionT(missingArm=D)` contributes one hook in
direction D; `DeadEnd(closedSide=D)` contributes one hook in direction D. `IntersectionX`
contributes no hooks (all arms connected).

The generator selects one hook per night using the same quadrant-weighted pick as Pass 2
(prefer hooks from the least-populated quadrant of the bounding box), then extends a 2–4 tile
road segment from it, using the same cross-street scan as Pass 2:

- Empty intermediate positions receive a straight segment tile.
- A perpendicular straight tile at an intermediate position is promoted to `IntersectionX`
  (cross-street).
- Any other occupied intermediate position blocks the extension; the generator picks the next
  candidate hook.

The terminal position receives a new `IntersectionT` or `IntersectionX` derived from its
actual neighbours, augmented to at least 3 arms (same logic as Pass 2).

If no valid extension exists across all hooks (every candidate is blocked), `generateEvolution()`
returns `CityEvolution.empty()` — growth is silently skipped for that night.

### Promotion detection

After placing new tiles, the generator builds a combined tile map
(`combinedTiles = current.tiles + newRoadTiles`), runs `retypeAll(combinedTiles)` and then
`stripDanglingArms(combinedTiles)`. Comparing the result against `current.tiles` cleanly
separates the two evolution sets:

- `modifiedTiles` = positions present in `current.tiles` whose type changed in `combinedTiles`.
- `newTiles` = positions in `combinedTiles` not present in `current.tiles`.

This means the hook tile's promotion is captured automatically: when a `StraightH` at `pos`
gains a new road neighbour in direction N, `retypeAll` re-infers it as
`IntersectionT(missingArm=S)` and the comparison emits `pos → IntersectionT(missingArm=S)` into
`modifiedTiles`. No special-casing per hook type is needed.

Full promotion table (all rows arise from `retypeAll`; none require manual handling):

| Original tile | Condition for promotion | New tile |
|---|---|---|
| `StraightH` | road added from N or S | `IntersectionT(missingArm = opposite side)` |
| `StraightV` | road added from E or W | `IntersectionT(missingArm = opposite side)` |
| `TurnNE/NW/SE/SW` | road added in a non-connected direction | `IntersectionT` or `IntersectionX` |
| `IntersectionT(missingArm=D)` | road added in direction D | `IntersectionX` |
| `DeadEnd(closedSide=D)` | road added in direction D | `StraightH/V` or `Turn*` |

**Signal tier preservation on T→X promotion**: `IntersectionId` is keyed by `TilePos`
(`IntersectionId(tilePos)`). Because the tile position does not change, the existing
`SessionState.intersectionControl[id]` entry is automatically retained after topology rebuild —
no app-layer migration needed.

**New-intersection promotions** (road tile → intersection): no prior `IntersectionControl`
exists. `DayCycleOrchestrator` treats these the same as new intersections from additive growth.

### Building placement during nightly growth

Buildings are placed into all currently available buildable areas — both newly opened blocks
adjacent to the new segment and previously available but unfilled blocks from earlier nights.
Candidates are ranked with a two-key sort:

1. **BFS distance from `newTiles.keys`** (ascending, primary) — positions directly adjacent to
   the new road get priority.
2. **dist² from bounding-box centre** (ascending for commercial types, descending for
   Residential, secondary) — commercial drifts inward, Residential outward.

The BFS for new-tile distance seeds from `newTiles.keys`, expands into eligible buildable tiles,
and is bounded by `buildingBlockDepth`. When `newTiles` is empty (no road growth this night),
new-tile distance is uniform and the secondary sort dominates.

Per-type counts are evaluated after road layout is complete using Bernoulli trials per
`BalanceConfig` probabilities. If a given type's trial fires but no valid candidate frontage tile
exists, that type is silently skipped for the night.

### Reconstruction

Each night, after computing additive growth and promotions, the generator draws a Bernoulli
trial with probability `reconstructionProbabilityPerNight`.

When triggered:

1. **Region selection**: select a contiguous rectangular tile region biased toward the city
   centre (weighted by `GaussianSpatialMap` values). The region MUST NOT cover all `Residential`
   buildings — at least one Residential building outside the region must survive. If no valid
   region exists (city is too small), skip reconstruction for this night.
2. **Clearing**: all tiles and buildings in the region go into `removedTiles`, `removedBuildings`,
   `removedIntersections`. All `IntersectionId` values of removed intersections are recorded in
   `removedIntersections` even before the economy branch exists.
3. **Boundary entry points**: collect every intersection arm that previously pointed inward to
   the cleared region. These are mandatory connection points the regenerated interior must reach.
4. **Arterial regeneration**: lay horizontal corridors through N/S boundary entry points and
   vertical corridors through E/W entry points. Place `IntersectionX` at every H-V crossing.
   Connect any off-grid boundary entry point with a short straight + turn stub to the nearest
   corridor. All new tiles go into `newTiles`.
5. **Building type shift**: one block inside the regenerated region is designated for commercial
   use. The block closest to the Gaussian centre → `Office`; mid-distance → `ShoppingMall`.
   This produces a detectable morning-rush intensity increase at the new arterial intersections.
6. **Connectivity verification**: run BFS from any surviving road tile. If any boundary
   intersection is unreachable, add a direct stub road to connect it and retry verification.

---

## Connectivity Invariant

After `City.applyEvolution()` rebuilds `TopologyGraph`, the following MUST hold:

1. All road tiles are BFS-reachable from any road tile (same as current invariant).
2. No intersection has a declared arm (per `connectedArms()`) that fails to trace to another
   intersection via `TopologyBuilder.traceEdge()`.

Invariant 2 is stricter than the current "arm silently dropped" tolerance. The generator is
responsible for guaranteeing it before calling `City.applyEvolution()`. The simplest
enforcement strategy: run the arm-consistency check (pipeline step 3) against the evolved tile
map and retry or repair if any arm is dangling.

---

## Vehicle Redistribution (app layer — DayCycleOrchestrator)

After applying a `CityEvolution` with non-empty `removedBuildings`, `DayCycleOrchestrator`:

1. Collects all `Vehicle` records whose `homeBuilding ∈ removedBuildings`.
2. Collects surviving `Residential` buildings from the new `City`.
3. For each displaced vehicle, assigns a new `homeBuilding` chosen uniformly at random from
   the survivors (using the session `Random`).
4. Sets `vehicle.state = Parked(buildingId = newHome, dwellRemainingTicks = 0)`.

Since all vehicles are force-parked at midnight before evolution runs, no vehicle is mid-route
during redistribution. The vehicle *count* never changes; only `homeBuilding` and `state` are
updated.

---

## Edge Cases

### EC-1 — `retypeAll` must skip non-traversable tiles

`retypeAll` iterates every tile position. A `BuildingPart` tile adjacent to a `StraightH` is
"backed" from the road's east arm, so without a guard `retypeAll` calls `inferTileType({W})` and
overwrites the `BuildingPart` with `DeadEnd(closedSide=E)`. Those corrupted positions then appear
in `modifiedTiles`, and `applyEvolution` writes them into the evolved city — erasing building
footprints and replacing them with road tiles.

**Fix**: `retypeAll` skips tiles whose type is `BuildingPart` or `Empty` before computing the
backed set.

**Scope**: only affects the evolution path. Initial generation calls `retypeAll` before
`placeBuildings`, so no `BuildingPart` tiles exist in the map at that point.

### EC-2 — `DayCycleOrchestrator` must not self-generate its city

`DayCycleOrchestrator` previously called `cityGenerator.generate(random)` in its field
initialiser, using `Random.Default`. `initialSessionState` generates the session city with
`Random(43L)`. These produce two completely different cities. Once `OrchestratorResult.newCity`
was wired up to update `SessionState.city`, the session's correct city was silently replaced by
the orchestrator's unrelated one on the first `endNight()`.

**Fix**: `DayCycleOrchestrator` accepts `initialCity: City` as a constructor parameter
(defaulting to `cityGenerator.generate(random)` for tests using `HardCodedCityGenerator`).
`Main.kt` passes `initialSession.city` explicitly, guaranteeing both the orchestrator and the
session start from — and evolve — the same city.

### EC-3 — `SessionState.city` was never updated after evolution

`DayCycleOrchestrator.endNight()` updated its own `currentCity` field but returned only
`vehiclesToPark` / `vehiclesToCreate` through `OrchestratorResult`. `SimulationEngineImpl`
never forwarded the evolved city to `SessionState`, so the UI kept rendering the original
pre-evolution city.

**Fix**: `OrchestratorResult` gained a `newCity: City?` field. `endNight()` stores the evolved
city in `_pendingCityForResult`; `onTick()` drains it into the result. `SimulationEngineImpl.
applyEvolvedCity()` updates `state.city`, refreshes its cached `topology` field, and initialises
`intersectionControl` / `signalOutput` / `phaseSchedulerState` for any new intersections added
by the evolution (T→X promotions are automatically preserved because `IntersectionId` is
position-keyed and unchanged by type change).

### EC-4 — New building footprints missing from `newTiles` *(fixed 2026-06-08)*

`newTiles` was computed before `placeBuildingsEvolution` ran. `placeBuildingsEvolution` writes
`BuildingPart` to `combinedTiles` in-place for new building footprints, but those positions were
not included in `newTiles`. Consequently, the evolved city's tile map lacked `BuildingPart` at
new building footprint positions.

**Downstream bug**: on the following night `current.tiles` was missing those `BuildingPart`
entries, so both `findGrowthHooks` (which checks `pos.step(dir) !in tiles`) and the cross-street
scan in `tryExtendHook` (which short-circuits only on non-null entries) treated building
footprints as empty space — allowing road segments to be placed through occupied building tiles.

**Fix**: in `tryExtendHook`, save the new road tile keys into `newRoadTileKeys` before calling
`placeBuildingsEvolution`, call `placeBuildingsEvolution` first, then recompute `modifiedTiles`
and `newTiles` from the post-placement `combinedTiles`. The `applyEvolution` assertion
`newTiles.keys.none { it in step2 }` still holds because building footprints are on positions
absent from `current.tiles`.

### EC-5 — `newIntersectionsPerNight` is not enforced by a multi-extension loop

`BalanceConfig.newIntersectionsPerNight` was specified as the number of new intersections added
each night, implying a loop over that many hook extensions. The current implementation in
`generateEvolution` tries hooks until the first successful extension and then returns — always
producing exactly one new terminal intersection (plus any cross-street promotions).

**Decision**: one intersection per night is the optimal growth rate for the difficulty curve.
Implementing a multi-extension loop would require re-deriving hooks from the intermediate
combined map after each extension and shifting `tryExtendHook` to operate on a mutable map
rather than the `City` object — added complexity with no gameplay benefit at the default value
of 1. The field is **retained in `BalanceConfig`** as documentation of the intended rate and to
allow future tuning without a code change, but `generateEvolution` does not loop over it.

---

## TODOs for Future Branches

```kotlin
// TODO(economy-branch): When reconstruction removes intersections, the player should
// receive a refund proportional to the cumulative upgrade cost of each removed
// intersection's SignalTier and installed IntersectionUpgrades.
// CityEvolution.removedIntersections carries the IntersectionId set needed to compute
// this. Refund logic belongs in DayCycleOrchestrator, after the economy module exists.
// CityEvolution.removedIntersections MUST be populated correctly by the generator now
// so the economy branch can consume it without changing the generator.
```

---

## Implementation Stages

Each stage is one PR. PRs are ordered by dependency; later stages must not begin until the
previous stage is merged. TDD applies: tests for each stage are committed before the
implementation in the same PR.

---

### Stage 1 — Foundation: CityEvolution + interface rename `[domain, app, composeApp]`

> **Status**: Implemented (2026-06-03)

*Constitution Check*: three modules because the `CityGenerator` interface signature change is a
pure mechanical rename with no logic change; all three affected sites are trivial call-site
updates. No domain logic crosses a layer boundary.

**Delivers:**
- `CityExpansion` → `CityEvolution` with new fields: `modifiedTiles`, `removedTiles`,
  `removedBuildings`, `removedIntersections`. All existing fields retained.
- `City.revealExpansion()` → `City.applyEvolution()` with the new remove → modify → add merge
  order.
- `CityGenerator` interface: `generate(random: Random)` and `generateEvolution(current, random)`
  (replaces `generateExpansion`). Default implementation returns `CityEvolution.empty()`.
- `HardCodedCityGenerator` and `NoOpCityEvolutionGenerator` updated to new signatures; both
  ignore `random` (deterministic by construction).
- `DayCycleOrchestrator` and `GameViewModel.initialSessionState` call sites updated.
- New `BalanceConfig` fields added (`initialMin*`, `newIntersectionsPerNight`,
  `newResidentialPerNight`, `new*ProbabilityPerNight`, `reconstructionProbabilityPerNight`).
  `newTilesPerNight` removed; every previous reference updated.
- Arm-consistency utility: `fun verifyArmConsistency(tiles: Map<TilePos, TileType>): List<TilePos>`
  in `domain/.../city/ArmConsistency.kt` — returns positions with dangling arms.

**Acceptance**: `./gradlew :domain:check` and `./gradlew :app:check` green. `CityEvolution.empty()`
round-trip test passes. Arm-consistency utility returns empty list for `HardCodedCityGenerator` output.

---

### Stage 2 — ProceduralCityGenerator: initial generation `[domain]`

> **Status**: Implemented (2026-06-07)

**Delivers:**
- `ProceduralCityGenerator : CityGenerator` in `domain/src/commonMain/kotlin/syncro/domain/city/`.
- `generate(random)` — full two-pass implementation:
  - Pass 1: arterial pre-sketch (H + V corridors, crossing `IntersectionX`, endpoint growth hooks).
  - Pass 2: frontier extension until `initialMinIntersections` satisfied, quadrant-weighted pick,
    cross-street promotion, source tile update after each extension.
  - Building placement: commercial blocks near centre, `Residential` at periphery.
  - Validation gates (arm consistency + minimum counts); retry with salted seed on failure.
- `generateEvolution()` returns `CityEvolution.empty()` (nightly growth is Stage 3).

**Acceptance**: all tests in §Test Specification → *ProceduralCityGenerator.generate()* pass.
`HardCodedCityGenerator` still used in `Main.kt` (wiring is Stage 5).

**Implementation tasks** (ordered by dependency; each is a self-contained commit):

- **S2-1 — `inferTileType` helper** *(implemented)*

  Pure function `fun inferTileType(connectedArms: Set<CardinalDir>): TileType` (package-private in
  `domain/.../city/`).  Maps each arm set to the correct tile type:
  `{d}` (size 1) → `DeadEnd(closedSide = d.opposite)`; `{E,W}` → `StraightH`;
  `{N,S}` → `StraightV`; any 2-arm adjacent pair → the matching `Turn*`;
  any 3-arm set → `IntersectionT(missingArm = the absent direction)`;
  `{N,S,E,W}` → `IntersectionX`. Throw `IllegalArgumentException` for size 0 or size > 4.
  Used by Pass 1, Pass 2, and the arm-stripping pass (S2-4.5).

- **S2-2 — Pass 1: arterial pre-sketch** *(implemented)*

  In `tryGenerate()`:
  1. Draw segment length `segLen ∈ [2, 4]` from `random`.
  2. Derive half-lengths: `hHalf` and `vHalf` so that the bounding box contains at least
     `config.initialMinIntersections` candidate intersection positions.
  3. Pick `centre: TilePos` (e.g. `TilePos(0, 0)` — coordinates are relative, chosen once per
     attempt).
  4. Lay H arterial: fill positions `centre + col*E` for `col ∈ [-hHalf*step .. hHalf*step]` with
     `StraightH`; overwrite the two endpoints with `IntersectionX`; overwrite `centre` with
     `IntersectionX`.
  5. Lay V arterial: fill positions `centre + row*S` for `row ∈ [-vHalf*step .. vHalf*step]` with
     `StraightV`; overwrite the two endpoints with `IntersectionX`; keep `centre` as `IntersectionX`
     (already set).
  6. Collect growth hooks from all four endpoints: for each endpoint, register every arm
     direction **except** the one facing inward toward `centre` — 3 arms per endpoint = 12
     `GrowthHook`s total.

- **S2-3 — `GrowthHook` and frontier helpers** *(implemented)*

  Declare `private data class GrowthHook(val pos: TilePos, val dir: CardinalDir)` inside
  `ProceduralCityGenerator` (not a file-level type — used only here).
  Add `fun TilePos.quadrant(centre: TilePos): Int` (0 = NW, 1 = NE, 2 = SW, 3 = SE) and a
  helper that counts current intersections per quadrant from a `Map<TilePos, TileType>`.

- **S2-4 — Pass 2: frontier extension loop** *(implemented)*

  In `tryGenerate()`, after Pass 1, loop until
  `tiles.values.count { it.isIntersectionTile() } >= config.initialMinIntersections`:
  1. Count intersections per quadrant; collect hooks whose quadrant matches the minimum count
     (ties broken by picking randomly via `random`).
  2. Pick one hook `h` from that subset; remove it from the frontier.
  3. Draw `L = 2 + random.nextInt(3)`.
  4. **Cross-street scan**: for each intermediate position `p = h.pos.step(h.dir, i)` for
     `i ∈ 1..L`:
     - If `p` is empty: will receive `segType`.
     - If `tiles[p]` is the perpendicular straight tile (StraightV for E/W extensions, StraightH
       for N/S extensions): mark `p` as a cross-street — will be promoted to `IntersectionX`.
     - Anything else at `p`: discard hook, `continue` the outer loop.
  5. Check `terminal = h.pos.step(h.dir, L + 1)`. If `terminal ∈ tiles`: discard hook, continue.
  6. Place segment tiles: write `segType` at empty intermediate positions; write `IntersectionX`
     at cross-street positions (promoting the perpendicular straight tile).
  7. Compute terminal's connected arms: start with `{h.dir.opposite()}`, then add any direction
     `d ≠ h.dir.opposite()` where `terminal.step(d) ∈ tiles`. If `|naturalArms| < 3`, augment
     to `CardinalDir.entries.toSet() - h.dir` (3 arms: back + 2 perpendiculars).
     Write `inferTileType(terminalArms)` at `terminal`.
  8. Register `terminalArms - naturalArms` as new `GrowthHook`s.
  9. **Source tile update (Option B)**: recompute `tiles[h.pos]` from actual neighbours:
     ```kotlin
     val backed = CardinalDir.entries.filter { dir ->
         tiles[h.pos.step(dir)]?.let { it.isRoadTile() || it.isIntersectionTile() } == true
     }.toSet()
     if (backed.isNotEmpty()) tiles[h.pos] = inferTileType(backed)
     ```

  If the frontier empties before the target is met, return `null` (triggers retry).

  **Why Option B is necessary**: without it, endpoint tiles stay typed as `IntersectionX` with
  dangling arms throughout Pass 2. The loop count is inflated by endpoints that will later be
  stripped to `Turn`/`Straight` (not `isIntersectionTile`), causing the loop to exit too early
  and the post-strip count to fall below `initialMinIntersections`.

  **Why cross-streets are necessary**: Pass 2 terminals are always `IntersectionT` or `DeadEnd`
  after stripping — never `IntersectionX`. The centre crossing from Pass 1 is the only
  `IntersectionX` tile the algorithm can produce without cross-streets, making
  `initialMinXIntersections > 1` unachievable.

- **S2-4.25 — Re-typing pass** *(implemented)*

  After Pass 2, tile types can be stale for two reasons: (a) source tile update (Option B) only
  re-infers `h.pos` — terminals and earlier tiles are never revisited; (b) two adjacent road
  segments laid by separate extensions may be inconsistent with each other (e.g. a `TurnNE`
  whose neighbour should force it to become `IntersectionT`, or two adjacent perpendicular
  straights that should merge into a T-intersection).

  **`allConnectedArms()` helper** (added to `TileType.kt`): extends `connectedArms()` to cover
  road tiles.  `connectedArms()` returns empty for straights and turns; `allConnectedArms()`
  returns their actual arm sets so that the backed-arm check can ask "does this neighbour
  connect back toward me?":
  ```kotlin
  fun TileType.allConnectedArms(): Set<CardinalDir> = when (this) {
      TileType.StraightH -> setOf(E, W)
      TileType.StraightV -> setOf(N, S)
      TileType.TurnNE    -> setOf(N, E)
      TileType.TurnNW    -> setOf(N, W)
      TileType.TurnSE    -> setOf(S, E)
      TileType.TurnSW    -> setOf(S, W)
      else               -> connectedArms()
  }
  ```

  **Algorithm — `retypeAll(tiles)`**:

  Multi-pass with a per-pass snapshot (order-independent within each pass). Iterates until
  stable (typically 2–3 passes).

  For each tile at `pos`, compute:
  ```kotlin
  val backed = CardinalDir.entries.filter { dir ->
      val neighbour = snapshot[pos.step(dir)] ?: return@filter false
      val arms = neighbour.allConnectedArms()
      arms.isNotEmpty() && dir.opposite() in arms
  }.toSet()
  ```
  A direction is backed only if the neighbour has an arm pointing *back* toward `pos`.  This
  prevents spurious promotions — two parallel `StraightH` tiles are never backed in the N/S
  direction; a turn pointing east at a `StraightV` is not backed eastward because `StraightV`
  has no west arm.

  **No-demotion rule**: if `backed.size < current.allConnectedArms().size`, skip the tile.
  Demotion is always delegated to the arm-stripping pass (S2-4.5).  The rule makes each tile's
  arm count monotonically non-decreasing across passes, which proves convergence.

  **What this handles**:
  | Situation | Result |
  |---|---|
  | `IntersectionT(missingArm=D)` with a new road-tile neighbour in direction D | promoted to `IntersectionX` |
  | Turn tile with a mismatched type (e.g. `TurnNE` where backed = `{N,W}`) | re-inferred to correct turn (`TurnNW`) |
  | Two adjacent perpendicular straights (`StraightH` + `StraightV`) | the one whose arm faces the other is promoted to `IntersectionT`; the other stays straight (no-demotion rule keeps it from becoming `DeadEnd`) |
  | `StraightH`/`V` adjacent to an `IntersectionT` whose missing arm faces it | `IntersectionT` promoted to `IntersectionX`; straight stays straight |
  | Two adjacent parallel straights (`StraightH` + `StraightH` vertically) | no change — neither backs the other in the shared axis |
  | Turn tile adjacent to an `IntersectionT` whose missing arm faces the turn, but the turn does not connect back | `IntersectionT` not promoted — correctly left for arm-stripping |

  **Why no-demotion prevents oscillation** (key design decision):  
  Without the rule, a pair like `StraightH`–`StraightV` oscillates: `StraightH` degrades to
  `DeadEnd` (because `StraightV` has no west arm), `IntersectionT` (promoted from `StraightV`)
  then loses its west backing (from `DeadEnd`), reverts to `StraightV`, which again leaves
  `StraightH` with no east backing — infinite cycle. The no-demotion rule breaks this: `StraightH`
  is skipped (1 backed arm < 2 declared), `StraightV` is promoted to `IntersectionT`, and in the
  next pass `StraightH`'s east arm is backed by `IntersectionT`'s west arm — stable.

- **S2-4.5 — Arm-stripping pass** *(implemented)*

  Current implementation uses an immediate-neighbour backed check:
  ```kotlin
  val backed = declared.filter { dir ->
      tiles[pos.step(dir)]?.let { it.isRoadTile() || it.isIntersectionTile() } == true
  }.toSet()
  ```
  This produces `Turn`/`Straight` tiles for 2-backed-arm configurations. Those tiles are opaque
  to further stripping (`connectedArms()` = ∅) but redirect `armTracesToIntersection` traces
  into empty space when approached from a non-connected side, causing `verifyArmConsistency` to
  fail for denser cities (empirically: `initialMinIntersections > ~49`).

  **Replace the backed-arm filter with a full-trace check:**
  ```kotlin
  val tracing = declared.filter { dir -> armTracesToIntersection(tiles, pos, dir) }.toSet()
  if (tracing.size < declared.size) {
      if (tracing.isEmpty()) tiles.remove(pos) else tiles[pos] = inferTileType(tracing)
      changed = true
  }
  ```

  The invariant established after this strip: every declared arm of every intersection tile
  traces all the way to another intersection tile. As a corollary, any `Turn`/`Straight` tile
  produced (2-arm `inferTileType` result) has both arms verified to trace — which guarantees
  that all four possible entry directions through that tile also resolve to an intersection via
  `roadExitDir`'s redirect. `verifyArmConsistency` is therefore always satisfied after this
  strip, for any city size.

- **S2-5 — Buildable-area discovery** *(implemented)*

  Replace `findBlocks` with `fun findBuildableAreas(tiles: Map<TilePos, TileType>): List<BuildableArea>`:

  ```kotlin
  private data class BuildableArea(
      val tiles: Set<TilePos>,      // all eligible empty tiles within buildingBlockDepth of a road
      val frontage: Set<TilePos>,   // subset at depth 1 — directly adjacent to a straight road tile
  )
  ```

  Algorithm:
  1. Multi-source BFS from every road tile into empty space, recording distance to nearest road.
     Stop expanding at `config.buildingBlockDepth`; do not cross road tiles.
  2. Eligible tiles: positions that are empty (absent from `tiles` map or `TileType.Empty`) and
     reached by the BFS (distance ≥ 1).
  3. Frontage: the eligible subset at distance exactly 1, restricted to positions adjacent to at
     least one `isStraightRoadTile()` tile.
  4. Return each 4-connected component of eligible tiles as one `BuildableArea`, with its
     `frontage` being the intersection of that component and the global frontage set.

  > **Status**: implemented as `findBlocks` (depth-limited BFS). Rename to `findBuildableAreas`,
  > add `BuildableArea` data class, and expose the `frontage` subset.

- **S2-6 — Building placement** *(implemented)*

  Replace `placeBuildings` with `fun placeBuildings(tiles: MutableMap<TilePos, TileType>,
  areas: List<BuildableArea>, centre: TilePos): List<Building>?`.

  Buildings are at most 3×3 tiles; `Residential` is typically 1×1. Tiles in the buildable areas
  are already fine-grained enough to serve as individual plots — no rectangle pre-allocation is
  needed.

  Algorithm (greedy, one building per iteration):

  1. Maintain a mutable pool of available tiles: `available = areas.flatMap { it.tiles }.toMutableSet()`.
     Frontage is fixed for the lifetime of this call (road positions do not change).
  2. For each building type in the placement sequence (Office ×2, ShoppingMall ×1,
     Residential ×4, MultiLevelGarage ×1, CarDealership ×1):
     a. Compute the set of **candidate frontage tiles**: positions that are in `available` AND
        directly adjacent to a straight road tile in `tiles`.
     b. Rank candidates by distance² from `centre`: ascending for commercial types (Office,
        ShoppingMall, MultiLevelGarage, CarDealership), descending for Residential.
     c. Try each candidate in rank order until one succeeds:
        - Determine target footprint size for the type (e.g. up to 2×2 for Office/Mall/Garage,
          1×1 for Residential/CarDealership). Try the largest size first; fall back to smaller
          if insufficient available tiles.
        - Grow the footprint as the largest axis-aligned rectangle of the target size whose
          tiles are all in `available` and that includes the candidate frontage tile.
        - The entrance is any straight road tile adjacent to the footprint (at least one exists
          because the footprint contains a frontage tile).
        - Verify the entrance tile hosts ≤ `cellsInTile − 1` buildings so far; skip candidate
          if violated.
        - On success: mark all footprint positions as `BuildingPart` in `tiles`, remove them
          from `available`, record the `Building`.
     d. If no candidate succeeds for this building type, return `null`.

- **S2-7 — Wire and validate** *(implemented)*

  In `tryGenerate()`, after Pass 2, call:
  1. `stripDanglingArms(tiles)` — trace-based strip (see S2-4.5).
  2. `verifyArmConsistency(tiles)` — return `null` if non-empty (validation gate; should always
     pass after trace-based stripping, but kept as a safety net).
  3. Intersection count check: return `null` if
     `tiles.values.count { it.isIntersectionTile() } < config.initialMinIntersections`.
     Catches the residual case where terminals adjacent to foreign road tiles were stripped from
     `IntersectionT` to `Turn`/`Straight` (not `isIntersectionTile`), reducing the count below
     target after the loop exited.
  4. X-intersection check: return `null` if
     `tiles.values.count { it == TileType.IntersectionX } < config.initialMinXIntersections`.
  5. `findBuildableAreas(tiles)` — compute areas.
  6. `placeBuildings(tiles, areas, centre)` — return `null` if it returns `null` (validation gate).
  7. Check minimum building-type counts; return `null` if any unmet.
  8. `bfsConnected(tiles)` — return `null` if `false`.
  9. Return `City.create(tiles, buildings.associateBy { it.id }, day = 1, config = config)`.

---

### Stage 3 — Nightly evolution: additive growth + tile promotions `[domain]`

> **Status**: S3-1 and S3-3 implemented prior to this session. S3-2 implemented (2026-06-08).
> Three bugs discovered during integration and fixed in the same session; see §Edge Cases below.

**Delivers:**
- `generateEvolution(current, random)` — additive growth path:
  - Growth hooks re-derived from `current.tiles` each call via `findGrowthHooks()`: any
    traversable tile with an unconnected direction facing empty space.
  - Quadrant-weighted hook selection (same as Pass 2).
  - Segment extension using the same cross-street scan as Pass 2 (2–4 tiles + terminal).
  - `combinedTiles = current.tiles + newSegmentTiles`; run `retypeAll` then `stripDanglingArms`
    on `combinedTiles`; derive `modifiedTiles` and `newTiles` by comparing against `current.tiles`.
  - Building placement over all available buildable areas (old + new), ranked by BFS distance
    from `newTiles.keys` (primary) then `dist²` from city centre (secondary); Bernoulli trials
    per `BalanceConfig` probabilities.
  - No reconstruction yet (`reconstructionProbabilityPerNight` effectively 0 in this stage).

**Acceptance**: all tests in §Test Specification → *ProceduralCityGenerator.generateEvolution()*
(additive subset) pass. `reconstructionProbabilityPerNight = 0.0f` in test config throughout.
After 10 simulated nights, city BFS-connected and no dangling arms at each step.

**Implementation tasks** (ordered by dependency):

- **S3-1 — `findGrowthHooks()` helper**

  ```kotlin
  private fun findGrowthHooks(tiles: Map<TilePos, TileType>): List<GrowthHook> =
      tiles.entries.flatMap { (pos, tile) ->
          if (tile == TileType.BuildingPart || tile == TileType.Empty) return@flatMap emptyList()
          val connected = tile.allConnectedArms()
          CardinalDir.entries
              .filter { dir -> dir !in connected && pos.step(dir) !in tiles }
              .map { dir -> GrowthHook(pos, dir) }
      }
  ```

- **S3-2 — Segment extension + combined-map promotion detection**

  In `generateEvolution()`:
  1. Derive hooks via `findGrowthHooks(current.tiles)`. Return `CityEvolution.empty()` if empty.
  2. Quadrant-weighted selection (reuse `quadrant()` and `intersectionsPerQuadrant()`).
  3. Draw `L = 2 + random.nextInt(3)`; check terminal is not occupied; cross-street scan.
  4. Place new segment tiles and terminal into a scratch map `newSegmentTiles`.
  5. Build `combinedTiles = current.tiles.toMutableMap().also { it += newSegmentTiles }`.
  6. Run `retypeAll(combinedTiles)` then `stripDanglingArms(combinedTiles)`.
  7. Compute:
     ```kotlin
     val modifiedTiles = current.tiles.entries
         .filter { (pos, type) -> combinedTiles[pos] != type }
         .associate { (pos, _) -> pos to combinedTiles.getValue(pos) }
     val newTiles = combinedTiles.entries
         .filter { (pos, _) -> pos !in current.tiles }
         .associate { it.key to it.value }
     ```
  8. Validate: `verifyArmConsistency(combinedTiles)` empty; `bfsConnected(combinedTiles)` true.
     Return `CityEvolution.empty()` on failure.

- **S3-3 — Building placement with new-tile bias**

  ```kotlin
  private fun placeBuildingsEvolution(
      combinedTiles: MutableMap<TilePos, TileType>,
      newTileKeys: Set<TilePos>,
      existingBuildings: Collection<Building>,
      centre: TilePos,
      random: Random,
  ): List<Building>
  ```

  1. `areas = findBuildableAreas(combinedTiles)`.
  2. Exclude positions already occupied by `existingBuildings` from `available`.
  3. Compute `newDist(pos)`: BFS from `newTileKeys`, expanding into `available`, bounded by
     `buildingBlockDepth`. Positions unreachable from `newTileKeys` get distance `Int.MAX_VALUE`.
  4. Bernoulli trials per type; for each type that fires, rank candidates by
     `(newDist ASC, dist²FromCentre ASC/DESC)` and place greedily (same footprint/entrance
     logic as `placeBuildings`). Skip the type silently if no candidate succeeds.
  5. Return all newly placed `Building` records.

---

### Stage 4 — Nightly evolution: reconstruction + vehicle redistribution `[domain, app]`

**Delivers:**
- Reconstruction path in `generateEvolution()`:
  - Bernoulli trial against `reconstructionProbabilityPerNight`.
  - Centre-biased rectangular region selection; Residential survival check.
  - Tile clearing into `removedTiles` / `removedBuildings` / `removedIntersections`.
  - Arterial consolidation regeneration: H/V corridors connecting boundary entry points,
    `IntersectionX` at crossings, stubs for off-grid boundary points.
  - Building type shift: one block → `Office` (closest to centre) or `ShoppingMall`.
  - BFS connectivity verification; stub-and-retry if any boundary intersection unreachable.
- `DayCycleOrchestrator`: vehicle redistribution when `removedBuildings` is non-empty.
  Displaced vehicles reassigned to surviving `Residential` buildings using session `Random`.
- TODO comment for economy-branch refund added at the redistribution site.

**Acceptance**: all tests in §Test Specification — reconstruction subset and vehicle
redistribution — pass. `reconstructionProbabilityPerNight = 1.0f` forces reconstruction every
call in tests. At least one `Residential` building survives every reconstruction. Vehicle count
unchanged after redistribution.

---

### Stage 5 — Wire up ProceduralCityGenerator `[composeApp]`

**Delivers:**
- `Main.kt` and `MainActivity.kt`: replace `HardCodedCityGenerator()` with
  `ProceduralCityGenerator()` (seeded from `SessionState.randomSeed`).
- `randomSeed` threaded from `initialSessionState()` to the generator for session-start
  generation; nightly evolution draws from the same session `Random` instance managed by
  `DayCycleOrchestrator`.
- `HardCodedCityGenerator` retained in codebase as a test fixture (used by unit tests in
  Stages 1–4); not exposed at the injection site.

**Acceptance**: `./gradlew :composeApp:run` launches; a procedural city is visible. Manual
smoke check: restart with the same `randomSeed` produces the same starting city layout.

---

## Test Specification

### ProceduralCityGenerator.generate()

```kotlin
// Determinism: same random state → identical City structure
val c1 = gen.generate(Random(42))
val c2 = gen.generate(Random(42))
assert(c1.tiles == c2.tiles && c1.buildings.keys == c2.buildings.keys)

// Minimum constraints satisfied (parameterised over BalanceConfig variants)
assert(city.topology.intersections.count { it.value... } >= config.initialMinIntersections)
assert(city.topology.intersections.count { tileAt(it.key.tilePos) is IntersectionX } >= config.initialMinXIntersections)
assert(city.buildings.values.count { it.type == Residential } >= config.initialMinResidential)
assert(city.buildings.values.count { it.type == CarDealership } >= config.initialMinDealerships)
assert(
    city.buildings.values.count { it.type == Office || it.type == ShoppingMall }
        >= config.initialMinFunctional
)

// BFS connectivity: all road tiles reachable from any road tile
// Every declared intersection arm traces successfully (no silent drops)
// Every Building.occupiedTiles ⊆ tiles where type == BuildingPart
// Every Building.entrances is a road tile adjacent to at least one occupiedTile
```

### ProceduralCityGenerator.generateEvolution()

```kotlin
// newTiles keys are absent from current.tiles (no silent overwrites)
// modifiedTiles keys are all present in current.tiles
// removedTiles keys are all present in current.tiles
// After applyEvolution(), the resulting City satisfies connectivity invariant
// reconstructionProbabilityPerNight = 0.0 → removedTiles and removedBuildings always empty
// reconstructionProbabilityPerNight = 1.0 → reconstruction fires on every call
// At least one Residential building survives after any reconstruction
// Vehicle count unchanged after redistribution

// Growth hook coverage: each tile type produces the correct hook directions
// StraightH at pos with empty N neighbour → GrowthHook(pos, N) present
// IntersectionT(missingArm=E) at pos with empty E neighbour → GrowthHook(pos, E) present
// DeadEnd(closedSide=N) at pos with empty N neighbour → GrowthHook(pos, N) present
// IntersectionX at pos → no hooks regardless of neighbours

// Building placement bias: over 20 simulated nights, newly placed buildings are on average
// closer (by BFS distance) to the most recently added road tiles than to the oldest road tiles

// 10-night regression: after 10 consecutive generateEvolution() calls from a fixed seed,
// every intermediate City passes verifyArmConsistency and bfsConnected
```

### Signal tier preservation on T→X promotion

```kotlin
// Given an IntersectionT at pos P with an existing IntersectionControl entry:
// after an evolution that promotes P to IntersectionX,
// SessionState.intersectionControl[IntersectionId(P)] == original entry
```

### DayCycleOrchestrator vehicle redistribution

```kotlin
// After applying evolution with removedBuildings = {B}:
// - every Vehicle whose homeBuilding == B now has homeBuilding in survivors (Residential only)
// - vehicle count is unchanged
// - all displaced vehicles are Parked (not Moving)
```

### CityEvolution.empty() regression

```kotlin
// City.applyEvolution(CityEvolution.empty()) returns a City equal to the original
// (tiles, buildings, day unchanged; topology rebuilt but structurally identical)
```
