package syncro.ui.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import syncro.domain.city.City
import syncro.domain.city.TilePos
import syncro.domain.city.TileType
import syncro.domain.simulation.BalanceConfig

class LaneGeometryTest {

    // T027: TurnNE tile produces 90° arcs whose inner/outer radii match the cell-count ratio
    //       (cellsRoadTurnInner : cellsRoadTurnOuter == 3 : 4 by default), centered at the
    //       turn-tile corner shared by the two arms. Heading is tangent to the arc at every
    //       sample (FR-021, FR-024).
    @Test
    fun turnNEArcRadiiMatchInnerOuterCellRatio() {
        val tiles = mapOf(
            TilePos(0, 0) to TileType.IntersectionX,
            TilePos(0, 1) to TileType.TurnNE,
            TilePos(1, 1) to TileType.IntersectionX,
        )
        val config = BalanceConfig()
        val city = City.create(tiles, emptyMap(), day = 1, config = config)
        val cache = LaneGeometryBuilder.build(city.topology, city.tiles, emptyMap(), config)

        val turnEdges = city.topology.edges.values
            .filter { !it.isIntersectionPath }
            .filter { e ->
                val from = city.topology.nodes.getValue(e.from)
                val to = city.topology.nodes.getValue(e.to)
                from.intersectionId.tilePos in setOf(TilePos(0, 0), TilePos(1, 1)) &&
                    to.intersectionId.tilePos in setOf(TilePos(0, 0), TilePos(1, 1)) &&
                    from.intersectionId != to.intersectionId
            }
        assertEquals(2, turnEdges.size, "Expected exactly two road-lane edges across the turn")

        val outer = turnEdges.single { it.cellCount == config.cellsRoadTurnOuter }
        val inner = turnEdges.single { it.cellCount == config.cellsRoadTurnInner }

        val outerGeometry = cache.laneByEdge.getValue(outer.id)
        val innerGeometry = cache.laneByEdge.getValue(inner.id)

        // Arc center is the NE corner of tile (0, 1): point (1, 1).
        val arcCorner = Pair(1f, 1f)

        val outerRadii = outerGeometry.points.map { hypot(it.x - arcCorner.first, it.y - arcCorner.second) }
        val innerRadii = innerGeometry.points.map { hypot(it.x - arcCorner.first, it.y - arcCorner.second) }

        val outerRadius = outerRadii.average().toFloat()
        val innerRadius = innerRadii.average().toFloat()

        outerRadii.forEach { assertEquals(outerRadius, it, 1e-3f, "outer radius should be constant along arc") }
        innerRadii.forEach { assertEquals(innerRadius, it, 1e-3f, "inner radius should be constant along arc") }

        val expectedRatio = config.cellsRoadTurnInner.toFloat() / config.cellsRoadTurnOuter.toFloat()
        assertEquals(expectedRatio, innerRadius / outerRadius, 1e-3f,
            "innerRadius / outerRadius must equal cellsRoadTurnInner / cellsRoadTurnOuter")

        // Heading tangent to arc: at each sample, the heading vector (cosθ, sinθ) must be
        // perpendicular to the radius vector. Dot product near zero.
        for (p in outerGeometry.points) {
            val rx = p.x - arcCorner.first
            val ry = p.y - arcCorner.second
            val len = hypot(rx, ry)
            val nx = rx / len; val ny = ry / len
            val hx = cos(p.heading); val hy = sin(p.heading)
            val dot = nx * hx + ny * hy
            assertTrue(abs(dot) < 1e-3f, "outer heading must be tangent (dot=$dot) at progression ${p.progression}")
        }
        for (p in innerGeometry.points) {
            val rx = p.x - arcCorner.first
            val ry = p.y - arcCorner.second
            val len = hypot(rx, ry)
            val nx = rx / len; val ny = ry / len
            val hx = cos(p.heading); val hy = sin(p.heading)
            val dot = nx * hx + ny * hy
            assertTrue(abs(dot) < 1e-3f, "inner heading must be tangent (dot=$dot) at progression ${p.progression}")
        }

        // Arc spans 90° between start and end headings (modulo direction).
        val outerHeadingSpan = angularDelta(outerGeometry.points.first().heading, outerGeometry.points.last().heading)
        val innerHeadingSpan = angularDelta(innerGeometry.points.first().heading, innerGeometry.points.last().heading)
        assertEquals((PI / 2.0).toFloat(), abs(outerHeadingSpan), 1e-3f,
            "outer arc heading sweep must be 90°")
        assertEquals((PI / 2.0).toFloat(), abs(innerHeadingSpan), 1e-3f,
            "inner arc heading sweep must be 90°")
    }

