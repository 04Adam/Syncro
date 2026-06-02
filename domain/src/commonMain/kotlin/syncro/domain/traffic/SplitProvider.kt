package syncro.domain.traffic

import syncro.domain.city.IntersectionId
import syncro.domain.city.NodeId
import syncro.domain.city.TopologyGraph
import syncro.domain.persistence.SessionState

data class SplitOutput(
    val cycleLength: Int,
    val split: List<Float>,
    val cameraState: CameraObservationState,
    val inductiveLoopState: InductiveLoopCacheState,
)

interface SplitProvider {
    // Stateless except for TrafficCamera and InductiveLoop caches, which are read from and written
    // to PhaseSchedulerState. approachQueues must be pre-computed by the caller.
    fun compute(
        state: SessionState,
        topology: TopologyGraph,
        approachQueues: Map<NodeId, List<QueueEntry>>,
    ): Map<IntersectionId, SplitOutput>
}
