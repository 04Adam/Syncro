package syncro.domain.city

import syncro.domain.traffic.IntersectionAutomation
import syncro.domain.traffic.SignalTier

sealed interface IntersectionType {
    data object X : IntersectionType
    data object T : IntersectionType
    data object Roundabout : IntersectionType
}

data class Intersection(
    val id: IntersectionId,
    val position: Vec2,
    val type: IntersectionType,
    val signalTier: SignalTier,
    val automations: Set<IntersectionAutomation>,
    val connectedSegments: Set<RoadSegmentId>,
    val currentPhaseIndex: Int = 0,
    val phaseElapsedSeconds: Int = 0,
)
