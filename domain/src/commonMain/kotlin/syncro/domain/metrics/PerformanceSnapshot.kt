package syncro.domain.metrics

import syncro.domain.persistence.SessionState
import syncro.domain.simulation.GameTime
import syncro.domain.traffic.computeApproachQueues
import syncro.domain.vehicle.VehicleState

data class PerformanceSnapshot(
    val time: GameTime,
    val carCount: Int,
    val avgVelocity: Float,
    val avgQueueLength: Float,
)

fun computePerformanceSnapshot(state: SessionState): PerformanceSnapshot {
    val moving = state.vehicles.filter { it.state is VehicleState.Moving }
    val carCount = moving.size
    val avgVelocity = if (moving.isEmpty()) 0f
        else moving.sumOf { (it.state as VehicleState.Moving).velocity }.toFloat() / carCount
    val topology = state.city.topology
    val queues = computeApproachQueues(topology, state.vehicles)
    val inputNodeCount = topology.nodes.values.count { it.isInput }
    val avgQueueLength = if (inputNodeCount == 0) 0f
        else queues.values.sumOf { it.size }.toFloat() / inputNodeCount
    return PerformanceSnapshot(state.time, carCount, avgVelocity, avgQueueLength)
}
