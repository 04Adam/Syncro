# Syncro Core Architecture

## How to Use This Document

This file is the **skeleton** — the shared ground all features and agents build on. Read it before starting any implementation or feature spec. It defines:

- **What** each component is and **why** it exists.
- Stable **contracts** (interfaces, types, invariants) that multiple features depend on simultaneously.
- **Pointers** to `specs/components/[name].md` for each component's in-depth treatment.

**The component files are the organs.** Each one explains the internal mechanics, business logic, and design philosophy of a specific domain — why it was designed this way, what player-visible problems it solves, how its core algorithms work (as logical rules or high-level pseudocode), and what breaks when it goes wrong. They do **not** duplicate interface signatures or implementation details; those live in the code. Think of them as the answer to "what is this component *for* and how does it *think*?" rather than "what methods does it expose?"

**Rule for agents and contributors**: when you add or change meaningful behaviour, algorithms, or design decisions for any component listed here, update the corresponding file in `specs/components/`. If the file does not exist yet, create it. This file stays high-level; the component files hold the depth.

**What this file does NOT contain**: feature-specific behaviour, rendering constants, per-feature algorithm internals, or anything that changes frequently as features evolve. Those belong in `specs/features/[name].md` while a feature is in development, and are promoted here (briefly) and to `specs/components/` (fully) once stable.

### No duplication across specs

`core_architecture.md` is the **single source of truth** for all stable contracts — type signatures, interface definitions, invariants, and cross-cutting rules. Every other file in `specs/` (both `specs/components/` and `specs/features/`) **must reference this file rather than re-state what is already here**.

- `specs/components/` files explain *why* and *how* — product context, algorithm logic, design rationale, failure modes. They must not repeat type signatures, field lists, or invariants already stated here.
- `specs/features/` files describe *what is being built in a specific branch* — user stories, acceptance criteria, decisions made during that work. They must not re-state stable contracts or domain rules already in this file; they reference them by name.
- If information belongs in this file, it lives *only* here. Restating it elsewhere creates two sources that will inevitably diverge.

---

## Maintained By

Update this file when a stable interface graduates from a feature spec. Feature specs reference this file; they do not duplicate it.

---

## Layer Model

**What**: The codebase is split into three layers with a strict one-directional dependency boundary. **Why**: This keeps domain logic independently testable, prevents platform or UI concerns from polluting the simulation, and allows the rendering layer to change without touching the game engine.

```
domain/   — pure Kotlin game logic; no UI, no platform, no app imports
  ↑
app/      — orchestration: ViewModels, GameLoop, services; no Compose
  ↑
ui/       — Compose Multiplatform composables only; reads app via StateFlow
```

**Rules**:
- Dependencies flow upward only. A lower layer never imports from a higher layer.
- Domain logic must be testable with `./gradlew :domain:check` — no emulator, no window.
- Mutable state lives only in app-layer ViewModels (`MutableStateFlow`). Domain entities are immutable `data class` / `sealed interface`.
- All randomness and time are injected interfaces (`Random`, `GameClock`). `System.currentTimeMillis()` and `System.nanoTime()` are forbidden in `domain/`.

---

## Technology Stack

| Concern | Choice |
|---|---|
| Language | Kotlin 2.3, JRE 26 |
| UI | Compose Multiplatform (latest stable) |
| Build | Gradle Kotlin DSL; `gradle/libs.versions.toml` |
| Concurrency | `kotlinx.coroutines`; `StateFlow` / `SharedFlow` — no raw threads |
| Serialization | `kotlinx.serialization` |
| Testing | Kotlin Test + JUnit 5 (`domain`); Compose UI test lib (`ui`) |
| Platforms | Desktop JVM (primary), Android (secondary) |

---

## Identity Types

**What**: Inline value class wrappers over `String` for every distinct ID kind in the domain. **Why**: Prevents mixing up a `VehicleId` with a `BuildingId` at compile time — without them, all IDs are plain strings and a wrong argument at a call site is silent.

```kotlin
@JvmInline value class NodeId(val value: String)
@JvmInline value class EdgeId(val value: String)
@JvmInline value class IntersectionId(val tilePos: TilePos)
@JvmInline value class BuildingId(val value: String)
@JvmInline value class VehicleId(val value: String)
@JvmInline value class GreenwayId(val value: String)
@JvmInline value class EventId(val value: String)
```

---

## Tile Grid

**What**: The city world is a rectangular grid of `TilePos → TileType` pairs. Each tile has exactly one type. The tile grid is the raw city layout produced by `CityGenerator`; it is the input to topology derivation but is never used directly for routing or simulation. **Why**: A tile grid is the simplest possible representation of city shape and is easy to generate, serialise, and grow nightly. All higher-level concerns (routing, cell positions, building lookup) are derived from it into the `TopologyGraph` and stored there instead.

```kotlin
data class TilePos(val col: Int, val row: Int)

enum class CardinalDir { N, S, E, W }

sealed interface TileType {
    data object StraightH : TileType   // horizontal straight road (E↔W)
    data object StraightV : TileType   // vertical straight road (N↔S)
    data object TurnNE : TileType      // curve connecting N and E sides
    data object TurnNW : TileType      // curve connecting N and W sides
    data object TurnSE : TileType      // curve connecting S and E sides
    data object TurnSW : TileType      // curve connecting S and W sides
    data object IntersectionX : TileType
    data class IntersectionT(val missingArm: CardinalDir) : TileType
    data object Roundabout : TileType
    // Road terminus with one open arm. closedSide names the wall; open arm = closedSide.opposite().
    // Classified as an intersection tile (isIntersectionTile() == true, isRoadTile() == false).
    // Produces one input/output node pair; internalPaths = emptySet(); phases = emptyList().
    data class DeadEnd(val closedSide: CardinalDir) : TileType
    data object BuildingPart : TileType  // visual only; contributes no topology
    data object Empty : TileType
}

// True for IntersectionX and IntersectionT only. DeadEnd and Roundabout produce a TopologyIntersection
// but support no player signal control (no phases to configure, no tiers to upgrade).
fun TileType.isControllableIntersection(): Boolean

// True for StraightH and StraightV only. Building entrances and exits MUST be placed on straight
// road tiles; turn tiles, intersections, and dead ends are excluded.
fun TileType.isStraightRoadTile(): Boolean

// Connected arms for intersection tiles only (IntersectionT, IntersectionX, Roundabout, DeadEnd).
// Returns emptySet() for all road tiles and non-traversable tiles.
fun TileType.connectedArms(): Set<CardinalDir>

// Connected arms for ALL traversable tile types: extends connectedArms() to cover road tiles.
// Returns emptySet() only for BuildingPart, Empty, and future non-traversable tiles.
// Used by the re-typing pass (retypeAll) to determine whether a neighbour connects back.
fun TileType.allConnectedArms(): Set<CardinalDir>
```

---

## Topology Graph

**What**: A directed graph derived from the tile grid at `City` construction time. Nodes are the input/output ports of intersection tiles. Edges are either road-lane segments (spanning sequences of road tiles between two intersections) or internal intersection paths (confined to a single intersection tile). Every edge is a fixed-length sequence of Nagel–Schreckenberg cells. **Why**: All routing, vehicle positioning, simulation, signal-phase logic, and rendering operate on the topology graph — never on the raw tile grid. This single unified address space (`CellPos`) covers road lanes and intersection paths identically, so pathfinding, the NS model, conflict detection, and rendering all share one position type without special-casing.

> **Deep dive**: `specs/components/topology-graph.md` — why the tile grid is the wrong data structure for simulation, how the node/edge/cell model maps to player-visible road geometry, the spawn/arrival contract behind the two building maps, how multi-target Dijkstra works and why the returned destination cell must be used verbatim, cell-count design rationale, and what breaks when any of these invariants are violated.

### Vehicle Position

```kotlin
// The single position type used everywhere in simulation and rendering.
// Cell 0 is adjacent to the edge's source node.
data class CellPos(val edgeId: EdgeId, val cell: Int)
```

### Graph Nodes and Edges

```kotlin
// One directional port of an intersection tile.
// Ports exist for IntersectionX, IntersectionT, Roundabout, and DeadEnd — not for road/turn tiles.
data class TopologyNode(
    val id: NodeId,
    val intersectionId: IntersectionId,
    val direction: CardinalDir,
    val isInput: Boolean,   // true = traffic arriving from road; false = departing to road
)

// A single directed edge: either a road-lane span or an internal intersection path.
// cellCount is derived from TileType and path direction via BalanceConfig constants.
data class TopologyEdge(
    val id: EdgeId,
    val from: NodeId,
    val to: NodeId,
    val cellCount: Int,
    val isIntersectionPath: Boolean,
    val maxVelocity: Int = Int.MAX_VALUE,  // per-edge NS velocity cap; Int.MAX_VALUE = no limit
)
```

### Intersection Record

**What**: Holds the purely structural data for one intersection tile — port maps, the set of possible vehicle paths, the hard-coded phase set, and the cell-level conflict map. All fields are derived from the tile type at `City.create()` and never change. **Why**: All signal runtime state (`signalTier`, `automations`, `currentPhaseIndex`, `phaseElapsedTicks`) has been promoted into `SessionState` maps (`intersectionControl`, `signalOutput`, `phaseSchedulerState`). `TopologyIntersection` is now immutable after construction and can be shared freely across snapshot boundaries.

```kotlin
data class TopologyIntersection(
    val id: IntersectionId,
    val inputs: Map<CardinalDir, NodeId>,
    val outputs: Map<CardinalDir, NodeId>,
    val internalPaths: Set<EdgeId>,
    val phases: List<SignalPhase>,                        // hard-coded by tile type; never changes
    val cellConflicts: Map<CellPos, List<CellPos>>,       // cell-level conflict map; built at construction; never changes
)
```

**`cellConflicts` model**: Two construction strategies, both built by `TopologyBuilder` at graph construction time and never mutated afterwards:
- **Regular intersections** (chord-crossing): two paths whose chords strictly cross on the 4-arm CCW circle are conflicting. Each crossing pair produces (a) a mutual centre-cell block at each path's `cellCount / 2` position, and (b) an asymmetric entry-cell "look-left" rule: the yielding vehicle's cell 0 is blocked by *all cells* of the priority path; the priority path's cell 0 is blocked only by the yielding path's cell 0.
- **Roundabouts** (ring-segment): the ring is divided into 4 CCW segments of 2 cells each. Same-address cells mutually block each other. Additionally, the entry cell of segment `s` yields to the last cell of segment `s-1` (one-directional: ring vehicles are never blocked by entering vehicles to prevent circular deadlock).

The `VehicleMovementEngine` checks `cellConflicts` for *every cell* of every internal path traversal — not only cell 0 — so a vehicle stuck mid-ring or at an exit position still blocks any conflicting entry.

### Rendering Position Lookup

```kotlin
// Returned by cellPosToTileLocation. Gives the renderer everything it needs to place
// a vehicle within a tile without additional graph queries.
data class TileLocation(
    val tilePos: TilePos,
    val edgeId: EdgeId,
    val progression: Float,   // (0.0, 1.0] — how far into the tile along the lane path
)
```

### TopologyGraph

```kotlin
data class TopologyGraph(
    val nodes: Map<NodeId, TopologyNode>,
    val edges: Map<EdgeId, TopologyEdge>,
    val intersections: Map<IntersectionId, TopologyIntersection>,
    // Precomputed at construction; O(1) lookup; road-lane cells only (internal path cells return null)
    val cellPosIndex: Map<CellPos, TileLocation>,
    // exitMap: where vehicles spawn onto the road when departing a building
    val exitMap: Map<BuildingId, List<CellPos>>,
    // entranceMap: which building a vehicle has reached when it lands on this cell
    val entranceMap: Map<CellPos, BuildingId>,
    // buildingEntrancesMap: inverse of entranceMap; used by shortestPath callers
    val buildingEntrancesMap: Map<BuildingId, List<CellPos>>,
)

fun TopologyGraph.cellPosToTileLocation(pos: CellPos): TileLocation?

data class ShortestPathResult(val route: List<EdgeId>, val destination: CellPos)
fun TopologyGraph.shortestPath(from: CellPos, destinations: List<CellPos>): ShortestPathResult?
```

