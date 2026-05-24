package syncro.domain.simulation

import syncro.domain.city.BuildingId
import syncro.domain.city.CellPos
import syncro.domain.city.VehicleId

sealed class GameLogEvent {
    data class DestinationSelected(
        val vehicleId: VehicleId,
        val originBuildingId: BuildingId,
        val destinationBuildingId: BuildingId,
        val dayPhase: DayPhase,
    ) : GameLogEvent()

    data class DestinationSelectionFailed(
        val vehicleId: VehicleId,
        val originBuildingId: BuildingId,
        val dayPhase: DayPhase,
        val reason: SelectionFailureReason,
    ) : GameLogEvent()

    data class DeparturePlanned(
        val vehicleId: VehicleId,
        val sourceBuildingId: BuildingId,
        val exitCellPos: CellPos,
        val destinationBuildingId: BuildingId,
        val dayPhase: DayPhase,
    ) : GameLogEvent()

    data class DepartureAborted(
        val buildingId: BuildingId,
        val reason: DepartureAbortReason,
        val dayPhase: DayPhase,
    ) : GameLogEvent()

    data object NoDealershipBuildingsWarning : GameLogEvent()
    data object NoResidentialBuildingsWarning : GameLogEvent()
}
