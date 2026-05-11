package syncro.domain.city

data class City(
    val intersections: Map<IntersectionId, Intersection>,
    val segments: Map<RoadSegmentId, RoadSegment>,
    val buildings: Map<BuildingId, Building>,
    val center: Vec2,
    val radius: Float,
    val day: Int,
)
