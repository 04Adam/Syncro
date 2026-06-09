package syncro.domain.simulation

import syncro.domain.city.BuildingId
import syncro.domain.city.CellPos
import syncro.domain.city.VehicleId
import syncro.domain.metrics.PerformanceSnapshot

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

    data class DestinationReached(
        val vehicleId: VehicleId,
        val destinationBuildingId: BuildingId,
        val perfectTravelTicks: Int,   // scheduledPerfectTravelTicks at arrival
        val elapsedTicks: Int,         // Moving.elapsedTicks at arrival
    ) : GameLogEvent()

    // Emitted once per vehicle arrival, immediately after DestinationReached.
    data class CurrencyEarned(
        val vehicleId: VehicleId,
        val amount: Float,       // reward added this arrival
        val newTotal: Float,     // wallet value after adding
    ) : GameLogEvent()

    // Emitted when the player spends currency on a purchase (e.g. a signal-tier upgrade).
    data class CurrencySpent(
        val reason: String,      // human-readable description of what was bought
        val amount: Int,         // cost deducted
        val newTotal: Float,     // wallet value after the deduction
    ) : GameLogEvent()

    // Emitted once at end-of-day force-park, only when totalPenalty > 0.
    data class ForceParkPenaltyApplied(
        val vehicleCount: Int,      // number of force-parked vehicles
        val totalPenalty: Float,    // forceParkPenalty × vehicleCount (before clamping)
        val actualDeducted: Float,  // amount actually removed; ≤ totalPenalty; clamped at wallet floor 0
        val newTotal: Float,        // wallet value after deduction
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

    data class VehiclesCreated(val count: Int, val day: Int) : GameLogEvent()

    data object NoDealershipBuildingsWarning : GameLogEvent()
    data object NoResidentialBuildingsWarning : GameLogEvent()

    data class DayPhaseChange(
        val oldDayPhase: DayPhase,
        val newDayPhase: DayPhase,
    ) : GameLogEvent()

    data class MetricsRecorded(val snapshot: PerformanceSnapshot) : GameLogEvent()

    data class Message(val message: String) : GameLogEvent()
}