**Key invariants**:
- Fully immutable after construction; all public methods are thread-safe by immutability alone.
- `exitMap` cells never appear in `entranceMap`; `entranceMap` cells never appear in `exitMap`.
- `shortestPath` uses single-pass multi-target Dijkstra. Returns `null` if unreachable; returns `ShortestPathResult(emptyList(), from)` if `from ∈ destinations`.
- Topology derivation is owned by `City.create()` — no `CityGenerator` may supply or substitute a `TopologyGraph`.

---

## City

**What**: The complete game world at a point in time: a tile grid, a fully derived topology graph, a building registry, the current day number, and a Gaussian spatial map for destination weighting. **Why**: Bundling these together and enforcing that `TopologyGraph` is always derived from `tiles` inside `City.create()` prevents any city object from ever having a stale or mismatched topology. City growth (nightly evolution) produces a fresh `City` via `applyEvolution()`, discarding the old one.

> **Deep dive**: `specs/components/city.md` — construction rules, `applyEvolution` contract, `GaussianSpatialMap` computation, bounding box derivation, growth model.

```kotlin
data class City internal constructor(
    val tiles: Map<TilePos, TileType>,
    val topology: TopologyGraph,
    val buildings: Map<BuildingId, Building>,
    val day: Int,
    val gaussianSpatialMap: GaussianSpatialMap,   // 2D Gaussian over tile positions; used for destination selection
) {
    companion object {
        // The only way to construct a City. Derives TopologyGraph and GaussianSpatialMap unconditionally.
        fun create(
            tiles: Map<TilePos, TileType>,
            buildings: Map<BuildingId, Building>,
            day: Int,
            config: BalanceConfig = BalanceConfig(),
        ): City
    }

    // Merges an evolution into the city, rebuilds topology, returns a new immutable City.
    // Apply order: removedTiles → modifiedTiles → newTiles; removedBuildings → newBuildings.
    // Then City.create() is called unconditionally to rebuild TopologyGraph.
    fun applyEvolution(evolution: CityEvolution, config: BalanceConfig = BalanceConfig()): City
}

// Describes one nightly city change: removals, promotions, and additions of tiles and buildings.
// CityGenerator.generateEvolution() returns this; City.applyEvolution() consumes it.
data class CityEvolution(
    val id: String,
    val newTiles: Map<TilePos, TileType>,
    val newBuildings: List<Building>,
    val modifiedTiles: Map<TilePos, TileType>,        // existing tiles promoted (e.g. IntersectionT→X)
    val removedTiles: Set<TilePos>,                   // cleared by reconstruction; applied before newTiles
    val removedBuildings: Set<BuildingId>,            // cleared by reconstruction
    val removedIntersections: Set<IntersectionId>,    // for economy-branch refund hook
) {
    companion object {
        fun empty(id: String = "") = CityEvolution(
            id, emptyMap(), emptyList(), emptyMap(), emptySet(), emptySet(), emptySet()
        )
    }
}
```

---

## Buildings

**What**: Static structures on the tile grid. Each building has a type (which controls destination weighting), a set of tiles it occupies, and a list of entrance tiles (road tiles adjacent to the building where vehicles enter and exit). **Why**: Buildings are the source and sink of all vehicle trips. The entrance tile list is stored as `TilePos` (not `CellPos`) because `CityGenerator` produces buildings before the topology graph exists; the corresponding `CellPos` values are derived by `TopologyBuilder` and stored in `TopologyGraph.exitMap` and `entranceMap`.

> **Deep dive**: `specs/components/buildings.md` — building types and their role in destination weighting, entrance tile vs. entrance cell distinction, occupiedTiles usage in rendering, the no-release-without-parked-vehicle invariant.

```kotlin
sealed interface BuildingType {
    data object Residential : BuildingType
    data object Office : BuildingType
    data object ShoppingMall : BuildingType
    data object MultiLevelGarage : BuildingType
    data object CarDealership : BuildingType
}

data class Building(
    val id: BuildingId,
    val type: BuildingType,
    // Straight road tiles (isStraightRoadTile() == true) adjacent to the building footprint.
    // Turn tiles, intersections, and dead ends are excluded. Set by CityGenerator before
    // TopologyGraph exists. CellPos equivalents live in TopologyGraph.exitMap and .entranceMap.
    val entrances: List<TilePos>,
    val occupiedTiles: Set<TilePos>,
)
```

**Invariant**: A building must not release (spawn) a vehicle unless at least one vehicle is currently parked there — determined from the live vehicle list, not a cached count.

---

## Vehicles

**What**: Moving agents that travel the city. Each vehicle has a permanent home building, a current destination entrance cell, and a state. The `Moving` state carries the full NS model fields: position, velocity, stationary tick counter, the remaining route, and the whole route. **Why**: Encoding the remaining route directly in the vehicle state makes gap computation across edge boundaries O(route length), with no separate route storage or lookup. `wholeRoute` is the complete edge list assigned at schedule time; it never changes within a schedule lifetime so the rendering layer can pre-cache geometry per route and invalidate only on reschedule. The stationary tick counter is stored here so the simulation never needs to compare consecutive snapshots for gridlock detection.

> **Deep dive**: `specs/components/vehicles.md` — NS model four-step progression, gap computation across edges, intersection traversal (cell-occupancy only in current branch), output-node conflict resolution, arrival/departure state transitions, gridlock detection, and the `remainingRoute` invariant.

```kotlin
data class Vehicle(
    val id: VehicleId,
    val homeBuilding: BuildingId,
    // The exact entrance cell chosen by shortestPath. Must be used verbatim — never re-derived.
    val currentDestination: CellPos,
    val state: VehicleState,
    val isEmergency: Boolean = false,
)

sealed interface VehicleState {
    data class Parked(
        val buildingId: BuildingId,
        val dwellRemainingTicks: Int,
    ) : VehicleState

    data class Moving(
        val position: CellPos,
        val velocity: Int = 1,             // 0 = blocked; range [0, BalanceConfig.vMax]
        val stationaryTicks: Int = 0,      // consecutive ticks without forward movement; resets on any advance
        val remainingRoute: List<EdgeId>,  // non-empty; remainingRoute[0] == position.edgeId always; shrinks as edges are consumed
        val wholeRoute: List<EdgeId>,      // full route assigned at schedule time; same reference as remainingRoute at construction; never mutated within a schedule
        val scheduledPerfectTravelTicks: Int,  // TopologyGraph.perfectTravelTime at departure; fixed for the trip lifetime; drives efficiency = min(perfect/elapsed, 1.0)
        val elapsedTicks: Int = 0,             // incremented every NS tick regardless of movement; resets to 0 only on reschedule
    ) : VehicleState
}
```

**State transitions**:
```
Parked(dwell=0) → Moving    (departure via DepartureDecision)
Moving          → Parked    (vehicle reaches currentDestination CellPos)
Moving(vel=0, stationaryTicks ≥ gridlockVehicleThresholdTicks) → counted toward game-over threshold
```

`VehicleState.Gridlocked` does not exist — `Moving(velocity=0)` represents a blocked vehicle.

---

## Signal Control

**What**: The signal control model — three structural types fixed at construction, three runtime maps in `SessionState`, and two domain components (`SplitProvider`, `PhaseScheduler`) plus a shared approach-queue utility. **Why**: Phase sets are structural — determined by tile type and hard-coded at construction. All runtime signal state (which tier is active, current phase, cycle position) is separated into `SessionState` maps so `TopologyIntersection` stays immutable and the scheduling components are independently testable pure functions.

> **Deep dive**: `specs/components/signal-control.md` — tier upgrade sequence, phase selection logic per tier, cycle-position model, fair-share attribution formula, go-on-red rule, minimum green invariant, greenway phase offset coordination.

### Structural types (defined at construction; never change)

```kotlin
sealed interface SignalTier {
    // Player directly selects the active phase index via PlayerAction.SetActivePhase.
    data class ManualControl(val activePhaseIndex: Int = 0) : SignalTier
    // Automatic cycling. split derived from playerSplit (empty = equal split).
    data class FixedTime(val playerSplit: List<Float> = emptyList()) : SignalTier
    // Automatic; split derived from binary demand (any vehicle on approach = 1; none = 0).
    data object InductiveLoop : SignalTier
    // Automatic; split derived from measured vehicle counts per approach road.
    data object TrafficCamera : SignalTier
}

// Used in PlayerAction to name a target upgrade tier (excludes ManualControl — the start state).
enum class SignalTierType { FIXED_TIME, INDUCTIVE_LOOP, CAMERA }

// One state in an intersection's hard-coded phase set. Grants right-of-way to a path subset.
// Phases are NOT a strict partition: a path may appear in multiple phases and is green whenever
// any of those phases is active. Every internal path must appear in at least one phase.
data class SignalPhase(
    val id: String,
    val greenPaths: Set<EdgeId>,   // internal edges that may accept new vehicles in this phase
)

// Phase sets per tile type, all built by TopologyBuilder.buildIntersectionPhases():
//   IntersectionX  — 4 phases; one per input arm (N/W/S/E); input-priority scheme plus one bonus right-turn.
//   IntersectionT  — 3 phases; one per present arm; same input-priority scheme adapted for 3 arms.
//   Roundabout     — 1 phase; all ring paths always green; PhaseScheduler never advances this intersection.
//   DeadEnd        — 0 phases (emptyList()); no internal paths; PhaseScheduler never touches this intersection.

sealed interface IntersectionAutomation {
    data object PhaseSkip : IntersectionAutomation       // skip phases with zero queued vehicles
    data object PriorityMode : IntersectionAutomation    // preempt normal cycle for emergency vehicles
    // travelTicksFromRoot: cumulative road travel time from the greenway root to this intersection;
    // used by the app layer to recompute cyclePhase offsets when Greenway.cycleLength changes.
    data class GreenwayNode(val greenwayId: GreenwayId, val travelTicksFromRoot: Int) : IntersectionAutomation
}
```

### Runtime state (lives in SessionState; keyed by IntersectionId)

```kotlin
// Player-configurable control record for one intersection. Holds all mutable signal config
// that was previously embedded in TopologyIntersection.
data class IntersectionControl(
    val signalTier: SignalTier,
    val automations: Set<IntersectionAutomation>,
    val cycleLength: Int,   // player-configured cycle length; greenway members must equal Greenway.cycleLength
)

// VME-facing signal output for one intersection. Produced by PhaseScheduler each tick.
data class SignalOutput(
    val currentPhase: SignalPhase,   // direct reference to TopologyIntersection.phases[i]; stable for City lifetime
    val nextPhase: SignalPhase?,     // hint only; VME MUST NOT use for admission decisions
    val nextPhaseIn: Int,            // hint only; approximate ticks until current phase ends
)

// Internal scheduler state for one intersection. Written by PhaseScheduler each tick.
data class PhaseSchedulerState(
    val cyclePhase: Float,                                              // normalised position in [0.0, 1.0)
    val currentPhaseIdx: Int = 0,
    val ticksInCurrentPhase: Int = 0,
    val cameraState: CameraObservationState = CameraObservationState(),
    val inductiveLoopState: InductiveLoopCacheState = InductiveLoopCacheState(),
)

// TrafficCamera demand cache. Refreshed every trafficCameraUpdateIntervalTicks ticks; stale otherwise.
data class CameraObservationState(
    val cachedPhaseDemand: List<Float> = emptyList(),
    val ticksSinceUpdate: Int = 0,
)

// InductiveLoop split history for rolling average. Newest raw split appended each tick; oldest
// dropped when size exceeds inductiveLoopHistorySize. SplitProvider passes the element-wise mean to PhaseScheduler.
data class InductiveLoopCacheState(
    val splitHistory: List<List<Float>> = emptyList(),
)
```

