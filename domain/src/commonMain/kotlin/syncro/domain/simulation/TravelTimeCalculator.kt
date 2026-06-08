package syncro.domain.simulation

import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId
import syncro.domain.city.TopologyGraph

/**
 * Minimum possible trip time, in NS ticks, for a single vehicle travelling [path] from [from]
 * to [to] with no other traffic and always-green signals.
 *
 * The model is a single-vehicle Nagel–Schreckenberg run with dawdling disabled (`p_dawdle = 0`),
 * empty occupancy, and no signal gating. The per-edge speed-limit boundary cap from
 * [VehicleMovementEngineImpl.computeGap] is preserved unchanged: when the route ahead enters an
 * edge with a lower `maxVelocity`, the vehicle is forced to brake before crossing — so roundabout
 * internal paths (`maxVelocity = vMaxRoundabout = 1`) still cost the extra deceleration ticks they
 * cost in real simulation.
 *
 * Pure: identical arguments always yield the same result.
 *
 * Preconditions (caller-guaranteed):
 * - `path.isNotEmpty() && path.first() == from.edgeId && path.last() == to.edgeId`
 * - `path` is a valid route (consecutive edges share a node)
 * - `from.cell` is valid on `path.first()`; `to.cell` is valid on `path.last()`
 */
fun TopologyGraph.perfectTravelTime(
    from: CellPos,
    to: CellPos,
    path: List<EdgeId>,
    config: BalanceConfig,
): Int {
    if (from == to) return 0

    val vMaxInt = config.vMax.toInt()
    val horizon = vMaxInt + 1  // beyond vMax+1 the gap value no longer affects NS decisions

    var position = from
    var velocity = 0
    var ticks = 0
    var remainingRoute = path

    while (true) {
        if (position == to) return ticks

        val edgeVMax = edges[position.edgeId]?.maxVelocity ?: Int.MAX_VALUE
        val effectiveVMax = minOf(vMaxInt, edgeVMax)

        val gap = perfectGap(position, to, remainingRoute, effectiveVMax, horizon)

        var v = minOf(velocity, effectiveVMax)            // 0. cap on edge entry
        if (v < effectiveVMax && gap > v) v++             // 1. acceleration
        v = minOf(v, gap)                                 // 2. braking
        // 3. dawdling — skipped (perfect scenario)
        val newPos = advancePosition(position, remainingRoute, v, this)  // 4. movement

        // Drop consumed edges from the head as nodes are crossed (mirrors applyMove).
        remainingRoute = if (newPos.edgeId == remainingRoute.first()) {
            remainingRoute
        } else {
            remainingRoute.dropWhile { it != newPos.edgeId }
        }
        position = newPos
        velocity = v
        ticks++
    }
}

/**
 * Gap counterpart to [VehicleMovementEngineImpl.computeGap] for the perfect-time model: same
 * speed-limit boundary cap and destination cap, but with empty occupancy and no signal/conflict
 * checks. [remainingRoute] starts at [position]'s edge (`remainingRoute.first() == position.edgeId`).
 */
private fun TopologyGraph.perfectGap(
    position: CellPos,
    destination: CellPos,
    remainingRoute: List<EdgeId>,
    effectiveVMax: Int,
    horizon: Int,
): Int {
    var gap = 0
    var edgeIdx = 0
    var cell = position.cell + 1
    var prevEdgeIdx = 0

    while (gap < horizon) {
        // Cross to next edge if we've stepped off the current one.
        while (true) {
            val edgeId = remainingRoute.getOrNull(edgeIdx) ?: return gap
            val edge = edges[edgeId] ?: return gap
            if (cell < edge.cellCount) break
            edgeIdx++
            cell = 0
        }
        val edgeId = remainingRoute[edgeIdx]
        val edge = edges[edgeId]!!
        val pos = CellPos(edgeId, cell)

        // Speed-limit boundary: brake before entering a lower-maxVelocity edge.
        if (cell == 0 && edgeIdx > prevEdgeIdx && edge.maxVelocity < effectiveVMax) {
            return minOf(gap + edge.maxVelocity, horizon)
        }
        prevEdgeIdx = edgeIdx
        // Destination entrance cell caps gap on the final route edge.
        if (edgeIdx == remainingRoute.size - 1 && pos == destination) return gap + 1
        gap++
        cell++
    }
    return gap
}

/**
 * Advance [distance] cells forward from [start] along [route], crossing edges as needed.
 * Shared by [perfectTravelTime] and [VehicleMovementEngineImpl].
 */
internal fun advancePosition(
    start: CellPos,
    route: List<EdgeId>,
    distance: Int,
    topology: TopologyGraph,
): CellPos {
    if (distance == 0) return start
    var edgeIdx = 0
    var cell = start.cell + distance
    while (true) {
        val edgeId = route[edgeIdx]
        val edge = topology.edges[edgeId]
            ?: error("advancePosition: route references missing edge $edgeId")
        if (cell < edge.cellCount) return CellPos(edgeId, cell)
        cell -= edge.cellCount
        edgeIdx++
        check(edgeIdx < route.size) {
            "advancePosition: vehicle ran off end of route at edge ${edge.id}"
        }
    }
}
