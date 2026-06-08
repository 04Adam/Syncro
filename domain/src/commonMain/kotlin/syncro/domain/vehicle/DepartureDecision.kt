package syncro.domain.vehicle

import syncro.domain.city.BuildingId
import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId
import syncro.domain.city.VehicleId

data class DepartureDecision(
    val vehicleId: VehicleId,
    val sourceBuildingId: BuildingId,
    val exitCellPos: CellPos,
    val destinationBuildingId: BuildingId,
    val destinationCellPos: CellPos,
    val route: List<EdgeId>,
    // topology.perfectTravelTime(exitCellPos, destinationCellPos, route, config); carried into
    // VehicleState.Moving.scheduledPerfectTravelTicks so the builder needn't recompute it.
    val scheduledPerfectTravelTicks: Int,
)