### Domain components

**`PhaseScheduler`** — pure function advancing the cycle-position model for one intersection per tick.

```kotlin
interface PhaseScheduler {
    // Pure: same inputs → same output.
    fun tick(
        intersection: TopologyIntersection,
        cycleLength: Int,
        split: List<Float>,          // one entry per phase; split.sum() == 1.0
        state: PhaseSchedulerState,
    ): Pair<PhaseSchedulerState, SignalOutput>
}
```

Cycle-position model: `cyclePhase ∈ [0.0, 1.0)` advances by `1/cycleLength` per tick. Phase boundaries are cumulative split sums; `cyclePhase` is scale-independent so changing `cycleLength` or `split` mid-cycle requires no remapping. Minimum green invariant: no phase switch until `ticksInCurrentPhase ≥ round(minGreenFraction × cycleLength)`, unless `split[currentPhaseIdx] == 0f` (zero-split bypass; phase has no allocated time).

---

**`SplitProvider`** — derives `(cycleLength, split)` per intersection from `IntersectionControl` and live vehicle queues. Manages `CameraObservationState` for `TrafficCamera` intersections and `InductiveLoopCacheState` for `InductiveLoop` intersections.

```kotlin
interface SplitProvider {
    fun compute(
        state: SessionState,
        topology: TopologyGraph,
        approachQueues: Map<NodeId, List<QueueEntry>>,
    ): Map<IntersectionId, Triple<Int, List<Float>, CameraObservationState>>
}
```

Uses the fair-share attribution formula to convert per-path demand into per-phase split: `phaseDemand[i] = Σ_{p ∈ phases[i].greenPaths} demand(p) / |I(p)|`, where `|I(p)|` is the number of phases that serve path `p`. For `InductiveLoop`, the raw split is pushed onto the rolling history in `inductiveLoopState` and the element-wise mean of up to `inductiveLoopHistorySize` entries is returned to prevent boundary teleportation from binary demand flips.

---

**`QueueComputation`** — shared utility for approach-queue snapshots. Called once per tick by `SimulationEngineImpl` before `SplitProvider.compute()`; the same snapshot feeds the future `MetricsCollector`.

```kotlin
data class QueueEntry(
    val vehicle: Vehicle,
    val intendedInternalPath: EdgeId,   // remainingRoute[1]; the intersection path the vehicle will take
)

// Returns the ordered approach queue (front-to-back) for every intersection input node.
fun computeApproachQueues(
    topology: TopologyGraph,
    vehicles: List<Vehicle>,
): Map<NodeId, List<QueueEntry>>
```

Queue definition: a connected run of slow vehicles (velocity ≤ 1) at the front of the approach edge, with at most 1 empty cell between consecutive members. A vehicle with velocity ≥ 2 breaks the queue.

---

## Greenways

**What**: A greenway is an undirected acyclic tree of intersections whose signal cycles are coordinated for a green wave. Each tree edge encodes the two internal paths (one per direction of travel) and the road travel time between adjacent member intersections. **Why**: The tree structure makes topology validation, conflict detection (shared intersection), and offset recomputation (on `cycleLength` change) straightforward operations. Rooting the tree at one intersection and baking `cyclePhase` offsets for all others — derived from cumulative road travel time — ensures vehicles traveling at design speed find green at each member.

> **Deep dive**: `specs/components/greenways.md` — offset derivation formula, root selection, conflict detection (v1: crossing greenways rejected as `GreenwayConflict`), deletion protocol, constraint that all members must be FixedTime or higher.

```kotlin
// One undirected edge in the greenway tree. Both directions are described because topology edges
// are directed; each direction has its own internal path at its respective intersection.
data class GreenwayEdge(
    val from: IntersectionId,
    val to: IntersectionId,          // unordered pair: {from, to} == {to, from} as a set
    val fromThroughPath: EdgeId,     // internal edge at `from` for traffic flowing from→to
    val toThroughPath: EdgeId,       // internal edge at `to` for traffic flowing to→from
    val travelTicks: Int,            // average of both-direction road travel times, rounded to nearest Int
)

data class Greenway(
    val id: GreenwayId,
    val edges: Set<GreenwayEdge>,    // forms an undirected acyclic tree; validated at creation
    val root: IntersectionId,        // cyclePhase of root is never changed by greenway application
    val cycleLength: Int,            // authoritative cycle length for all member intersections
)
```

`Greenway.cycleLength` is the single authoritative source for the cycle length of all member intersections; `intersectionControl[id].cycleLength == greenway.cycleLength` must hold at all times. `DrawGreenway` resets all members to `defaultCycleLengthTicks` and bakes `cyclePhase` offsets using `travelTicksFromRoot`. Crossing greenways (two previously separate greenways sharing an intersection) are rejected as `UserFeedback.GreenwayConflict` in v1.

---

## Time and Day Cycle

**What**: `DayPhase` divides the 24-hour in-game day into named windows with different traffic characteristics. `GameTime` is a pure domain snapshot of the current in-game moment — tick index, derived hour, and phase. **Why**: `DayPhase.of(hourOfDay)` is a pure function used by the domain simulation to derive spawn probabilities and destination weights. `DayPhase.NIGHT` (00:00–06:00) is the first-class infrastructure upgrade window — the clock runs continuously through it; no new vehicles spawn; `DayCycleOrchestrator` auto-transitions to `EARLY_MORNING` at dawn.

> **Deep dive**: `specs/components/day-cycle.md` — `DayPhase.of()` hour-to-phase mapping, departure probability table per phase, force-park at midnight, `DayCycleOrchestrator` contract and integration ordering requirement.

```kotlin
enum class DayPhase {
    EARLY_MORNING,   // 06:00–07:00  low spawns; city waking up
    MORNING_RUSH,    // 07:00–09:00  high spawns (≥3× base rate)
    MIDDAY,          // 09:00–14:00  moderate spawns
    MIDDAY_RUSH,     // 14:00–16:00  high spawns
    AFTERNOON,       // 16:00–17:00  moderate spawns
    EVENING_RUSH,    // 17:00–21:00  high spawns; heavy homeward traffic
    LATE_EVENING,    // 21:00–00:00  zero spawns; vehicles finishing journeys
    NIGHT;           // 00:00–06:00  infrastructure upgrade window; clock runs continuously; no new spawns
}

// Pure domain time record. Contains no real-world time; no speed multiplier.
data class GameTime(
    val day: Int,
    val tick: Int,          // absolute NS tick within current day (0 .. ticksPerInGameDay-1)
    val hourOfDay: Float,   // 0.0–24.0; derived from tick / ticksPerInGameDay * 24
    val phase: DayPhase,
)
```

---

## Events

**What**: Time-limited exceptional occurrences that challenge the player beyond normal traffic management. Emergency vehicles accumulate a score penalty per tick spent waiting at red lights. Accidents block a road edge and force rerouting. **Why**: Events are domain-layer objects because their effects (penalty accumulation, edge blocking) are simulation concerns. The player's ability to mitigate them (Priority Mode, Accident Cleaning) is gated by upgrade ownership checked in the app layer.

> **Deep dive**: `specs/components/events.md` — penalty accumulation rules, Priority Mode preemption logic, accident duration and cleanup contract, scoring impact, concurrent-event handling.

```kotlin
sealed interface TrafficEvent {
    val id: EventId
    val startTime: GameTime

    data class EmergencyVehicle(
        override val id: EventId,
        override val startTime: GameTime,
        val vehicleId: VehicleId,
        val destination: BuildingId,
        val penaltyAccumulatedTicks: Int,   // incremented each tick the vehicle waits at a red
    ) : TrafficEvent

    data class Accident(
        override val id: EventId,
        override val startTime: GameTime,
        val blockedEdge: EdgeId,
        val durationRemainingTicks: Int,
        val cleanupInProgress: Boolean,     // true if player activated Accident Cleaning upgrade
    ) : TrafficEvent
}
```

---

## Metrics and Scoring

**What**: `PerformanceSnapshot` is a timestamped record of three live traffic metrics computed from the simulation state each tick. `ScoreSummary` is the end-of-session summary shown on the game-over screen. **Why**: Keeping metrics as immutable snapshots in a time-series list allows the HUD to graph any window of history without re-querying the simulation.

> **Deep dive**: `specs/components/metrics.md` — computation formula for each metric, sampling frequency, grade thresholds, extensibility contract for alternative scoring modes.

```kotlin
data class PerformanceSnapshot(
    val time: GameTime,
    val carCount: Int,          // vehicles currently in VehicleState.Moving
    val avgVelocity: Float,     // mean NS velocity of moving vehicles; 0f when none moving
    val avgQueueLength: Float,  // total queued vehicles / number of input nodes; 0f when no input nodes
)

data class ScoreSummary(
    val survivedHours: Float,
    val metricGrades: Map<String, Grade>,
)

enum class Grade { S, A, B, C, D, F }
```

---

## Upgrades and Economy

**What**: The player earns currency from completed vehicle trips and spends it on intersection sensor upgrades, automation modules, and global modifiers. Upgrades are tracked in `UpgradeInventory` keyed by location (for intersection upgrades) or as a set (for global/road upgrades). **Why**: Economy constants live in `BalanceConfig` so balance tuning requires no code changes. Per-intersection upgrade cost is fixed (not location-scaled), meaning city growth organically creates spending pressure by multiplying the number of intersections that need investment.

**Trip reward formula**: `reward = baseTripReward × min(perfectTravelTicks / elapsedTicks, 1.0f)`. A vehicle that travels in minimum time earns the full base reward; signal delays and congestion reduce the payout proportionally. The efficiency cap at 1.0 guards against the theoretically impossible case of `elapsed < perfect`. At end of day, force-parked vehicles incur `forceParkPenalty` each (defaulting to 0, inert until balance tuning). The wallet floor is 0: deductions never produce a negative balance.

> **Deep dive**: `specs/components/upgrades-economy.md` — upgrade cost table, upgrade path sequence (ManualControl → FixedTime → InductiveLoop → TrafficCamera), redevelopment refund rules.

```kotlin
sealed interface GlobalUpgrade {
    data object PatientDrivers : GlobalUpgrade       // vehicles reroute instead of gridlocking
    data object AccidentCleaning : GlobalUpgrade     // player can halve accident duration per use
}

sealed interface IntersectionUpgrade {
    data class SensorTierUpgrade(val newTier: SignalTier) : IntersectionUpgrade
    data object PhaseSkipAutomation : IntersectionUpgrade
    data object PriorityModeAutomation : IntersectionUpgrade
}

sealed interface RoadUpgrade {
    data class EdgeUpgrade(val edgeId: EdgeId) : RoadUpgrade
}

data class UpgradeInventory(
    val currency: Float,
    val ownedGlobalUpgrades: Set<GlobalUpgrade>,
    val intersectionUpgrades: Map<IntersectionId, Set<IntersectionUpgrade>>,
    val roadUpgrades: Set<RoadUpgrade>,
)
```

---

## Session and Game State

**What**: `SessionState` is the complete, serialisable root of all game data — everything needed to save, load, and replay a session. `GameState` is the derived, UI-facing projection of that root: it omits raw serialisation fields and adds live metric history and phase for the UI to consume. **Why**: Separating the serialisable root from the UI-facing view keeps serialisation concerns (random seed, savedAt timestamp) out of the composable layer, and lets `GameState` carry pre-derived fields (latestMetrics) without bloating `SessionState`.

