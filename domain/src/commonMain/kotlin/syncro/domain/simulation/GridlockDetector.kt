package syncro.domain.simulation

import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState

object GridlockDetector {

    data class Result(
        val stationaryRatio: Float,
        val gridlockSecondsAccumulated: Float,
        val isGridlocked: Boolean,
    )

    fun check(
        vehicles: List<Vehicle>,
        priorSecondsAccumulated: Float,
        deltaSeconds: Float,
        config: BalanceConfig,
    ): Result {
        if (vehicles.isEmpty()) return Result(0f, 0f, false)
        val stationary = vehicles.count { it.state is VehicleState.Queued || it.state is VehicleState.Gridlocked }
        val ratio = stationary.toFloat() / vehicles.size
        val accumulated = if (ratio >= config.gridlockCityThresholdPercent) {
            priorSecondsAccumulated + deltaSeconds
        } else {
            0f
        }
        val isGridlocked = accumulated >= config.gridlockCityThresholdSeconds
        return Result(ratio, accumulated, isGridlocked)
    }
}
