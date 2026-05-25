package syncro.domain.vehicle

import syncro.domain.city.BuildingId
import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId

sealed interface VehicleState {
    data class Parked(
        val buildingId: BuildingId,
        val dwellRemainingTicks: Int,
    ) : VehicleState

    // Vehicle occupies a discrete cell on a topology edge.
    // velocity = 0 and stationaryTicks ≥ gridlockVehicleThresholdTicks indicates a gridlocked vehicle.
    data class Moving(
        val position: CellPos,
        val velocity: Int = 1,
        val stationaryTicks: Int = 0,
        val remainingRoute: List<EdgeId>,
    ) : VehicleState
}
