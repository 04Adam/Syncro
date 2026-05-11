package syncro.domain.vehicle

import syncro.domain.city.BuildingId
import syncro.domain.city.IntersectionId
import syncro.domain.city.RoadSegmentId

sealed interface VehicleState {
    data class Parked(
        val buildingId: BuildingId,
        val dwellRemainingSeconds: Int,
    ) : VehicleState

    data class EnRoute(
        val route: List<RoadSegmentId>,
        val currentSegmentIndex: Int,
        val progressOnSegment: Float,
    ) : VehicleState {
        init {
            require(currentSegmentIndex in route.indices) {
                "currentSegmentIndex out of bounds for route"
            }
            require(progressOnSegment in 0f..1f) {
                "progressOnSegment must be in [0, 1]"
            }
        }
    }

    data class Queued(
        val atIntersection: IntersectionId,
        val waitingSeconds: Int,
    ) : VehicleState

    data object Gridlocked : VehicleState
}
