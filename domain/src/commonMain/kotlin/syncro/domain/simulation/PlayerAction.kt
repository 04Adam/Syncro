package syncro.domain.simulation

import syncro.domain.city.EventId
import syncro.domain.city.GreenwayId
import syncro.domain.city.IntersectionId
import syncro.domain.city.RoadSegmentId
import syncro.domain.traffic.IntersectionAutomationRequest
import syncro.domain.traffic.SignalTierType

sealed interface PlayerAction {

    data object Pause : PlayerAction
    data object Resume : PlayerAction
    data object SkipToMorning : PlayerAction

    data class UpgradeSignalTier(
        val intersectionId: IntersectionId,
        val targetTier: SignalTierType,
    ) : PlayerAction

    data class AddAutomation(
        val intersectionId: IntersectionId,
        val automation: IntersectionAutomationRequest,
    ) : PlayerAction

    data class SetPhaseDuration(
        val intersectionId: IntersectionId,
        val phaseId: String,
        val newDurationSeconds: Int,
    ) : PlayerAction

    data class DrawGreenway(
        val intersections: List<IntersectionId>,
    ) : PlayerAction

    data class DeleteGreenway(
        val greenwayId: GreenwayId,
    ) : PlayerAction

    data class PurchaseGlobalUpgrade(
        val upgrade: GlobalUpgrade,
    ) : PlayerAction

    data class UpgradeSpeedLimit(
        val segmentId: RoadSegmentId,
    ) : PlayerAction

    data class ActivateAccidentCleaning(
        val eventId: EventId,
    ) : PlayerAction

    data class ResolvePriorityConflict(
        val keepGreenwayId: GreenwayId,
        val pauseGreenwayId: GreenwayId,
    ) : PlayerAction
}
