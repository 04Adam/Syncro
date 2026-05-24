package syncro.domain.city

import syncro.domain.traffic.IntersectionAutomation
import syncro.domain.traffic.SignalPhase
import syncro.domain.traffic.SignalTier

// A node in the topology graph: one directional port (input or output) on an intersection tile.
// Inputs receive arriving vehicles; outputs emit departing vehicles.
data class TopologyNode(
    val id: NodeId,
    val intersectionId: IntersectionId,  // which intersection this port belongs to
    val direction: CardinalDir,          // which side of the tile
    val isInput: Boolean,                // true = arriving traffic; false = departing traffic
)

// A directed edge in the topology graph: a fixed-length sequence of Nagel–Schreckenberg cells.
// Either a road lane spanning one or more road tiles between two intersections,
// or an internal path within a single intersection tile.
data class TopologyEdge(
    val id: EdgeId,
    val from: NodeId,
    val to: NodeId,
    val cellCount: Int,
    val isIntersectionPath: Boolean,  // true = internal intersection path; false = road lane
)

// An intersection tile with its signal-control logic.
// Inputs and outputs are topology nodes; internal paths connect them.
// `phases` and `conflicts` are hard-coded per tile type at graph derivation time;
// roundabouts have exactly one phase with all internalPaths in greenPaths and an empty conflict set.
data class TopologyIntersection(
    val id: IntersectionId,
    val inputs: Map<CardinalDir, NodeId>,   // incoming-traffic node per connected side
    val outputs: Map<CardinalDir, NodeId>,  // outgoing-traffic node per connected side
    val internalPaths: Set<EdgeId>,         // topology edges internal to this tile
    val phases: List<SignalPhase>,          // signal phases intrinsic to this tile type
    val conflicts: Set<Pair<EdgeId, EdgeId>>,
    val signalTier: SignalTier,
    val automations: Set<IntersectionAutomation>,
    val currentPhaseIndex: Int = 0,
    val phaseElapsedTicks: Int = 0,
)

// Rendering position within a tile for a vehicle occupying a specific road-lane cell.
// progression ∈ (0.0, 1.0]: values near 0 = tile entry, 1.0 = tile exit.
data class TileLocation(
    val tilePos: TilePos,
    val edgeId: EdgeId,
    val progression: Float,
) {
    init {
        require(progression > 0f && progression <= 1f) {
            "progression must be in (0.0, 1.0], got $progression"
        }
    }
}

// The full topology graph derived from the tile grid.
// Rebuilt whenever the tile grid changes (city growth, accident resolution, etc.).
data class TopologyGraph(
    val nodes: Map<NodeId, TopologyNode>,
    val edges: Map<EdgeId, TopologyEdge>,
    val intersections: Map<IntersectionId, TopologyIntersection>,
    // Road-lane cell → tile position and progression within that tile (O(1) lookup).
    // Internal path cells are absent; querying them returns null.
    val cellPosIndex: Map<CellPos, TileLocation> = emptyMap(),
    // Per building: all spawn (exit) cells across all entrance tiles, 2 per entrance tile.
    val exitMap: Map<BuildingId, List<CellPos>> = emptyMap(),
    // Each arrival-detection (entrance) cell → its building; disjoint from exitMap values.
    val entranceMap: Map<CellPos, BuildingId> = emptyMap(),
)

fun TopologyGraph.cellPosToTileLocation(pos: CellPos): TileLocation? = cellPosIndex[pos]
