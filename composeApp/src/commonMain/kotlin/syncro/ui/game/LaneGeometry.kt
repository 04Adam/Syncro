package syncro.ui.game

import syncro.domain.city.EdgeId

// All coordinates are expressed in tile-grid units. (col, row) maps to (col, row) here;
// (col+1, row) is the right edge of the tile at column col, (col, row+1) is the bottom edge.
// `heading` is radians in screen convention: 0 = +X (east), π/2 = +Y (south), π = west,
// −π/2 = north.
data class PathPoint(
    val progression: Float,
    val x: Float,
    val y: Float,
    val heading: Float,
)

// Geometric path for one directed topology edge. `points` is sorted by ascending progression;
// `progression` of the first point is 0.0, the last is 1.0.
data class LaneGeometry(
    val edgeId: EdgeId,
    val points: List<PathPoint>,
) {
    init {
        require(points.size >= 2) { "LaneGeometry must have at least 2 points; edge=$edgeId" }
        require(points.first().progression == 0f) {
            "LaneGeometry must start at progression 0; edge=$edgeId got=${points.first().progression}"
        }
        require(points.last().progression == 1f) {
            "LaneGeometry must end at progression 1; edge=$edgeId got=${points.last().progression}"
        }
    }

    // Approximate arc length of this lane in tile units, summed from the stored sample points.
    // Used to convert vehicle velocity (cells/tick) to tile-units/tick for Hermite tangents.
    val tileLength: Float = run {
        var sum = 0f
        for (i in 1 until points.size) {
            val dx = points[i].x - points[i - 1].x
            val dy = points[i].y - points[i - 1].y
            sum += kotlin.math.sqrt(dx * dx + dy * dy)
        }
        sum
    }

    // Linear interpolation between the two surrounding sample points.
    // Headings are interpolated through the shorter angular arc.
    fun interpolate(progression: Float): PathPoint {
        val p = progression.coerceIn(0f, 1f)
        if (p <= 0f) return points.first()
        if (p >= 1f) return points.last()
        val raw = points.binarySearchBy(p) { it.progression }
        // TODO: add hint cache if edge-lookup appears in profiling
        val upperIdx = if (raw >= 0) raw else -(raw + 1)
        val upper = points[upperIdx]
        if (upper.progression == p || upperIdx == 0) return upper
        val lower = points[upperIdx - 1]
        val span = upper.progression - lower.progression
        val t = if (span == 0f) 0f else (p - lower.progression) / span
        return PathPoint(
            progression = p,
            x = lower.x + (upper.x - lower.x) * t,
            y = lower.y + (upper.y - lower.y) * t,
            heading = lerpAngle(lower.heading, upper.heading, t),
        )
    }
}

// LEFT / RIGHT relative to the vehicle's travel direction at the entrance cell.
// Precomputed once during LaneGeometry construction; used by arrival/departure animations.
enum class BuildingSideDirection { LEFT, RIGHT }

internal fun lerpAngle(a: Float, b: Float, t: Float): Float {
    val twoPi = (2.0 * kotlin.math.PI).toFloat()
    var diff = (b - a) % twoPi
    if (diff > kotlin.math.PI) diff -= twoPi
    if (diff < -kotlin.math.PI) diff += twoPi
    return a + diff * t
}
