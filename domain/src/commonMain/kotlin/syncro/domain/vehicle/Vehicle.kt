package syncro.domain.vehicle

import syncro.domain.city.BuildingId
import syncro.domain.city.CellPos
import syncro.domain.city.VehicleId

data class Vehicle(
    val id: VehicleId,
    val homeBuilding: BuildingId,
    val currentDestination: CellPos,  // entrance cell (CellPos derived from destination building's entrance TilePos via TopologyGraph); vehicle disappears on arrival
    val state: VehicleState,
    val isEmergency: Boolean = false,
)
