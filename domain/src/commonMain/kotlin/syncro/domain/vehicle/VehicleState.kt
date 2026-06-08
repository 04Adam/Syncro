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
        val remainingRoute: List<EdgeId>,  // non-empty; remainingRoute[0] == position.edgeId always
        // Set once at schedule/reschedule time to the same reference as remainingRoute.
        // Never changes within a schedule lifetime — rendering caches are invalidated only when this reference changes.
        val wholeRoute: List<EdgeId>,
        // Minimum possible trip time (TopologyGraph.perfectTravelTime); set once at departure,
        // carried unchanged through applyMove. Drives the economy reward ratio (efficiency).
        val scheduledPerfectTravelTicks: Int,
        // Incremented every NS tick the vehicle remains Moving, regardless of whether it moved
        // (congestion and signal waits count). Resets to 0 only on reschedule (new wholeRoute).
        val elapsedTicks: Int = 0,
    ) : VehicleState
}
