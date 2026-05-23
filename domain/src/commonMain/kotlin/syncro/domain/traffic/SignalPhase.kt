package syncro.domain.traffic

import syncro.domain.city.EdgeId

data class SignalPhase(
    val id: String,
    val greenPaths: Set<EdgeId>,    // intersection-internal edges with right-of-way this phase
    val greenDurationTicks: Int,
    val phaseOffset: Int = 0,       // tick offset into shared cycle; assigned by greenway algorithm
)