**Modules**:
- `SessionState` — `domain/src/commonMain/kotlin/syncro/domain/persistence/` (serialisable domain root)
- `GameState`, `GamePhase`, `ScoreSummary`, `Grade` — `app/src/commonMain/kotlin/syncro/app/game/` (app-layer UI projection; `GamePhase` encodes app-layer flow-control states `Paused` and `SkippingToMorning` that have no meaning at the domain level)

> **Deep dive**: `specs/components/persistence.md` — `PlatformIO` save-file location, atomic write protocol, schema incompatibility handling, `SessionState` field definitions.

```kotlin
// domain/src/commonMain/kotlin/syncro/domain/persistence/SessionState.kt
data class SessionState(
    val city: City,
    val vehicles: List<Vehicle>,
    val greenways: List<Greenway>,
    val activeEvents: List<TrafficEvent>,
    val time: GameTime,
    val inventory: UpgradeInventory,
    val performanceHistory: List<PerformanceSnapshot>,  // bounded rolling window; one sample appended per SimulationEngine.tick()
    val config: BalanceConfig,
    val randomSeed: Long,
    val totalPenaltyTicks: Int,
    val savedAt: Long,
    val intersectionControl: Map<IntersectionId, IntersectionControl>,
    val signalOutput: Map<IntersectionId, SignalOutput>,
    val phaseSchedulerState: Map<IntersectionId, PhaseSchedulerState>,
)
// Pause is NOT a SessionState field. It is app-layer flow control held in GameViewModel's private
// AppControlState; GamePhase.Paused is derived from it. Pause is not persisted.

// app/src/commonMain/kotlin/syncro/app/game/GameState.kt
data class GameState(
    val city: City,
    val vehicles: List<Vehicle>,
    val greenways: List<Greenway>,
    val activeEvents: List<TrafficEvent>,
    val time: GameTime,
    val inventory: UpgradeInventory,
    val latestMetrics: PerformanceSnapshot,                             // == performanceHistory.last() once any tick has run
    val metricsHistory: List<PerformanceSnapshot>,                     // SessionState.performanceHistory (bounded)
    val score: ScoreSummary,                                          // live during play; GamePhase.GameOver carries the same value
    val phase: GamePhase,                                             // derived from AppControlState.isPaused and SessionState; never stored
    val intersectionControl: Map<IntersectionId, IntersectionControl>, // tap handler (isManual) + signal-config panels
    val signalOutput: Map<IntersectionId, SignalOutput>,               // SignalPhaseLayer green-path overlay
    val config: BalanceConfig,                                         // LaneGeometryBuilder; stable within a session
)

sealed interface GamePhase {
    data object Playing : GamePhase
    data object Paused : GamePhase
    data object SkippingToMorning : GamePhase
    data class GameOver(val score: ScoreSummary) : GamePhase
}
```

---

## Randomness Model

**What**: All stochastic behaviour in the simulation is driven by four named `Random` streams, each a separate `kotlin.random.Random` instance, all seeded from `SessionState.randomSeed`. **Why**: A single shared `Random` would entangle city-layout reproducibility with per-tick vehicle behaviour. Separating the streams means each concern is reproducible independently: city evolution is unaffected by traffic patterns, and NS dawdling is unaffected by departure decisions.

### Streams

| Name | Seeded as | Owner | Advanced when |
|---|---|---|---|
| `cityGenRandom` | `Random(randomSeed)` | `CityGenerator` | Session start (`generate`) and each midnight crossing (`generateEvolution`) |
| `orchestratorRandom` | `Random(randomSeed)` | `DayCycleOrchestrator` | Dawn transition (vehicle count variance, home-building assignment) |
| `departureRandom` | `Random(randomSeed)` | `VehicleDepartureScheduler` + `VehicleDestinationSelector` | Every tick, once per eligible building (Bernoulli trial + destination draw) |
| `movementRandom` | `Random(randomSeed)` | `VehicleMovementEngineImpl` | Every tick, once per `Moving` vehicle (NS dawdle step) |

A fifth stream (`eventsRandom`) is reserved for event spawning (emergency vehicles, accidents) but not yet wired.

### Rules

- All four instances are created at the **wiring point** (`Main.kt` / `MainActivity.kt`) immediately after `initialSessionState` returns, from `initialSession.randomSeed`. No stream is created inside a domain or app component.
- No component MUST instantiate `kotlin.random.Random` itself or call `Random.Default`.
- `cityGenRandom` MUST NOT be referenced from any per-tick call path. It is only advanced at session start and at midnight/dawn phase transitions. A reviewer seeing it passed into a tick-level call MUST treat this as a bug.
- Streams are not salted. All four start from the same seed value; isolation is enforced by object identity, not seed divergence.

---

## Core Interfaces
### GameClock

**Layer boundary**: `domain` (defines interface) ← `app` (implements `RealGameClock`)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

**What**: Abstracts in-game time so domain logic never touches wall-clock APIs. One `tick()` call equals exactly one Nagel–Schreckenberg model progression. **Why**: Without this abstraction the domain would depend on `System.currentTimeMillis()`, making deterministic tests impossible. Speed multipliers and pause logic (app-layer concerns) simply change how often `tick()` is called — not the domain's behaviour per call.

> **Deep dive**: `specs/components/simulation-engine.md`

```kotlin
interface GameClock {
    val currentTime: GameTime
    fun tick(): GameTime   // advance by exactly one NS progression; wraps at ticksPerInGameDay
}
```

**Constraints**:
- `tick()` MUST NOT call any wall-clock API (`System.currentTimeMillis`, `System.nanoTime`, etc.).
- `tick()` MUST NOT throw.
- Real-world tick cadence (6–8 ticks/sec at normal speed), speed multipliers (4× for Skip to Morning), and pause state are exclusively `GameLoop` (app layer) concerns — they MUST NOT appear in any `GameClock` implementation.

**Test contract**:

```kotlin
// FakeGameClock — lives in domain/src/commonTest/
class FakeGameClock(
    initialTime: GameTime,
    private val config: BalanceConfig = BalanceConfig(),
) : GameClock {
    override var currentTime = initialTime; private set
    override fun tick(): GameTime { /* advance + wrap */ }
    fun jumpToTick(tick: Int) { /* set directly without intermediate steps */ }
}

// Required tests:
// - After N tick() calls, currentTime.tick == N % config.ticksPerInGameDay
// - tick() increments day by 1 and resets tick to 0 at the day boundary
// - hourOfDay and phase are correctly derived after every tick()
```

---

### SimulationEngine

**Layer boundary**: `domain` (defines interface) ← `app` (implements `SimulationEngineImpl`)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

**What**: The top-level domain interface for advancing the full simulation by one tick. Wraps the orchestrator step, the NS vehicle movement step, metric computation, and gridlock detection. **Why**: Defining this interface in domain lets domain tests drive the full simulation without instantiating any app-layer infrastructure. The implementation lives in app because it needs to wire together `DayCycleOrchestrator`, `VehicleMovementEngine`, and `GameLoop`.

> **Deep dive**: `specs/components/simulation-engine.md`

```kotlin
interface SimulationEngine {
    // Advance by one NS tick. Pure given same SessionState and Random seed. ≤ 8 ms on reference machine.
    // Returns a TickResult: the new authoritative state plus the trip arrivals to surface as UI feedback.
    fun tick(current: SessionState): TickResult
    // Compute the four traffic metrics from a state snapshot. Pure function; no side effects.
    fun computeMetrics(state: SessionState): PerformanceSnapshot
    // True when ≥ gridlockCityThresholdPercent of active vehicles have stationaryTicks ≥ threshold.
    fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean
}
```

**Result types** (defined in `domain/src/commonMain/kotlin/syncro/domain/simulation/`):

```kotlin
// A vehicle reaching its destination this tick. Returned as data from SimulationEngine.tick() so
// the app layer can emit UI feedback (floating "+§reward" labels) without the domain needing a
// logger side-channel.
data class TripArrival(
    val vehicleId: VehicleId,
    val buildingId: BuildingId,
    val reward: Float,
    val perfectTravelTicks: Int,   // scheduledPerfectTravelTicks at arrival; forwarded to diagnostic log
    val elapsedTicks: Int,         // Moving.elapsedTicks at arrival; forwarded to diagnostic log
)

// The result of one simulation tick: the new authoritative state plus transient arrival events.
// Returning events as data (not via a side-channel logger) keeps tick() a pure function and the
// domain→app boundary an honest data flow.
data class TickResult(
    val state: SessionState,
    val arrivals: List<TripArrival> = emptyList(),
)

// Single source of truth for the trip reward formula: baseTripReward × min(perfect/elapsed, 1.0).
fun tripReward(perfectTravelTicks: Int, elapsedTicks: Int, config: BalanceConfig): Float
```

**Constraints**:
- `tick()` MUST be a pure function given the same `SessionState` and the same `departureRandom` + `movementRandom` stream positions.
- `tick()` MUST NOT perform I/O, network calls, or blocking operations.
- All randomness MUST be sourced from the `departureRandom` and `movementRandom` streams (see Randomness Model). `tick()` MUST NOT touch `cityGenRandom` or `orchestratorRandom`.
- `tick()` MUST NOT mutate its input; it returns a new `SessionState` inside `TickResult`.
- `tick()` MUST append one `computeMetrics(result)` sample to `performanceHistory`, capped to the latest `config.performanceHistorySize` entries (rolling window).
- `tick()` MUST be called from `Dispatchers.Default` only; never from `Dispatchers.Main`.

**Test contract**:

```kotlin
// Determinism — required for every SimulationEngine implementation
val state0 = initialState(seed = 42L)
val resultA = engine.tick(state0)
val resultB = engine.tick(state0)
assert(resultA == resultB)

// Required tests:
// - tick() result carries arrivals from the VehicleMovementEngine pass-through
// - isGridlocked returns false when fewer than gridlockCityThresholdPercent vehicles are stationary
// - isGridlocked returns true at or above the threshold
// - computeMetrics returns non-negative values for all four fields on any valid state
```

---

### VehicleMovementEngine

**Layer boundary**: `domain` (defines interface and implementation)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

**What**: The domain component responsible for the full Nagel–Schreckenberg tick — accelerating, braking, dawdling, and advancing every `Moving` vehicle atomically. Handles cross-edge gap computation, intersection cell-occupancy admission, output-node conflict resolution, arrival detection, and stationary tick counting. **Why**: Isolating the NS model into its own interface keeps `SimulationEngine` thin (orchestration only) and makes the movement model independently unit-testable with injected topology and random instances.

> **Deep dive**: `specs/components/vehicles.md`

```kotlin
interface VehicleMovementEngine {
    // Execute the 4-step NS pass atomically for all Moving vehicles. Stateless between calls.
    // Returns a TickResult: the new state plus any trip arrivals credited this tick — surfaced as
    // data rather than leaked through a diagnostic logger side-channel.
    fun tick(state: SessionState, topology: TopologyGraph, random: Random): TickResult
}
```

