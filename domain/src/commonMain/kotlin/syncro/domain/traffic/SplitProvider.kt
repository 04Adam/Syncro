package syncro.domain.traffic

import syncro.domain.city.IntersectionId
import syncro.domain.city.TopologyGraph
import syncro.domain.persistence.SessionState

interface SplitProvider {
    // Returns (cycleLength, split, updatedCameraState) for each intersection.
    // Stateless except for TrafficCamera cache, which is read from and written to PhaseSchedulerState.
    fun compute(
        state: SessionState,
        topology: TopologyGraph,
    ): Map<IntersectionId, Triple<Int, List<Float>, CameraObservationState>>
}
