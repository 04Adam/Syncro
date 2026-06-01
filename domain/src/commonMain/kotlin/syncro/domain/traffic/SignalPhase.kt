package syncro.domain.traffic

import syncro.domain.city.EdgeId

data class SignalPhase(
    val id: String,
    val greenPaths: Set<EdgeId>,    // intersection-internal edges with right-of-way this phase
)
