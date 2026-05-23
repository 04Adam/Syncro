package syncro.domain.events

import syncro.domain.city.BuildingId
import syncro.domain.city.EdgeId
import syncro.domain.city.EventId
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
        val penaltyAccumulatedTicks: Int,
    ) : TrafficEvent

    data class Accident(
        override val id: EventId,
        override val startTime: GameTime,
        val blockedEdge: EdgeId,
        val durationRemainingTicks: Int,
        val cleanupInProgress: Boolean,
    ) : TrafficEvent
}
