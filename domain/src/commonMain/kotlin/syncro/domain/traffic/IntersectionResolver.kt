package syncro.domain.traffic

import syncro.domain.city.Intersection
import syncro.domain.city.IntersectionId
import syncro.domain.city.RoadSegment
import syncro.domain.city.RoadSegmentId
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState
import kotlin.math.roundToInt

object BasicIntersectionResolver {

    data class Result(
        val vehicles: List<Vehicle>,
        val segments: Map<RoadSegmentId, RoadSegment>,
        val intersections: Map<IntersectionId, Intersection>,
    )

    fun tick(
        vehicles: List<Vehicle>,
        segments: Map<RoadSegmentId, RoadSegment>,
        intersections: Map<IntersectionId, Intersection>,
        deltaSeconds: Float,
    ): Result {
        val segs = segments.toMutableMap()
        val deltaInt = deltaSeconds.roundToInt().coerceAtLeast(0)

        val queuedByIx: Map<IntersectionId, List<IndexedValue<Vehicle>>> = vehicles.withIndex()
            .filter { it.value.state is VehicleState.Queued }
            .groupBy { (it.value.state as VehicleState.Queued).atIntersection }

        val updates = mutableMapOf<Int, Vehicle>()

        for ((ixId, queue) in queuedByIx) {
            val ix = intersections[ixId] ?: continue
            // First-come-first-served at uncontrolled intersections only.
            if (ix.signalTier !is SignalTier.Uncontrolled) continue
            val ordered = queue.sortedByDescending { (it.value.state as VehicleState.Queued).waitingSeconds }
            for ((index, vehicle) in ordered) {
                val q = vehicle.state as VehicleState.Queued
                if (q.nextSegmentIndex !in q.route.indices) continue
                val nextSegId = q.route[q.nextSegmentIndex]
                val nextSeg = segs[nextSegId] ?: continue
                if (nextSeg.currentOccupancy >= nextSeg.capacity) {
                    updates[index] = vehicle.copy(
                        state = q.copy(waitingSeconds = q.waitingSeconds + deltaInt),
                    )
                    continue
                }
                val prevIdx = q.nextSegmentIndex - 1
                if (prevIdx in q.route.indices) {
                    val prevSegId = q.route[prevIdx]
                    val prevSeg = segs[prevSegId]
                    if (prevSeg != null) {
                        segs[prevSegId] = prevSeg.copy(
                            currentOccupancy = (prevSeg.currentOccupancy - 1).coerceAtLeast(0),
                        )
                    }
                }
                segs[nextSegId] = nextSeg.copy(currentOccupancy = nextSeg.currentOccupancy + 1)
                updates[index] = vehicle.copy(
                    state = VehicleState.EnRoute(
                        route = q.route,
                        currentSegmentIndex = q.nextSegmentIndex,
                        progressOnSegment = 0f,
                    ),
                )
            }
        }

        // Vehicles still queued under non-uncontrolled signal tiers (or that didn't get a slot
        // above) accumulate wait time too.
        val finalVehicles = vehicles.mapIndexed { i, v ->
            val patched = updates[i]
            if (patched != null) return@mapIndexed patched
            val s = v.state
            if (s is VehicleState.Queued) v.copy(state = s.copy(waitingSeconds = s.waitingSeconds + deltaInt)) else v
        }
        return Result(finalVehicles, segs, intersections)
    }
}
