package syncro.domain.simulation

import syncro.domain.city.EdgeId
import syncro.domain.city.EventId
import syncro.domain.city.GreenwayId
import syncro.domain.city.IntersectionId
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
        val newDurationTicks: Int,
    ) : PlayerAction

    // Sets the cycle length (total ticks per signal cycle) of an automatic intersection. The reducer
    // clamps newCycleLengthTicks into [BalanceConfig.minCycleLengthTicks, maxCycleLengthTicks].
    // UI MUST only dispatch this for an intersection whose signalTier is FixedTime or higher.
    data class SetCycleLength(
        val intersectionId: IntersectionId,
        val newCycleLengthTicks: Int,
    ) : PlayerAction

    // Player draws a greenway through a sequence of intersection tiles in order.
    // Which internal paths to coordinate is resolved by the greenway algorithm.
    data class DrawGreenway(
        val intersections: List<IntersectionId>,
    ) : PlayerAction

    data class DeleteGreenway(
        val greenwayId: GreenwayId,
    ) : PlayerAction

    data class PurchaseGlobalUpgrade(
        val upgrade: GlobalUpgrade,
    ) : PlayerAction

    // TODO: road edge upgrade semantics (advancement rate) need further design
    data class UpgradeEdge(
        val edgeId: EdgeId,
    ) : PlayerAction

    data class ActivateAccidentCleaning(
        val eventId: EventId,
    ) : PlayerAction

    data class ResolvePriorityConflict(
        val keepGreenwayId: GreenwayId,
        val pauseGreenwayId: GreenwayId,
    ) : PlayerAction

    data class AdvancePhase(
        val intersectionId: IntersectionId,
    ) : PlayerAction
}
