package syncro.ui.game

import syncro.domain.city.EdgeId

// Precomputed arc-length index for one vehicle's whole scheduled route.
// All arc lengths are in tile units (same coordinate space as LaneGeometry).
data class VehicleRenderedPath(
    // Same reference as VehicleState.Moving.wholeRoute; used for O(1) staleness detection.
    val routeSignature: List<EdgeId>,
    // Cumulative arc length from route start to the start of each edge.
    // Length = routeSignature.size + 1; last entry = totalArcLength.
    val edgeStartArcLengths: FloatArray,
    // Arc length per cell for each route edge (= edgeArcLength / cellCount).
    val arcLengthPerCell: FloatArray,  // length = routeSignature.size
    val totalArcLength: Float,
) {
    // Arc-length position for the centre of cell [cell] on route edge at index [routeIdx].
    fun arcLengthAt(routeIdx: Int, cell: Int): Float =
        edgeStartArcLengths[routeIdx] + (cell + 0.5f) * arcLengthPerCell[routeIdx]

    // Route-edge index containing arc-length s; binary search over edgeStartArcLengths.
    // Returns the largest i such that edgeStartArcLengths[i] <= s.
    // TODO: add hint cache if edge-lookup appears in profiling
    fun edgeIndexAt(s: Float): Int {
        var lo = 0
        var hi = routeSignature.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2  // upper midpoint prevents infinite loop
            if (edgeStartArcLengths[mid] <= s) lo = mid else hi = mid - 1
        }
        return lo
    }
}