**Constraints**:
- The `random` parameter MUST be the `movementRandom` stream (see Randomness Model). MUST NOT receive `cityGenRandom`, `orchestratorRandom`, or `departureRandom`.
- All vehicles' tick-N positions MUST be computed from tick-(N-1) state. No vehicle's final position may depend on another vehicle's tick-N movement (fully atomic pass).
- Intersection cell-conflict admission is implemented: before advancing into any cell of an internal path, the engine checks `TopologyIntersection.cellConflicts` for that `CellPos` and blocks the vehicle if any conflicting cell is currently occupied. The check applies to every cell of an internal path, not only cell 0.
- Signal-phase gating is implemented: at `cell == 0` of an internal path, if the path is not in `state.signalOutput[intersectionId].currentPhase.greenPaths`, the vehicle stops unless committed (`velocity − gap_to_stop_line ≥ goOnRedVelocityThreshold`). Greenway conflict-matrix checks are NOT yet implemented; the code MUST retain a clearly marked TODO at that point inside `computeGap`.
- Per-edge velocity cap: when the vehicle's route crosses into an edge with `maxVelocity < effectiveVMax`, `computeGap` returns `gap + newEdge.maxVelocity` early so the NS braking step decelerates the vehicle to the new limit before entry. The conflict check MUST run before this early return to prevent it from being bypassed.
- When two vehicles from different internal paths target the same downstream cell in the same tick, exactly one proceeds (selected by deterministic round-robin on `VehicleId`); the other remains with velocity 0.
- `stationaryTicks` MUST increment by 1 when a vehicle does not advance; MUST reset to 0 when a vehicle advances at least one cell.
- A vehicle reaching its `currentDestination` entrance cell MUST transition to `Parked` in the same tick.

**Test contract**:

```kotlin
// Required tests (all runnable via ./gradlew :domain:check):
// 1. Deterministic fixed-seed scenario: over 20 ticks on a straight 20-cell corridor,
//    the exact sequence of cell positions for every vehicle matches hand-computed NS output.
// 2. No two vehicles ever share a cell at the same tick (assert after every tick in all tests).
// 3. A vehicle blocked at an intersection (downstream cell occupied) stays with velocity 0
//    and resumes within one tick of the cell clearing.
// 4. stationaryTicks increments correctly while blocked; resets to 0 on first advance.
// 5. When ≥ 60% of vehicles exceed gridlockVehicleThresholdTicks, isGridlocked returns true.
```

---

### CityGenerator

**Layer boundary**: `domain` (defines interface and all implementations)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/city/`

**What**: Produces a `City` (tile grid + buildings) for the initial session and optional nightly evolutions. **Why**: The interface decouples the generator strategy (hard-coded, procedural, test fixture) from everything else. Any implementation can be substituted at the injection site in `Main.kt` / `MainActivity` with zero changes to simulation or rendering code. Topology derivation is never the generator's responsibility — `City.create()` always owns that step.

> **Deep dive**: `specs/components/city.md`

```kotlin
interface CityGenerator {
    // Returns a City with a fully derived TopologyGraph. Deterministic given the same Random state.
    fun generate(random: Random): City
    // Returns tile/building changes to apply at night. Default is a no-op empty evolution.
    fun generateEvolution(current: City, random: Random): CityEvolution = CityEvolution.empty()
}
```

**Constraints**:
- `generate()` MUST be deterministic: same `Random` state → equivalent `City` (same tiles, topology, buildings).
- `generate()` and `generateEvolution()` MUST use only the `cityGenRandom` stream passed by the caller (see Randomness Model). MUST NOT instantiate their own `Random`, call `kotlin.random.Random.Default`, `GameClock`, write to files, or read from the network.
- The returned `City` MUST have a fully constructed `TopologyGraph`, a non-empty `buildings` map, and all road tiles connected (BFS-reachable from any road tile).
- Every `Building.occupiedTiles` entry MUST correspond to a `BuildingPart` tile in `city.tiles`.
- Every `Building.entrances` entry MUST be a straight road tile (`isStraightRoadTile() == true`) directly neighbouring the building footprint. Turn tiles, intersections, and dead ends are forbidden as entrances.
- `generateEvolution()` MUST NOT mutate `current`. It returns a value; `City.applyEvolution()` applies it.
- `generateEvolution()` MUST produce a `CityEvolution` that, after `City.applyEvolution()`, leaves all road tiles BFS-connected and no declared intersection arm dangling.

**Test contract**:

```kotlin
// Required tests (using HardCodedCityGenerator as canonical fixture):
// - generate(Random(42)) called twice returns structurally identical Cities
// - BFS from any road tile in the returned City reaches all other road tiles (connectivity)
// - Every Building.occupiedTiles ⊆ tiles where type == BuildingPart
// - Every Building.entrances entry is isStraightRoadTile() and adjacent to at least one occupiedTile
// - generateEvolution() returns CityEvolution.empty() for implementations that don't support growth
```

---

### GameLogger

**Layer boundary**: `domain` (defines interface and `NoOpGameLogger`)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

**What**: A structured event sink for domain-layer diagnostic logging. Receives typed `GameLogEvent` values from stateless domain components (`VehicleDestinationSelector`, `VehicleDepartureScheduler`). **Why**: Domain components need to emit observations without depending on `println` or any platform logging API. Injecting `GameLogger` keeps them platform-free and lets tests inject `NoOpGameLogger` to suppress noise, or a capturing implementation to assert on emitted events.

> **Deep dive**: `specs/components/simulation-engine.md`

```kotlin
interface GameLogger {
    fun log(event: GameLogEvent)  // must not throw; failures must be swallowed internally
}

object NoOpGameLogger : GameLogger {
    override fun log(event: GameLogEvent) = Unit
}
```

**Constraints**:
- `log()` MUST NOT throw regardless of implementation state.
- `log()` is called synchronously from within domain components; it MUST NOT block.
- `NoOpGameLogger` MUST be used in all domain unit tests unless the test specifically asserts on log output.

**Test contract**:

```kotlin
// CapturingGameLogger — use in tests that assert on emitted events
class CapturingGameLogger : GameLogger {
    val events = mutableListOf<GameLogEvent>()
    override fun log(event: GameLogEvent) { events += event }
}

// Required tests:
// - VehicleDepartureScheduler emits exactly one event per building whose Bernoulli trial fires
//   (either DeparturePlanned or DepartureAborted — never both, never neither)
// - VehicleDestinationSelector emits DestinationSelected on success, DestinationSelectionFailed on null
// - A throwing logger implementation does not propagate the exception to the caller
```

**`GameLogEvent` sealed hierarchy** (all subtypes emitted via `GameLogger.log()`):

```kotlin
sealed class GameLogEvent {
    // VehicleDestinationSelector: emitted on success / failure of destination selection
    data class DestinationSelected(val vehicleId: VehicleId, val originBuildingId: BuildingId, val destinationBuildingId: BuildingId, val dayPhase: DayPhase) : GameLogEvent()
    data class DestinationSelectionFailed(val vehicleId: VehicleId, val originBuildingId: BuildingId, val dayPhase: DayPhase, val reason: SelectionFailureReason) : GameLogEvent()

    // VehicleDepartureScheduler: one of these emitted per building per schedule() call
    data class DeparturePlanned(val vehicleId: VehicleId, val sourceBuildingId: BuildingId, val exitCellPos: CellPos, val destinationBuildingId: BuildingId, val dayPhase: DayPhase) : GameLogEvent()
    data class DepartureAborted(val buildingId: BuildingId, val reason: DepartureAbortReason, val dayPhase: DayPhase) : GameLogEvent()

    // SimulationEngineImpl: emitted per vehicle arrival after receiving TickResult from VME
    //   (DestinationReached then CurrencyEarned, using TripArrival.perfectTravelTicks/elapsedTicks)
    data class DestinationReached(val vehicleId: VehicleId, val destinationBuildingId: BuildingId, val perfectTravelTicks: Int, val elapsedTicks: Int) : GameLogEvent()
    data class CurrencyEarned(val vehicleId: VehicleId, val amount: Float, val newTotal: Float) : GameLogEvent()

    // GameViewModel.dispatch(): emitted when a successful UpgradePurchased outcome is observed;
    //   mirrors CurrencyEarned symmetrically for the spend direction.
    data class CurrencySpent(val reason: String, val amount: Int, val newTotal: Float) : GameLogEvent()

    // SimulationEngineImpl: emitted once per tick after performanceHistory is updated
    data class MetricsRecorded(val snapshot: PerformanceSnapshot) : GameLogEvent()

    // SimulationEngineImpl: emitted once at midnight force-park, only when totalPenalty > 0
    data class ForceParkPenaltyApplied(val vehicleCount: Int, val totalPenalty: Float, val actualDeducted: Float, val newTotal: Float) : GameLogEvent()

    // DayCycleOrchestrator
    data class DayPhaseChange(val oldDayPhase: DayPhase, val newDayPhase: DayPhase) : GameLogEvent()
    data class VehiclesCreated(val count: Int, val day: Int) : GameLogEvent()  // emitted after createVehicles() at init and each endNight()

    data object NoDealershipBuildingsWarning : GameLogEvent()
    data object NoResidentialBuildingsWarning : GameLogEvent()
    data class Message(val message: String) : GameLogEvent()
}
```

---

### PlayerAction

**Layer boundary**: `ui` → `app` (one-way event bus); defined in `domain` so both layers share the type without a circular dependency
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

**What**: The sealed interface representing every action the player can take. The UI emits actions; the app-layer `PlayerActionReducer` applies them to `SessionState`. **Why**: A single exhaustive sealed type means the reducer is a complete `when` expression — no stringly-typed events, no missed cases. Business-rule validation (currency, tier order) happens in the app layer; tile-type suitability (`isControllableIntersection()`) is a UI invariant — the UI must never dispatch an action targeting an unsuitable tile.

> **Deep dive**: `specs/components/game-loop.md`

```kotlin
sealed interface PlayerAction {
    data object Pause : PlayerAction
    data object Resume : PlayerAction
    data object SkipToMorning : PlayerAction         // valid only when time.phase == DayPhase.NIGHT

    data class UpgradeSignalTier(val intersectionId: IntersectionId, val targetTier: SignalTierType) : PlayerAction
    data class AddAutomation(val intersectionId: IntersectionId, val automation: IntersectionAutomationRequest) : PlayerAction
    data class SetPhaseDuration(val intersectionId: IntersectionId, val phaseId: String, val newDurationTicks: Int) : PlayerAction
    // Sets an automatic-tier intersection's cycle length. Reducer clamps into
    // [config.minCycleLengthTicks, config.maxCycleLengthTicks]; no-op on ManualControl. No feedback.
    data class SetCycleLength(val intersectionId: IntersectionId, val newCycleLengthTicks: Int) : PlayerAction

    data class DrawGreenway(val intersections: List<IntersectionId>) : PlayerAction
    data class DeleteGreenway(val greenwayId: GreenwayId) : PlayerAction

    data class PurchaseGlobalUpgrade(val upgrade: GlobalUpgrade) : PlayerAction
    data class UpgradeEdge(val edgeId: EdgeId) : PlayerAction
    data class ActivateAccidentCleaning(val eventId: EventId) : PlayerAction
    data class ResolvePriorityConflict(val keepGreenwayId: GreenwayId, val pauseGreenwayId: GreenwayId) : PlayerAction

