package syncro.domain.events

import syncro.domain.city.BuildingId
import syncro.domain.city.EventId
import syncro.domain.city.RoadSegmentId
import syncro.domain.city.VehicleId
import syncro.domain.simulation.GameTime

sealed interface TrafficEvent {
    val id: EventId
    val startTime: GameTime

    data class EmergencyVehicle(
        override val id: EventId,
        override val startTime: GameTime,
        val vehicleId: VehicleId,
        val destination: BuildingId,
        val penaltyAccumulatedSeconds: Int,
    ) : TrafficEvent

    data class Accident(
        override val id: EventId,
        override val startTime: GameTime,
        val blockedSegment: RoadSegmentId,
        val durationRemainingSeconds: Int,
        val cleanupInProgress: Boolean,
    ) : TrafficEvent
}
