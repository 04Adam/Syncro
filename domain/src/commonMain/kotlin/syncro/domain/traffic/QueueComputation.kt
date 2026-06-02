package syncro.domain.traffic

import syncro.domain.city.EdgeId
import syncro.domain.city.NodeId
import syncro.domain.city.TopologyGraph
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState

data class QueueEntry(
    val vehicle: Vehicle,
    val intendedInternalPath: EdgeId,  // remainingRoute[1]; always an intersection-path edge
)

// For each intersection input node: the queue of vehicles waiting at the front of the approach edge.
// Queue = connected run from the front (highest cell index) with velocity ≤ 1 and consecutive
// gaps ≤ 1 empty cell (prevCell − currCell ≤ 2). Only the final approach edge is examined.
fun computeApproachQueues(
    topology: TopologyGraph,
    vehicles: List<Vehicle>,
): Map<NodeId, List<QueueEntry>> {
    val vehiclesByEdge = buildMap<EdgeId, MutableList<Vehicle>> {
        for (v in vehicles) {
            val moving = v.state as? VehicleState.Moving ?: continue
            getOrPut(moving.position.edgeId) { mutableListOf() }.add(v)
        }
    }

    return buildMap {
        for ((nodeId, node) in topology.nodes) {
            if (!node.isInput) continue
            val approachEdge = topology.edges.values
                .firstOrNull { !it.isIntersectionPath && it.to == nodeId } ?: continue
            val vehiclesOnEdge = vehiclesByEdge[approachEdge.id]
                ?.sortedByDescending { (it.state as VehicleState.Moving).position.cell }
                ?: continue

            val queue = mutableListOf<QueueEntry>()
            var prevCell: Int? = null
            for (v in vehiclesOnEdge) {
                val moving = v.state as VehicleState.Moving
                val cell = moving.position.cell
                if (moving.velocity > 1) break
                if (prevCell != null && prevCell!! - cell > 2) break
                val intendedPath = moving.remainingRoute.getOrNull(1) ?: continue
                queue.add(QueueEntry(v, intendedPath))
                prevCell = cell
            }

            if (queue.isNotEmpty()) put(nodeId, queue)
        }
    }
}