    // Rotates the active phase index by one step on a ManualControl intersection.
    // UI MUST only dispatch this when isControllableIntersection() == true and signalTier is ManualControl.
    data class AdvancePhase(val intersectionId: IntersectionId) : PlayerAction
}
```

**Validation responsibility**:

Dispatching a `PlayerAction` targeting an `IntersectionId` whose tile does not satisfy `isControllableIntersection()` is a **UI bug**, not a recoverable user error. The app layer does not guard against it and does not emit `UserFeedback.ValidationError` for it. The UI MUST verify tile suitability before calling `dispatch()`.

Business-rule violations (currency, tier order, ownership) are enforced in the app layer and MUST produce no state change and MUST emit `UserFeedback.ValidationError` on the `feedback` SharedFlow.

| Action | App-layer precondition |
|---|---|
| `UpgradeSignalTier` | `inventory.currency >= cost`; target tier is exactly one step above current (`ManualControl → FixedTime → InductiveLoop → TrafficCamera`) |
| `AddAutomation` | Intersection already has `FixedTime` or higher tier |
| `SetCycleLength` | No business-rule failure: no-op on `ManualControl`; value clamped into `[minCycleLengthTicks, maxCycleLengthTicks]`. Direct config change, emits no feedback (like `AdvancePhase`) |
| `DrawGreenway` | All listed intersections are `FixedTime` or higher; they form a connected path |
| `SkipToMorning` | `time.phase == DayPhase.NIGHT` |
| `PurchaseGlobalUpgrade` | Upgrade not already owned; `inventory.currency >= cost` |
| `ActivateAccidentCleaning` | `GlobalUpgrade.AccidentCleaning` is owned |

**Test contract**:

```kotlin
// Required tests:
// - For each action with a business-rule precondition: dispatching with an unsatisfied precondition
//   leaves SessionState unchanged and emits exactly one ValidationError on the feedback flow.
// - For each action with a satisfied precondition: SessionState changes as expected and
//   no ValidationError is emitted.
// - dispatch() is safe to call concurrently from multiple coroutines without deadlocking.
```

---

### GameViewModel

**Layer boundary**: `app` (implements) → `ui` (consumes)
**Module**: `app/src/commonMain/kotlin/syncro/app/game/`

**What**: The contract the UI layer depends on. Exposes `renderFrame` as a conflated `StateFlow<RenderFrame>` — the **sole** simulation-data channel, whose `nextSnapshot` is a `GameState` — plus `feedback` as a transient `SharedFlow` for one-shot notifications and `dispatch()` as a fire-and-forget entry point for player actions. **Why**: The UI must never hold references to any domain service, game loop, or `SessionState` directly. This is the only seam between the two layers — safe to collect from any composable, safe to call `dispatch()` from any UI event handler.

> **Deep dive**: `specs/components/game-loop.md`

```kotlin
abstract class GameViewModel {
    // Sole data channel to the UI; nextSnapshot is GameState. SessionState never crosses this seam.
    abstract val renderFrame: StateFlow<RenderFrame>
    abstract val feedback: SharedFlow<UserFeedback>  // replay=0; missed events are dropped on late subscription
    abstract fun dispatch(action: PlayerAction)       // fire-and-forget; never suspends
}

// Internal seams (not part of the UI contract):
//   - GameViewModel holds a private AppControlState (pause). Pause/Resume PlayerActions are
//     intercepted in dispatch() and never forwarded to GameLoop; GamePhase.Paused is derived from it.
//   - GameLoop reads pause via the internal GameViewModel.isPaused() and drives onTick().
//   - GameLoop calls emitFeedback(f: UserFeedback) after each SimulationEngine.tick() to surface
//     TickResult.arrivals as UserFeedback.TripReward events. This is the only path for domain-originated
//     feedback; dispatch()-originated feedback is emitted directly inside dispatch().

sealed interface UserFeedback {
    data class ValidationError(val message: String) : UserFeedback
    data class UpgradePurchased(val upgradeName: String, val cost: Int) : UserFeedback
    data class GreenwayApplied(val greenwayId: GreenwayId) : UserFeedback
    data class GreenwayConflict(val conflictingIds: Pair<GreenwayId, GreenwayId>) : UserFeedback
    data class RedevelopmentStarted(val refundedAmount: Int) : UserFeedback
    data class EventTriggered(val event: TrafficEvent) : UserFeedback
    data object GameOverTriggered : UserFeedback
    // Emitted once per vehicle arrival by GameLoop (via emitFeedback()) after each SimulationEngine.tick().
    // buildingId positions the floating "+§reward" label in the UI over the arrival building.
    data class TripReward(val buildingId: BuildingId, val amount: Float) : UserFeedback
}
```

**Constraints**:

| Flow | Guarantee |
|---|---|
| `renderFrame` | Conflated `StateFlow` — always the latest frame pair; the UI rendering loop reads it every display frame. |
| `feedback` | `SharedFlow(replay=0, extraBufferCapacity=8)` — transient; events missed by a late collector are dropped, never replayed. |

- `renderFrame` is updated from `Dispatchers.Default` by `GameLoop.onTick()`; `dispatch()` may additionally replace `nextSnapshot` synchronously from any dispatcher (optimistic update).
- `feedback` events MUST be emitted from `Dispatchers.Default`.
- The UI MUST collect both flows on `Dispatchers.Main` via `collectAsState()` / `LaunchedEffect`.
- `dispatch()` MUST apply the action to `renderFrame.nextSnapshot` synchronously before returning, so the UI sees the result before the next `GameLoop` tick (optimistic update). It MUST also enqueue the action to the `GameLoop` channel for the authoritative `SessionState` update.
- `dispatch()` MUST be safe to call from any dispatcher.
- `dispatch()` MUST NOT modify `renderFrame.lastTickNs` or `renderFrame.tickIntervalNs`. Those fields are owned exclusively by `GameLoop` and measure tick cadence, not frame publication time.

**Test contract**:

```kotlin
// Required tests:
// - After onTick(session, tickNs, intervalNs), renderFrame.value.nextSnapshot reflects the session
//   and renderFrame.value.lastTickNs / tickIntervalNs equal the passed values.
// - dispatch(validAction) updates renderFrame.value.nextSnapshot WITHOUT changing lastTickNs/tickIntervalNs.
// - dispatch(Pause) makes renderFrame.value.nextSnapshot.phase == GamePhase.Paused and isPaused() == true.
// - Calling dispatch() from a non-Main coroutine does not deadlock or throw.
// (Action validation / ValidationError feedback tests are deferred to the action-validation feature.)
```

---

### PlatformIO

**Layer boundary**: `domain` (expect declaration) ← `composeApp/desktopMain` + `composeApp/androidMain` (actuals)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/persistence/`

**What**: Abstracts platform-specific file-system paths so session persistence logic in `domain` has no platform imports. Implemented as a Kotlin `expect object` with `actual` implementations per platform. **Why**: Save/load logic can live in domain (where it is testable) without importing `java.io.File` or `android.content.Context` into shared code.

> **Deep dive**: `specs/components/persistence.md`

```kotlin
// commonMain
expect object PlatformIO {
    fun sessionFilePath(): String  // absolute path; directory guaranteed to exist on first call
}

// desktopMain actual: ~/.syncro/session.json
// androidMain actual: context.filesDir/session.json
```

**Save/load protocol** (in `domain/persistence/SessionRepository`):

```kotlin
suspend fun save(state: SessionState) = withContext(Dispatchers.IO) {
    val target = File(PlatformIO.sessionFilePath())
    val tmp = File(target.parent, "session.tmp")
    tmp.writeText(Json.encodeToString(SessionState.serializer(), state))
    tmp.renameTo(target)   // atomic on POSIX; best-effort on Windows
}

suspend fun load(): SessionState? = withContext(Dispatchers.IO) {
    val f = File(PlatformIO.sessionFilePath())
    if (!f.exists()) return@withContext null
    runCatching { Json.decodeFromString(SessionState.serializer(), f.readText()) }.getOrNull()
}
```

**Constraints**:
- Save MUST be called on `Dispatchers.IO` only; never on `Main` or `Default`.
- A failed save MUST log a warning but MUST NOT crash the game or propagate the exception.
- A corrupt, truncated, or schema-incompatible file MUST be silently discarded — `load()` returns `null`.
- The tmp-then-rename write MUST be used to minimise the risk of a partial save on crash.

**Test contract**:

```kotlin
// Required tests (inject a fake PlatformIO pointing to a temp directory):
// - save(state) followed by load() returns a SessionState equal to the original.
// - load() on a non-existent file returns null without throwing.
// - load() on a file containing invalid JSON returns null without throwing.
// - A simulated write failure (read-only directory) does not propagate an exception.
```

---

## Vehicle Departure Pipeline

**Layer boundary**: `domain` (all components: `VehicleDepartureScheduler`, `VehicleDestinationSelector`)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/vehicle/`

**What**: A stateless per-tick flow that decides which parked vehicles depart, where they are going, and what route they follow. Runs once per game tick in the app layer, before the NS movement pass. **Why**: Keeping the pipeline stateless (output depends only on arguments, no mutable fields) makes it trivially deterministic and independently testable. Three separate components allow each stage to be tested in isolation.

> **Deep dive**: `specs/components/vehicles.md`

```
VehicleDepartureScheduler.schedule(dayPhase, departureParams, buildings,
                                    parkedVehiclesByBuilding, topology,
                                    typeWeights, gaussianMap, occupiedCells)
  → Bernoulli trial per building that has parked vehicles (p = departureProbabilityPerBuilding)
  → VehicleDestinationSelector.select(...) → BuildingId?   (type weight × Gaussian spatial weight)
  → for each exit in topology.exitMap[building] (all exits, in order):
      TopologyGraph.shortestPath(exit, buildingEntrancesMap[dest]) → null: skip
                                                                   → non-null: routeExists=true
                                                                               exit in occupiedCells: skip
                                                                               else: chosen exit + pathResult
  → DepartureDecision(vehicleId, sourceBuildingId, exitCellPos,
                       destinationBuildingId, destinationCellPos, route,
                       scheduledPerfectTravelTicks = topology.perfectTravelTime(exitCellPos, destinationCellPos, route, config))
```

**Constraints**:
- At most one `DepartureDecision` per building per call.
- Buildings absent from `parkedVehiclesByBuilding` or with an empty list MUST be skipped entirely — no trial, no log event.
- `departureProbabilityPerBuilding == 0.0` MUST produce an empty result on every call.
- `DepartureDecision.destinationCellPos` MUST be taken verbatim from `ShortestPathResult.destination`. Re-deriving it from `buildingEntrancesMap` may select a different entrance cell than the route was computed for, causing the vehicle to never detect arrival.
- Both `VehicleDepartureScheduler` and `VehicleDestinationSelector` MUST be constructed with the `departureRandom` stream (see Randomness Model). MUST NOT instantiate their own `Random` or call `Random.Default`.
- Both components MUST be stateless between calls — no instance fields mutated during `schedule()` or `select()`.
- Deterministic for a given `departureRandom` stream position.
- When no exit has a valid route: log `DepartureAbortReason.NO_ROUTE`. When at least one routable exit exists but all are occupied: log `DepartureAbortReason.EXITS_OCCUPIED`.

**Test contract**:

```kotlin
// Required tests:
// - Fixed seed produces the exact same List<DepartureDecision> on repeated calls with identical arguments.
// - departureProbabilityPerBuilding = 0.0 → empty result regardless of parked vehicle count.
// - departureProbabilityPerBuilding = 1.0 → every eligible building produces exactly one decision.
// - DepartureDecision.destinationCellPos is present in topology.entranceMap (validates it is a real entrance cell).
// - DepartureDecision.route is non-empty and route.last() leads to an edge containing destinationCellPos.
// - Buildings with no parked vehicles produce no DepartureDecision and no log event.
// - Exit occupied but route exists → EXITS_OCCUPIED (not NO_ROUTE).
// - No route from any exit → NO_ROUTE (regardless of occupied state).
```

---

## Day Cycle Orchestrator

**Layer boundary**: `app` (owns `DayCycleOrchestrator`); calls into `domain` (`CityGenerator`, `GameClock`)
**Module**: `app/src/commonMain/kotlin/syncro/app/game/`

**What**: App-layer component that drives per-tick decisions about vehicle creation and forced parking. Calls `CityGenerator.generateEvolution()` exactly once per midnight crossing and applies it automatically at dawn. **Why**: The orchestrator sits in app (not domain) because it holds mutable phase state and coordinates between the clock, generators, and the simulation loop. The domain itself is tick-by-tick stateless; this component provides the stateful outer scaffolding.

> **Deep dive**: `specs/components/day-cycle.md`

```kotlin
// syncro.app.game.DayCycleOrchestrator
fun onTick(time: GameTime, vehicles: List<Vehicle>): OrchestratorResult
fun endNight(): Boolean        // applies pending evolution; called automatically from onTick() on NIGHT→EARLY_MORNING crossing; public for tests only
fun pendingEvolution(): CityEvolution?

