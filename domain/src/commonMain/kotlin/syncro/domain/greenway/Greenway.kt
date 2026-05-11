package syncro.domain.greenway

import syncro.domain.city.GreenwayId
import syncro.domain.city.IntersectionId
import syncro.domain.city.RoadSegmentId

data class Greenway(
    val id: GreenwayId,
    val intersections: List<IntersectionId>,
    val directionSegments: List<RoadSegmentId>,
    val cycleLength: Int,
    val phaseOffsets: Map<IntersectionId, Int>,
) {
    init {
        require(intersections.size >= 2) { "Greenway must span at least 2 intersections" }
    }
}
