package syncro.domain.vehicle

import syncro.domain.city.BuildingId
import syncro.domain.city.CellPos

sealed interface VehicleState {
    data class Parked(
        val buildingId: BuildingId,
        val dwellRemainingTicks: Int,
    ) : VehicleState

    // Vehicle occupies a discrete cell on a topology edge.
    // A vehicle whose position does not change for BalanceConfig.gridlockVehicleThresholdTicks
    // consecutive ticks transitions to Gridlocked.
    data class Moving(val position: CellPos, val velocity: Int = 1) : VehicleState

    data object Gridlocked : VehicleState
}
