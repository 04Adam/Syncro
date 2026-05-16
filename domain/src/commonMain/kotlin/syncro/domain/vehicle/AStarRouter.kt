package syncro.domain.vehicle

import syncro.domain.city.City
import syncro.domain.city.IntersectionId
import syncro.domain.city.RoadSegment
import syncro.domain.city.RoadSegmentId
import syncro.domain.city.Vec2
import kotlin.math.hypot

object AStarRouter {

    fun route(
        from: IntersectionId,
        to: IntersectionId,
        city: City,
    ): List<RoadSegmentId>? {
        if (from == to) return emptyList()
        val targetPos = city.intersections[to]?.position ?: return null
        val maxSpeed = city.segments.values.maxOfOrNull { it.speedLimit } ?: return null
        if (maxSpeed <= 0f) return null

        val outgoing: Map<IntersectionId, List<RoadSegment>> = city.segments.values
            .filter { !it.isBlocked }
            .groupBy { it.from }

        val gScore = mutableMapOf(from to 0f)
        val cameFrom = mutableMapOf<IntersectionId, Pair<IntersectionId, RoadSegmentId>>()
        val open = mutableSetOf(from)

        while (open.isNotEmpty()) {
            val current = open.minBy { node ->
                (gScore[node] ?: Float.MAX_VALUE) + heuristic(city, node, targetPos, maxSpeed)
            }
            if (current == to) return reconstruct(cameFrom, to)
            open.remove(current)
            val currentG = gScore[current] ?: continue
            for (edge in outgoing[current].orEmpty()) {
                if (edge.speedLimit <= 0f) continue
                val tentativeG = currentG + edge.length / edge.speedLimit
                if (tentativeG < (gScore[edge.to] ?: Float.MAX_VALUE)) {
                    gScore[edge.to] = tentativeG
                    cameFrom[edge.to] = current to edge.id
                    open += edge.to
                }
            }
        }
        return null
    }

    private fun heuristic(city: City, node: IntersectionId, target: Vec2, maxSpeed: Float): Float {
        val p = city.intersections[node]?.position ?: return Float.MAX_VALUE
        return hypot(p.x - target.x, p.y - target.y) / maxSpeed
    }

    private fun reconstruct(
        cameFrom: Map<IntersectionId, Pair<IntersectionId, RoadSegmentId>>,
        end: IntersectionId,
    ): List<RoadSegmentId> {
        val path = mutableListOf<RoadSegmentId>()
        var cur = end
        while (true) {
            val prev = cameFrom[cur] ?: break
            path += prev.second
            cur = prev.first
        }
        return path.reversed()
    }
}
