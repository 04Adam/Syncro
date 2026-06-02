package syncro.domain.traffic

import syncro.domain.city.GreenwayId

sealed interface IntersectionAutomation {
    data object PhaseSkip : IntersectionAutomation
    data object PriorityMode : IntersectionAutomation
    data class GreenwayNode(
        val greenwayId: GreenwayId,
        val travelTicksFromRoot: Int,  // cumulative road travel time from greenway root to this intersection in ticks; immutable after creation
    ) : IntersectionAutomation
}

sealed interface IntersectionAutomationRequest {
    data object PhaseSkip : IntersectionAutomationRequest
    data object PriorityMode : IntersectionAutomationRequest
}
