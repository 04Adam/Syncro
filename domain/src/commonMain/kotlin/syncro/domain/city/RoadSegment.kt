package syncro.domain.city

data class RoadSegment(
    val id: RoadSegmentId,
    val from: IntersectionId,
    val to: IntersectionId,
    val length: Float,
    val speedLimit: Float,
    val capacity: Int,
    val currentOccupancy: Int,
    val isDiagonal: Boolean,
    val isBlocked: Boolean,
) {
    init {
        require(currentOccupancy >= 0) { "currentOccupancy must be non-negative" }
        require(currentOccupancy <= capacity + 1) {
            "currentOccupancy may exceed capacity by at most 1 (queuing tolerance)"
        }
    }
}
