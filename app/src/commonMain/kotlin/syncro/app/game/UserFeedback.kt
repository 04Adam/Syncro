package syncro.app.game

import syncro.domain.city.BuildingId
import syncro.domain.city.GreenwayId
import syncro.domain.events.TrafficEvent

sealed interface UserFeedback {
    data class ValidationError(val message: String) : UserFeedback
    data class UpgradePurchased(val upgradeName: String, val cost: Int) : UserFeedback
    data class GreenwayApplied(val greenwayId: GreenwayId) : UserFeedback
    data class GreenwayConflict(val conflictingIds: Pair<GreenwayId, GreenwayId>) : UserFeedback
    data class RedevelopmentStarted(val refundedAmount: Int) : UserFeedback
    data class EventTriggered(val event: TrafficEvent) : UserFeedback
    data object GameOverTriggered : UserFeedback

    // Emitted once per vehicle arrival: the currency earned by that trip, plus the building it
    // reached so the UI can position a floating "+§reward" label over it for a moment.
    data class TripReward(val buildingId: BuildingId, val amount: Float) : UserFeedback
}
