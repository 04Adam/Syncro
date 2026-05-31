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
    val maxVelocity: Int = Int.MAX_VALUE,  // per-edge NS velocity cap; Int.MAX_VALUE = no limit
)

// An intersection tile with its signal-control logic.
// Inputs and outputs are topology nodes; internal paths connect them.
// `phases` and `cellConflicts` are hard-coded per tile type at graph derivation time.
// Each entry in cellConflicts maps a cell on one internal path to the cells on other internal
// paths that physically overlap with it; a vehicle may not enter a cell if any conflicting cell
// is already occupied. Roundabouts use a ring-segment model; regular intersections use a
// chord-crossing model. The map is empty for cells that have no conflicting counterparts.
data class TopologyIntersection(
    val id: IntersectionId,
    val inputs: Map<CardinalDir, NodeId>,   // incoming-traffic node per connected side
    val outputs: Map<CardinalDir, NodeId>,  // outgoing-traffic node per connected side
    val internalPaths: Set<EdgeId>,         // topology edges internal to this tile
    val phases: List<SignalPhase>,          // signal phases intrinsic to this tile type
    val cellConflicts: Map<CellPos, List<CellPos>>,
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
    // Inverse of entranceMap: per building, all arrival-detection cells.
    val buildingEntrancesMap: Map<BuildingId, List<CellPos>> = emptyMap(),
)

fun TopologyGraph.cellPosToTileLocation(pos: CellPos): TileLocation? = cellPosIndex[pos]

// Result of a shortest-path query: the ordered edge sequence and the exact destination cell chosen.
data class ShortestPathResult(val route: List<EdgeId>, val destination: CellPos)

fun TopologyGraph.shortestPath(from: CellPos, destinations: List<CellPos>): ShortestPathResult? {
    if (from in destinations) return ShortestPathResult(emptyList(), from)

    val fromEdge = edges[from.edgeId] ?: return null
    // remaining cells on the starting edge (cells after `from` up to the end)
    val startDist = fromEdge.cellCount - from.cell

    // destination edges keyed by the node that starts them, with offset into that edge
    data class DestInfo(val edgeId: EdgeId, val cellOffset: Int)
    val destByFromNode = buildMap<NodeId, MutableList<DestInfo>> {
        for (dest in destinations) {
            val edge = edges[dest.edgeId] ?: continue
            getOrPut(edge.from) { mutableListOf() }.add(DestInfo(dest.edgeId, dest.cell))
        }
    }

    // dist[nodeId] = minimum cell-distance from `from` to reach that node
    val dist = mutableMapOf<NodeId, Int>()
    // prev[nodeId] = (prevNode, edgeId used to arrive)
    val prev = mutableMapOf<NodeId, Pair<NodeId?, EdgeId>>()
    // priority queue: (distance, nodeId)
    val pq = java.util.PriorityQueue<Pair<Int, NodeId>>(compareBy { it.first })

    fun relax(node: NodeId, d: Int, via: Pair<NodeId?, EdgeId>) {
        if (d < (dist[node] ?: Int.MAX_VALUE)) {
            dist[node] = d
            prev[node] = via
            pq.add(d to node)
        }
    }

    relax(fromEdge.to, startDist, null to from.edgeId)

    var bestDist = Int.MAX_VALUE
    var bestNode: NodeId? = null
    var bestDestInfo: DestInfo? = null

    while (pq.isNotEmpty()) {
        val (d, u) = pq.poll()
        if (d > (dist[u] ?: Int.MAX_VALUE)) continue  // stale entry
        if (d >= bestDist) break  // cannot improve

        // Check if any destination is reachable via an edge starting at u
        val destsHere = destByFromNode[u]
        if (destsHere != null) {
            for (info in destsHere) {
                val candidate = d + info.cellOffset + 1  // +1: at least one cell into the dest edge
                if (candidate < bestDist) {
                    bestDist = candidate
                    bestNode = u
                    bestDestInfo = info
                }
            }
        }

        // Expand through intersection internal paths then outgoing road edges
        for (edge in edges.values) {
            if (edge.from != u) continue
            relax(edge.to, d + edge.cellCount, u to edge.id)
        }
    }

    if (bestNode == null) return null
    val destInfo = checkNotNull(bestDestInfo)

    // Reconstruct path: walk prev map from bestNode back to the seed
    val reversed = mutableListOf<EdgeId>()
    reversed.add(destInfo.edgeId)

    var cur: NodeId? = bestNode
    while (cur != null) {
        val (prevNode, edgeId) = prev[cur] ?: break
        reversed.add(edgeId)
        cur = prevNode
    }

    reversed.reverse()
    return ShortestPathResult(reversed, CellPos(destInfo.edgeId, destInfo.cellOffset))
}