    // T028: Straight-turn-straight sequence within a single edge has continuous position
    //       and heading at every tile boundary; the edge-end at progression=1 matches the
    //       lane-center exit point analytically (FR-034).
    @Test
    fun straightTurnStraightEdgeIsInternallyContinuous() {
        // Vehicle travels south from (0,0) intersection through StraightV (0,1), then
        // TurnNE (0,2), then StraightH (1,2), arriving at intersection (2,2). The single
        // road-lane edge spans 3 + 4 + 3 = 10 cells.
        val tiles = mapOf(
            TilePos(0, 0) to TileType.IntersectionX,
            TilePos(0, 1) to TileType.StraightV,
            TilePos(0, 2) to TileType.TurnNE,
            TilePos(1, 2) to TileType.StraightH,
            TilePos(2, 2) to TileType.IntersectionX,
        )
        val config = BalanceConfig()
        val city = City.create(tiles, emptyMap(), day = 1, config = config)
        val cache = LaneGeometryBuilder.build(city.topology, city.tiles, emptyMap(), config)

        val edge = city.topology.edges.values.single { e ->
            !e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).intersectionId.tilePos == TilePos(0, 0) &&
                city.topology.nodes.getValue(e.to).intersectionId.tilePos == TilePos(2, 2)
        }
        assertEquals(
            config.cellsRoadStraight + config.cellsRoadTurnOuter + config.cellsRoadStraight,
            edge.cellCount,
            "edge spans straight + outer-turn + straight cells",
        )
        val geometry = cache.laneByEdge.getValue(edge.id)
        assertEquals(0f, geometry.points.first().progression)
        assertEquals(1f, geometry.points.last().progression)

        // Internal continuity: densely interpolated samples never jump in position or heading.
        // Any discontinuity at a tile boundary inside the edge would surface here as a spike.
        val sampleCount = 200
        var prev = geometry.interpolate(0f)
        for (i in 1..sampleCount) {
            val t = i.toFloat() / sampleCount
            val cur = geometry.interpolate(t)
            val gap = hypot(cur.x - prev.x, cur.y - prev.y)
            assertTrue(gap < 0.05f, "position discontinuity at t=$t: gap=$gap")
            val headingJump = abs(angularDelta(prev.heading, cur.heading))
            assertTrue(headingJump < 0.2f, "heading discontinuity at t=$t: jump=$headingJump")
            prev = cur
        }

        // The edge-end (progression=1) must be at the south exit of the StraightH tile
        // travelling east: lane center (col+1, row+0.5+offset). Concretely tile (1,2),
        // travel east → exit at (2, 2.5 + 1/14).
        val expectedX = 2f
        val expectedY = 2.5f + 1f / 14f
        val tail = geometry.interpolate(1f)
        assertEquals(expectedX, tail.x, 1e-3f, "edge-end x")
        assertEquals(expectedY, tail.y, 1e-3f, "edge-end y")
        assertEquals(0f, tail.heading, 1e-3f, "edge-end heading is east (0)")
    }

    private fun angularDelta(a: Float, b: Float): Float {
        var d = b - a
        val twoPi = (2.0 * PI).toFloat()
        while (d > PI) d -= twoPi
        while (d <= -PI) d += twoPi
        return d
    }
}
