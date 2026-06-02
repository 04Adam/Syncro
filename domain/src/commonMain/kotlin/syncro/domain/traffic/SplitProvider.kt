package syncro.domain.traffic

import syncro.domain.city.IntersectionId
import syncro.domain.city.NodeId
import syncro.domain.city.TopologyGraph
import syncro.domain.persistence.SessionState

interface SplitProvider {
    // Returns (cycleLength, split, updatedCameraState) for each intersection.
    // Stateless except for TrafficCamera cache, which is read from and written to PhaseSchedulerState.
    // approachQueues must be pre-computed by the caller via computeApproachQueues().
    fun compute(
        state: SessionState,
        topology: TopologyGraph,
        approachQueues: Map<NodeId, List<QueueEntry>>,
    ): Map<IntersectionId, Triple<Int, List<Float>, CameraObservationState>>
}