data class OrchestratorResult(
    val vehiclesToPark: List<VehicleId>,    // force-parked when clock crosses 00:00
    val vehiclesToCreate: List<Vehicle>,    // new vehicles released on EARLY_MORNING transition
    val newCity: City? = null,              // non-null when evolution was applied; SimulationEngineImpl must update SessionState.city
)
```

**Constraints**:
- `DayCycleOrchestrator` MUST be constructed with the `orchestratorRandom` stream (see Randomness Model). It passes the `cityGenRandom` stream to `CityGenerator.generateEvolution()`. MUST NOT use `Random.Default` or instantiate its own `Random`.
- `onTick()` MUST complete and its results MUST be applied to `SessionState` before `VehicleMovementEngine.tick()` within every game-loop iteration. This guarantees vehicles created as departures on tick N participate in tick N's NS pass with velocity 1.
- `onTick()` MUST run every tick, including during `NIGHT`. Mid-NIGHT ticks (after force-park, before dawn) produce empty `vehiclesToPark` and `vehiclesToCreate`. There is no tick suspension.
- `endNight()` MUST be a no-op (return `false`) unless the internal phase is `NIGHT`.
- `endNight()` in production MUST only be called from `onTick()` on the `NIGHT → EARLY_MORNING` crossing.
- `CityGenerator.generateEvolution()` MUST be called exactly once per midnight crossing (when `time.phase` transitions to `NIGHT`). It MUST NOT be called during daytime ticks or multiple times per night.
- When `OrchestratorResult.newCity` is non-null, `SimulationEngineImpl` MUST update `SessionState.city`, refresh its cached `topology` reference, and initialise `intersectionControl`, `signalOutput`, and `phaseSchedulerState` entries for any new intersections added by the evolution. Existing entries for T→X promotions MUST be preserved (they are automatically retained because `IntersectionId` is position-keyed).

**`onTick()` transition cases**:

```
Case 1 (midnight crossing):  time.phase == NIGHT && previousPhase != NIGHT
                               → force-park all Moving vehicles; generateEvolution(); currentPhase = NIGHT
Case 2 (dawn crossing):      time.phase == EARLY_MORNING && previousPhase == NIGHT
                               → endNight() (applies evolution, increments day, releases morning vehicles)
Case 3 (daytime change):     time.phase != previousPhase
                               → log DayPhaseChange; currentPhase = time.phase
Case 4 (no change / mid-NIGHT): else → empty result
```

**Test contract**:

```kotlin
// Required tests:
// - Phase transitions fire at the correct tick (derived from DayPhase hour boundaries × ticksPerInGameDay).
// - At the NIGHT crossing, vehiclesToPark contains all currently Moving vehicle IDs.
// - generateEvolution() is called exactly once per simulated NIGHT crossing (no more, no less).
// - endNight() returns false when internal phase != NIGHT.
// - Auto-endNight fires on NIGHT→EARLY_MORNING crossing: vehiclesToCreate is non-empty and currentPhase is EARLY_MORNING.
// - Mid-NIGHT ticks produce empty vehiclesToCreate and vehiclesToPark.
// - vehiclesToCreate on morning transition equals the vehicle count prescribed by the growth polynomial.
```

---

## Rendering Pipeline

**Layer boundary**: `ui` (rendering logic) reads `app` (`RenderFrame` from `GameViewModel.renderFrame`)
**Module**: `app/src/commonMain/kotlin/syncro/app/game/` (`RenderFrame`); `composeApp/src/commonMain/kotlin/syncro/ui/game/` (geometry, path cache, and vehicle drawing)

**What**: The rendering layer operates on exactly two consecutive `GameState` snapshots and a real-time interpolation parameter `α ∈ [0, 1]`. Vehicle positions are interpolated using 1D cubic Hermite interpolation on arc-length along a precomputed per-vehicle route path (`VehicleRenderedPath`), with NS velocity values as tangent magnitudes and Fritsch–Carlson monotone clamping to prevent overshoot. Multi-edge crossings within a single tick are handled automatically — there is no `t_cross` split. **Why**: Decoupling the frame rate (≥60 Hz, up to 120+) from the simulation tick rate via snapshot interpolation means the simulation never changes to support higher refresh rates. 1D arc-length Hermite eliminates the structural bugs of 2D per-edge Hermite: it handles multi-edge traversals in a single tick, eliminates the v=0 lunge-and-return artifact, and removes velocity discontinuities at tile junctions.

> **Deep dive**: `specs/components/rendering.md` — why snapshot interpolation, why 2D per-edge Hermite fails, 1D arc-length design rationale, `VehicleRenderedPath` and `VehiclePathCache` design, the `wholeRoute`/`remainingRoute` distinction and the stutter bug it prevents, roundabout three-segment geometry, building arc animation, Fritsch–Carlson clamp, timing calibration.

```kotlin
// app/game/RenderFrame.kt
data class RenderFrame(
    val prevSnapshot: GameState,   // SessionState MUST NOT appear in RenderFrame
    val nextSnapshot: GameState,
    // GameLoop-owned timing fields. Measure tick cadence, not RenderFrame publication time.
    // Only GameLoop.onTick() may write these. Any other code updating renderFrame
    // (e.g. dispatch() for optimistic updates) MUST preserve their existing values.
    val lastTickNs: Long,        // TimeSource.Monotonic nanoseconds when the last tick completed
    val tickIntervalNs: Long,    // currentTickNs − prevTickNs; dynamically measured, never a constant
)

// Per-frame interpolation factor computed in the UI withFrameNanos loop:
// α = clamp((frameNs − lastTickNs) / tickIntervalNs, 0.0, 1.0)

// composeApp/ui/game/VehicleRenderedPath.kt
// Precomputed arc-length index for one vehicle's whole scheduled route.
// All arc lengths are in tile units (same coordinate space as LaneGeometry).
data class VehicleRenderedPath(
    val routeSignature: List<EdgeId>,      // === VehicleState.Moving.wholeRoute; O(1) staleness detection
    val edgeStartArcLengths: FloatArray,   // prefix-sum; length = routeSignature.size + 1; last = totalArcLength
    val arcLengthPerCell: FloatArray,      // edgeArcLength / cellCount per edge; length = routeSignature.size
    val totalArcLength: Float,
) {
    fun arcLengthAt(routeIdx: Int, cell: Int): Float  // arc-length position of cell centre on route edge
    fun edgeIndexAt(s: Float): Int                    // binary search over edgeStartArcLengths; O(log n)
}

// composeApp/ui/game/VehiclePathCache.kt
class VehiclePathCache {
    @Volatile var paths: Map<VehicleId, VehicleRenderedPath>  // replaced atomically after each tick
    suspend fun update(vehicles: List<Vehicle>, topology: TopologyGraph, geometry: GeometryCache)
}
```

**Constraints**:
- The renderer MUST NOT modify any simulation state. It reads snapshots; it never writes them.
- `lastTickNs` and `tickIntervalNs` are owned by `GameLoop`. Only `GameLoop.onTick()` MUST write them. Any other writer of `renderFrame` (e.g. `dispatch()` for optimistic updates) MUST copy the existing values unchanged and only replace `nextSnapshot`.
- `tickIntervalNs` MUST be the dynamically measured gap between two consecutive tick wall-clock timestamps. Using a fixed constant produces wrong `α` values at any speed other than 1×.
- `LaneGeometry` paths MUST be precomputed once when the topology is built and cached for the lifetime of the `City`. They MUST NOT be recomputed per frame.
- `VehicleRenderedPath` MUST be built from `VehicleState.Moving.wholeRoute` (not `remainingRoute`). Staleness detection is `existing.routeSignature === moving.wholeRoute` — reference equality. Using `remainingRoute` causes a 2-frame teleport at every intersection crossing.
- `VehicleMovementEngineImpl.applyMove` MUST propagate `wholeRoute` by reference (`wholeRoute = moving.wholeRoute`). Constructing a new list — even with the same edges — breaks O(1) staleness detection and triggers O(vehicles × ticks) path rebuilds.
- `VehiclePathCache` MUST live in `composeApp/ui`, not `app/`. Its arc-length computation depends on `LaneGeometry.tileLength`, which is only accessible in the composable layer.
- Every vehicle spawn and despawn MUST be covered by a fade animation. No vehicle may appear or disappear instantaneously at any display frame.

**Test contract**:

```kotlin
// Required tests (./gradlew :composeApp:check):

// Arc-length monotonicity (T031): for a 3-edge route,
//   arcLengthAt(0, 0) < arcLengthAt(0, cellCount-1) < arcLengthAt(1, 0) < ... < arcLengthAt(2, cellCount-1)

// Edge index lookup (T032): edgeIndexAt(edgeStartArcLengths[i] + ε) == i for each i

// v=0 anti-overshoot guard: arcLengthHermite with prev.velocity=0, next.velocity=0, prevCell=C, nextCell=C
//   returns the same position at all t ∈ {0f, 0.5f, 1f}

// Multi-edge interpolation (T037): route [E1(3), E2(3), E3(3)]; prevCell=2 on E1, velocity=5, nextCell=1 on E3.
//   t=0 → position on E1 cell 2; t=0.2 → position inside E2 (not E1 or E3); t=1 → position on E3 cell 1.
//   s(t) is monotone for all t ∈ [0, 1].

// Monotone clamp (T038): fritschCarlsonClamp(m0=10, m1=10, secant=1) produces s(t) ∈ [s0, s1] for all t.

// Road-to-intersection endpoint continuity (T030): last PathPoint of road-lane edge must coincide with
//   first PathPoint of connected intersection internal-path edge (position ≤ 1e-3 tiles, heading ≤ 1e-3 rad).

// Roundabout C0/C1 continuity (T039–T042): for all four approach arms, roundaboutEdge.interpolate(0f/1f)
//   matches entryExitPoints(tilePos, ...) within 1e-3 tiles and heading within 1e-3 radians.

