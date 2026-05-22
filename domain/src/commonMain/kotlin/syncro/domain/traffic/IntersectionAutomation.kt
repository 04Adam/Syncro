package syncro.domain.traffic

import syncro.domain.city.GreenwayId

sealed interface IntersectionAutomation {
    data object PhaseSkip : IntersectionAutomation
    data object PriorityMode : IntersectionAutomation
    data class GreenwayNode(
        val greenwayId: GreenwayId,
        val phaseOffset: Int,  // tick offset assigned by greenway coordinator
    ) : IntersectionAutomation
}

sealed interface IntersectionAutomationRequest {
    data object PhaseSkip : IntersectionAutomationRequest
    data object PriorityMode : IntersectionAutomationRequest
}
