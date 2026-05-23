package syncro.app.game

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
}
