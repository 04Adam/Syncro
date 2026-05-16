package syncro.domain.vehicle

import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.RoadSegment
import syncro.domain.city.RoadSegmentId
import syncro.domain.simulation.BalanceConfig

object VehicleMovement {

    data class Result(
        val vehicles: List<Vehicle>,
        val segments: Map<RoadSegmentId, RoadSegment>,
        val buildings: Map<BuildingId, Building>,
    )

    fun tick(
        vehicles: List<Vehicle>,
        segments: Map<RoadSegmentId, RoadSegment>,
        buildings: Map<BuildingId, Building>,
        deltaSeconds: Float,
        config: BalanceConfig,
    ): Result {
        if (deltaSeconds <= 0f) return Result(vehicles, segments, buildings)
        val segs = segments.toMutableMap()
        val blds = buildings.toMutableMap()
        val newVehicles = vehicles.map { v ->
            val s = v.state
            if (s is VehicleState.EnRoute) advance(v, s, segs, blds, deltaSeconds, config) else v
        }
        return Result(newVehicles, segs, blds)
    }

    private fun advance(
        v: Vehicle,
        s: VehicleState.EnRoute,
        segs: MutableMap<RoadSegmentId, RoadSegment>,
        blds: MutableMap<BuildingId, Building>,
        delta: Float,
        config: BalanceConfig,
    ): Vehicle {
        val segId = s.route[s.currentSegmentIndex]
        val seg = segs[segId] ?: return v
        if (seg.length <= 0f) return v
        val newProgress = s.progressOnSegment + (v.speed * delta) / seg.length
        if (newProgress < 1f) {
            return v.copy(state = s.copy(progressOnSegment = newProgress))
        }
        val isLast = s.currentSegmentIndex == s.route.lastIndex
        if (isLast) {
            segs[segId] = seg.copy(currentOccupancy = (seg.currentOccupancy - 1).coerceAtLeast(0))
            val dest = blds[v.currentDestination]
            if (dest != null && dest.parkedVehicleCount < dest.capacity) {
                blds[v.currentDestination] = dest.copy(parkedVehicleCount = dest.parkedVehicleCount + 1)
            }
            return v.copy(state = VehicleState.Parked(v.currentDestination, config.vehicleDwellTimeSeconds))
        }
        return v.copy(
            state = VehicleState.Queued(
                atIntersection = seg.to,
                waitingSeconds = 0,
                route = s.route,
                nextSegmentIndex = s.currentSegmentIndex + 1,
            ),
        )
    }
}
