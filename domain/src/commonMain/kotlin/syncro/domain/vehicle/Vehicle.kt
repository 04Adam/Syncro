package syncro.domain.vehicle

import syncro.domain.city.BuildingId
import syncro.domain.city.VehicleId

data class Vehicle(
    val id: VehicleId,
    val homeBuilding: BuildingId,
    val currentDestination: BuildingId,
    val state: VehicleState,
    val speed: Float,
    val isEmergency: Boolean = false,
)
