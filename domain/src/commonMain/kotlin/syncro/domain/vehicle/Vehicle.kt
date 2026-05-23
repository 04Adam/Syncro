package syncro.domain.vehicle

import syncro.domain.city.BuildingId
import syncro.domain.city.CellPos
import syncro.domain.city.VehicleId

data class Vehicle(
    val id: VehicleId,
    val homeBuilding: BuildingId,
    val currentDestination: CellPos,  // entrance cell; vehicle disappears when it arrives here
    val state: VehicleState,
    val isEmergency: Boolean = false,
)