// wholeRoute reference invalidation (T034): cache reused across edge advances (remainingRoute shrinks,
//   wholeRoute reference unchanged); cache rebuilt only on genuine reroute (new wholeRoute reference).
```

---

## TravelTimeCalculator

**Layer boundary**: `domain` (defines and owns)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

**What**: A pure extension function on `TopologyGraph` that computes the minimum possible trip time (in NS ticks) for a single vehicle on a known path, with no other traffic and always-green signals. **Why**: The economy reward formula needs a deterministic, per-trip reference time; computing it on the real simulation state would be non-deterministic and order-dependent.

> **Deep dive**: `specs/components/simulation-engine.md`

```kotlin
fun TopologyGraph.perfectTravelTime(
    from: CellPos,
    to: CellPos,
    path: List<EdgeId>,
    config: BalanceConfig,
): Int
```

**Algorithm**: single-vehicle Nagel–Schreckenberg with `p_dawdle = 0`, empty occupancy, no signal gating. The per-edge `maxVelocity` boundary cap from `VehicleMovementEngineImpl.computeGap` is preserved: vehicles decelerate before entering a lower-speed edge (e.g., `vMaxRoundabout = 1` internal paths). The shared `advancePosition` stepping function is `internal` in `TravelTimeCalculator.kt` and reused by `VehicleMovementEngineImpl`.

**Constraints**:
- MUST return `0` immediately when `from == to`.
- MUST be pure: identical arguments always return the same value.
- MUST NOT consult signal state, occupancy, or `Random`.
- Called once per departure in `VehicleDepartureScheduler.schedule()`; O(path-length) — no caching needed.

**Test contract**:
```kotlin
// T-PTT-01: 3-cell edge (e,0)→(e,2), vMax=5 → 2
// T-PTT-02: multi-edge route, free acceleration → hand-traced result
// T-PTT-03: low-maxVelocity mid-route → result > same route without the speed cap
// T-PTT-04: from == to → 0
// T-PTT-05: same args called twice → same result (purity)
```

---

## BalanceConfig

**What**: The single source of all numeric tuning constants: NS model physics, timing calibration, vehicle growth rates, economy values, spatial Gaussian parameters, cell counts per tile type, and upgrade costs. **Why**: Centralising constants here means balance experimentation — adjusting spawn rates, vehicle counts, gridlock thresholds — requires no changes to simulation logic, only to `BalanceConfig` values. No simulation code may embed a magic number that belongs here.

> **Deep dive**: `specs/components/balance-config.md` — field groupings by domain, derivation of `ticksPerInGameDay` from target minutes/day and ticks/sec, Gaussian sigma scaling formula, departure probability table, economy coefficient rationale.

```kotlin
@Serializable
data class BalanceConfig(
    // Timing: one in-game day = ticksPerInGameDay NS ticks (240 ticks ÷ 2 ticks/sec = 120 real seconds = 2 minutes)
    val ticksPerInGameDay: Int = 240,
    val performanceHistorySize: Int = ticksPerInGameDay,   // rolling cap on SessionState.performanceHistory; one in-game day

    // Signal timing
    val defaultCycleLengthTicks: Int = 60,
    val goOnRedVelocityThreshold: Int = 2,         // vehicle enters on red if velocity − gap ≥ this
    val trafficCameraUpdateIntervalTicks: Int = 5,  // how often TrafficCamera refreshes demand cache
    val minGreenFraction: Float = 0.10f,            // fraction of cycleLength; minimum phase hold before any switch
    val inductiveLoopHistorySize: Int = 5,          // rolling-average window depth for InductiveLoop split

    // NS physics globals; per-edge overrides applied at cell-transition time via TopologyEdge.maxVelocity.
    val vMax: Float = 5f,
    val dawdlingProbability: Float = 0.1f,
    val vMaxRoundabout: Int = 1,              // speed cap on roundabout internal paths; 1 cell/tick gives exact arc-length proportionality

    // Cell counts per tile/path type (all six stored here; construction logic uses no magic numbers)
    val cellsRoadStraight: Int = 3,
    val cellsRoadTurnOuter: Int = 3,
    val cellsRoadTurnInner: Int = 2,
    val cellsInternalStraight: Int = 3,
    val cellsInternalRight: Int = 3,
    val cellsInternalLeft: Int = 4,

    // Vehicle growth
    val vehicleCountBase: Float = 20f,
    val vehicleCountGrowthPerDay: Float = 5f,
    val vehicleCountRngVariance: Float = 0.15f,

    // City generation — initial minimums
    val initialMinIntersections: Int = 10,
    val initialMinXIntersections: Int = 2,
    val initialMinResidential: Int = 5,
    val initialMinDealerships: Int = 1,
    val initialMinFunctional: Int = 5,    // Office + ShoppingMall combined

    // Max tile depth from nearest road a building footprint may extend
    val buildingBlockDepth: Int = 3,

    // Nightly additive growth (Int = added every night; Float = Bernoulli trial probability)
    val newIntersectionsPerNight: Int = 1,
    val newResidentialPerNight: Int = 1,
    val newOfficeProbabilityPerNight: Float = 0.5f,        // ≈ every 2 nights
    val newShoppingMallProbabilityPerNight: Float = 0.33f, // ≈ every 3 nights
    val newGarageProbabilityPerNight: Float = 0.25f,       // ≈ every 4 nights

    // Reconstruction
    val reconstructionProbabilityPerNight: Float = 0.1f,

    // Economy — trip rewards and end-of-day penalties
    val baseTripReward: Float = 10f,      // base currency earned per successful vehicle arrival; scaled by travel-time efficiency
    val forceParkPenalty: Float = 0f,     // currency deducted per vehicle force-parked at midnight; 0f = inert until balance tuning

    // Gridlock detection
    val gridlockCityThresholdPercent: Float = 0.6f,
    val gridlockCityThresholdTicks: Int = 100,
    val gridlockVehicleThresholdTicks: Int = 300,

    // Vehicle behaviour
    val vehicleDwellTimeTicks: Int = 300,
    val rerouteThresholdTicks: Int = 150,

    // Destination selection: 2D Gaussian in tile units, sigma scales with city radius
    val gaussianBaseSigmaTiles: Float = 20f,
    val referenceRadiusTiles: Float = 50f,
    val gaussianSigmaToRadiusRatio: Float = 0.4f,

    // Upgrade costs (fixed; do not scale with city size or purchase history)
    val costFixedTimeSignal: Int = 50,
    val costInductiveLoop: Int = 150,
    val costTrafficCamera: Int = 300,
    val costPhaseSkip: Int = 100,
    val costPriorityMode: Int = 200,
    val costPatientDrivers: Int = 500,
    val costAccidentCleaningPerUse: Int = 75,
    val costEdgeUpgrade: Int = 100,

    // Departure and destination weight tables (keyed by DayPhase)
    val departureParamsByPhase: Map<DayPhase, DepartureParameters> = defaultDepartureParams(),
    val typeWeightsByPhase: Map<DayPhase, Map<BuildingType, Float>> = defaultTypeWeights(),
)
```

---

## Key Invariants (cross-cutting)

| Invariant | Scope |
|---|---|
| One NS tick = one `SimulationEngine.tick()` call; no real-world time in domain | domain |
| Simulation tick rate (ticks/sec) and speed multiplier are `GameLoop` concerns only | app |
| `City.create()` always derives `TopologyGraph`; generators never supply one | domain |
| `remainingRoute[0] == position.edgeId` at all times for `Moving` vehicles | domain |
| `wholeRoute` reference is set once at schedule/reschedule; never replaced within a schedule lifetime | domain |
| At schedule time `wholeRoute` and `remainingRoute` are the same list reference | domain |
| `DepartureDecision.destinationCellPos` must be used verbatim as `Vehicle.currentDestination` | app |
| `DayCycleOrchestrator.onTick()` runs before `VehicleMovementEngine.tick()` per loop iteration | app |
| No vehicle appears or disappears instantaneously; every spawn/despawn has an animation | ui |
| All `TopologyGraph` query methods are thread-safe by immutability | domain |
| Simulation determinism: same `SessionState` + same `Random` seed → same output | domain |
| `TopologyIntersection` is purely structural after `City.create()`; all signal runtime state lives in `SessionState` maps | domain |
| T→X tile promotions automatically preserve `SessionState.intersectionControl` entries after topology rebuild — `IntersectionId` is position-keyed (`TilePos`), so the key is unchanged when the tile type changes | domain/app |
| `cyclePhase ∈ [0.0, 1.0)` is scale-independent: changing `cycleLength` or `split` mid-cycle requires no position remapping | domain |
| Every intersection internal path appears in at least one `SignalPhase`; phases are NOT a strict partition | domain |
| No phase switch until `ticksInCurrentPhase ≥ round(minGreenFraction × cycleLength)`, unless `split[currentIdx] == 0f` | domain |
| Greenway `cyclePhase` invariant: `cyclePhaseₖ = (cyclePhase₀ + Bₖ[pₖ] − B₀[p₀] − Tₖ/C) mod 1` holds after any cycleLength change | domain |
| `computeApproachQueues()` is called once per tick before `SplitProvider.compute()`; same snapshot is available to `MetricsCollector` | app |
| `SessionState.performanceHistory` is a bounded rolling window of `config.performanceHistorySize`; one sample appended per `SimulationEngine.tick()` | app |
| `GameState` is the only simulation-data type crossing the `app → ui` boundary; `SessionState` never appears in `RenderFrame` or `composeApp` | app/ui |
| Pause lives in `GameViewModel`'s private `AppControlState`, never in `SessionState`; not persisted | app |
| `Moving.scheduledPerfectTravelTicks` is set once at departure and carried unchanged through every `applyMove` within the trip | domain |
| `Moving.elapsedTicks` increments exactly once per NS tick regardless of movement; resets only on reschedule | domain |
| Trip reward efficiency is clamped to `[0, 1]`; `UpgradeInventory.currency` can only increase from rewards, never decrease | domain |
| `ForceParkPenaltyApplied` is emitted only when `forceParkPenalty × vehicleCount > 0`; wallet floor after deduction is 0 | app |
| `DestinationReached` is always emitted immediately before `CurrencyEarned` for the same vehicle arrival | domain |

---

## Component Documentation Index

Each file in `specs/components/` is the organ to this skeleton. Component files explain the internal mechanics and business philosophy of a specific domain: why it was designed this way, what the player experiences when it works or breaks, how its core algorithms reason (in plain language or high-level pseudocode), and which invariants are load-bearing. They do not repeat type signatures or implementation detail — those live in the code.

| File | What it explains |
|---|---|
| `specs/components/topology-graph.md` | Why the tile grid is the wrong structure for simulation; how cells/edges/nodes map to road geometry; the spawn/arrival contract; multi-target Dijkstra logic; cell-count design rationale |
| `specs/components/city.md` | Why city and topology are always co-derived; the tile grammar (road compatibility, intersection arm rules, segment length, turn tile constraints); building placement rules and entrance cell capacity; nightly growth model and expansion attachment strategies; `GaussianSpatialMap` purpose and spatial weighting rationale; procedural generator rules and failure modes |
| `specs/components/buildings.md` | The entrance-tile vs. entrance-cell distinction; why exit and entrance cells are separate; the no-release-without-parked-vehicle rule and its game-feel motivation |
| `specs/components/vehicles.md` | The Nagel–Schreckenberg model four steps and what each does to traffic flow; gap computation across edge boundaries; how gridlock emerges and is detected; the departure pipeline decision flow |
| `specs/components/signal-control.md` | What signal tiers mean for the player's agency; the cycle-position model and why it is robust to mid-cycle parameter changes; fair-share attribution formula; minimum green invariant; go-on-red rule; how greenway offsets interact with phase cycling |
| `specs/components/greenways.md` | The green-wave coordination idea; the undirected tree structure and why it supersedes the implication list; cyclePhase offset derivation formula; root selection; why crossing greenways are rejected in v1 |
| `specs/components/day-cycle.md` | How time-of-day shapes spawn pressure and destination choices; the midnight force-park rationale; the `DayCycleOrchestrator` 4-case transition model; why the clock runs continuously through `NIGHT` and auto-endNight fires at dawn |
| `specs/components/simulation-engine.md` | Tick ordering and why it matters; determinism model; how the NS pass, departure pipeline, and orchestrator fit together within one tick budget |
| `specs/components/rendering.md` | Why snapshot interpolation decouples render rate from tick rate; why 2D per-edge Hermite fails and how 1D arc-length Hermite fixes it structurally; `VehicleRenderedPath`/`VehiclePathCache` design; `wholeRoute` vs `remainingRoute` distinction and the stutter bug it prevents; roundabout three-segment geometry; building arc animation; Fritsch–Carlson monotone clamp; timing calibration rationale |
| `specs/components/game-loop.md` | How player actions flow from UI to domain state; validation philosophy; feedback emission semantics |
| `specs/components/persistence.md` | Atomic write rationale; schema incompatibility policy; what "silently discard" means for player experience |
| `specs/components/upgrades-economy.md` | The economy loop and why it creates natural spending pressure as the city grows; trip value formula rationale; daily income cap motivation |
| `specs/components/metrics.md` | What each of the four metrics measures and why it was chosen; how grades are computed; the relationship between metrics and the game-over condition |
| `specs/components/balance-config.md` | Why all tuning constants are centralised; calibration derivations; design intent behind key default values |
