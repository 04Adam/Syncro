package syncro.domain.traffic

import syncro.domain.city.RoadSegmentId

data class SignalPhase(
    val id: String,
    val allowedExits: Set<RoadSegmentId>,
    val greenDuration: Int,
    val phaseOffset: Int = 0,
)
