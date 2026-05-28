package syncro.ui.game

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import syncro.domain.city.CardinalDir
import syncro.domain.city.City
import syncro.domain.city.EdgeId
import syncro.domain.city.TilePos
import syncro.domain.city.TileType
import syncro.domain.simulation.BalanceConfig

class LaneGeometryTest {

    // T027: TurnNE tile produces 90° arcs whose inner/outer radii match the cell-count ratio
    //       (cellsRoadTurnInner : cellsRoadTurnOuter == 2 : 3 by default), centered at the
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
        // road-lane edge spans 3 + 3 + 3 = 9 cells.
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
        val expectedY = 2.5f + 1f / 10f
        val tail = geometry.interpolate(1f)
        assertEquals(expectedX, tail.x, 1e-3f, "edge-end x")
        assertEquals(expectedY, tail.y, 1e-3f, "edge-end y")
        assertEquals(0f, tail.heading, 1e-3f, "edge-end heading is east (0)")
    }

    // T029: interpolate() using binary search returns results identical to the previous
    //       linear-scan implementation. Verified by checking analytically known values on a
    //       13-point geometry with equally-spaced progressions along a diagonal path.
    @Test
    fun interpolateBinarySearchProducesCorrectResults() {
        val n = 12
        val points = (0..n).map { i ->
            val p = i.toFloat() / n
            PathPoint(progression = p, x = p * 4f, y = p * 6f, heading = p * 0.8f)
        }
        val geometry = LaneGeometry(EdgeId("test-edge"), points)

        for (p in listOf(0f, 0.1f, 0.5f, 0.9f, 1f)) {
            val result = geometry.interpolate(p)
            assertEquals(p * 4f, result.x, 1e-4f, "x at progression $p")
            assertEquals(p * 6f, result.y, 1e-4f, "y at progression $p")
        }
        // Between-sample interpolation: p=0.04167 lies between points 0 (p=0) and 1 (p=1/12).
        val midProg = 0.5f / n
        val mid = geometry.interpolate(midProg)
        assertEquals(midProg * 4f, mid.x, 1e-4f, "x interpolated between samples")
        assertEquals(midProg * 6f, mid.y, 1e-4f, "y interpolated between samples")
    }

    // T030: The last PathPoint of a road-lane edge coincides with the first PathPoint of
    //       the connected intersection internal-path edge (road-to-intersection endpoint
    //       continuity). Without this, the precomputed arc-length path has a gap at every
    //       road/intersection boundary. Scenario: straight approach road → IntersectionX
    //       → right-turn internal path.
    @Test
    fun roadToIntersectionEndpointContinuity() {
        val tiles = mapOf(
            TilePos(0, 0) to TileType.IntersectionX,
            TilePos(1, 0) to TileType.StraightH,
            TilePos(2, 0) to TileType.IntersectionX,
            TilePos(2, 1) to TileType.StraightV,
            TilePos(2, 2) to TileType.IntersectionX,
        )
        val config = BalanceConfig()
        val city = City.create(tiles, emptyMap(), day = 1, config = config)
        val cache = LaneGeometryBuilder.build(city.topology, city.tiles, emptyMap(), config)

        // Road edge going east: IntersectionX(0,0) → IntersectionX(2,0) through StraightH(1,0).
        val roadEdge = city.topology.edges.values.single { e ->
            !e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).intersectionId.tilePos == TilePos(0, 0) &&
                city.topology.nodes.getValue(e.to).intersectionId.tilePos == TilePos(2, 0)
        }

        // Any internal path in IntersectionX(2,0) from the W arm shares the same entry point
        // (all W-arm paths start at the W-input node), so first{} is sufficient.
        val internalEdge = city.topology.edges.values.first { e ->
            e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).let { n ->
                    n.intersectionId.tilePos == TilePos(2, 0) && n.direction == CardinalDir.W
                }
        }

        val roadEnd = cache.laneByEdge.getValue(roadEdge.id).interpolate(1f)
        val internalStart = cache.laneByEdge.getValue(internalEdge.id).interpolate(0f)

        assertEquals(roadEnd.x, internalStart.x, 1e-3f, "x at road/intersection boundary")
        assertEquals(roadEnd.y, internalStart.y, 1e-3f, "y at road/intersection boundary")
        assertEquals(roadEnd.heading, internalStart.heading, 1e-3f, "heading at road/intersection boundary")
    }

    // T039 / T040 / T041 / T042: roundabout edge geometry has C0+C1 continuity with the
    // adjacent road edges at both entry and exit. The entry connector must start exactly at the
    // road tile boundary (C0) and with the road heading (C1); the exit connector must end at
    // the road tile boundary and road heading. Tested for all four entry arms.
    @Test
    fun roundaboutEntryExitContinuityAllArms() {
        // Roundabout at (2,2) with one StraightV/StraightH road tile per arm, then an
        // IntersectionX. Direct IntersectionX-to-Roundabout adjacency produces an empty road
        // edge (no road tiles to traverse) and crashes roadLaneGeometry; road tiles are required.
        val tiles = mapOf(
            TilePos(2, 0) to TileType.IntersectionX,   // N intersection
            TilePos(2, 1) to TileType.StraightV,        // N road stub
            TilePos(2, 2) to TileType.Roundabout,
            TilePos(2, 3) to TileType.StraightV,        // S road stub
            TilePos(2, 4) to TileType.IntersectionX,   // S intersection
            TilePos(0, 2) to TileType.IntersectionX,   // W intersection
            TilePos(1, 2) to TileType.StraightH,        // W road stub
            TilePos(3, 2) to TileType.StraightH,        // E road stub
            TilePos(4, 2) to TileType.IntersectionX,   // E intersection
        )
        val config = BalanceConfig()
        val city = City.create(tiles, emptyMap(), day = 1, config = config)
        val cache = LaneGeometryBuilder.build(city.topology, city.tiles, emptyMap(), config)

        // For each roundabout internal-path edge, check that its start/end match the
        // adjacent road edge endpoints.
        val roundaboutEdges = city.topology.edges.values.filter { e ->
            e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).intersectionId.tilePos == TilePos(2, 2)
        }
        assertTrue(roundaboutEdges.isNotEmpty(), "Expected roundabout internal edges")

        for (edge in roundaboutEdges) {
            val fromNode = city.topology.nodes.getValue(edge.from)
            val toNode = city.topology.nodes.getValue(edge.to)
            val roundGeom = cache.laneByEdge.getValue(edge.id)

            // Find the approach road edge ending at the roundabout's from-arm.
            val approachEdge = city.topology.edges.values.single { e ->
                !e.isIntersectionPath &&
                    city.topology.nodes.getValue(e.to).intersectionId.tilePos == TilePos(2, 2) &&
                    city.topology.nodes.getValue(e.to).direction == fromNode.direction
            }
            val approachGeom = cache.laneByEdge.getValue(approachEdge.id)

            // Find the departure road edge starting at the roundabout's to-arm.
            val departureEdge = city.topology.edges.values.single { e ->
                !e.isIntersectionPath &&
                    city.topology.nodes.getValue(e.from).intersectionId.tilePos == TilePos(2, 2) &&
                    city.topology.nodes.getValue(e.from).direction == toNode.direction
            }
            val departureGeom = cache.laneByEdge.getValue(departureEdge.id)

            val roundStart = roundGeom.interpolate(0f)
            val roundEnd = roundGeom.interpolate(1f)
            val approachEnd = approachGeom.interpolate(1f)
            val departureStart = departureGeom.interpolate(0f)

            val tag = "from-arm ${fromNode.direction} to-arm ${toNode.direction}"
            // T039: C0 entry continuity.
            assertEquals(approachEnd.x, roundStart.x, 1e-3f, "C0 entry x: $tag")
            assertEquals(approachEnd.y, roundStart.y, 1e-3f, "C0 entry y: $tag")
            // T040: C1 entry continuity (angular comparison: −π and +π are the same heading).
            assertTrue(
                abs(angularDelta(approachEnd.heading, roundStart.heading)) < 1e-3f,
                "C1 entry heading: $tag (expected ${approachEnd.heading}, got ${roundStart.heading})",
            )
            // T041: C0 exit continuity.
            assertEquals(roundEnd.x, departureStart.x, 1e-3f, "C0 exit x: $tag")
            assertEquals(roundEnd.y, departureStart.y, 1e-3f, "C0 exit y: $tag")
            // T042: C1 exit continuity (angular comparison).
            assertTrue(
                abs(angularDelta(roundEnd.heading, departureStart.heading)) < 1e-3f,
                "C1 exit heading: $tag (expected ${departureStart.heading}, got ${roundEnd.heading})",
            )
        }
    }

    // T043: The ring segment of a roundabout edge has monotonically decreasing heading
    // (counterclockwise = decreasing angle in screen convention). Tested on the N-entry →
    // E-exit path where the ring arc spans ~270° CCW.
    @Test
    fun roundaboutRingSegmentHeadingIsMonotoneCCW() {
        // Roundabout at (2,2) with road stubs on N and E arms only (two-arm minimal layout).
        // The N→E path traverses 270° CCW, keeping connectors to ~12% each and ring to ~76%,
        // so sampling progressions 0.15–0.85 lies safely within the ring segment.
        val tiles = mapOf(
            TilePos(2, 0) to TileType.IntersectionX,
            TilePos(2, 1) to TileType.StraightV,
            TilePos(2, 2) to TileType.Roundabout,
            TilePos(3, 2) to TileType.StraightH,
            TilePos(4, 2) to TileType.IntersectionX,
        )
        val config = BalanceConfig()
        val city = City.create(tiles, emptyMap(), day = 1, config = config)
        val cache = LaneGeometryBuilder.build(city.topology, city.tiles, emptyMap(), config)

        // Roundabout edge from N arm to E arm.
        val edge = city.topology.edges.values.single { e ->
            e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).let { n ->
                    n.intersectionId.tilePos == TilePos(2, 2) && n.direction == CardinalDir.N
                } &&
                city.topology.nodes.getValue(e.to).let { n ->
                    n.intersectionId.tilePos == TilePos(2, 2) && n.direction == CardinalDir.E
                }
        }
        val geom = cache.laneByEdge.getValue(edge.id)

        // Sample 20 evenly spaced points across the middle of the path (skip connectors
        // near 0 and 1 where the Hermite transitions in/out of ring curvature).
        // The ring arc spans the bulk of progression; strict monotonicity holds there.
        val samples = 20
        val headings = (0..samples).map { i ->
            val prog = 0.15f + 0.70f * (i.toFloat() / samples)  // approx ring region
            geom.interpolate(prog).heading
        }
        for (i in 1 until headings.size) {
            val delta = angularDelta(headings[i - 1], headings[i])
            assertTrue(
                delta <= 1e-3f,
                "Ring heading must decrease (CCW) but went up by $delta at sample $i " +
                    "(headings: ${headings[i - 1]} → ${headings[i]})",
            )
        }
    }

    private fun angularDelta(a: Float, b: Float): Float {
        var d = b - a
        val twoPi = (2.0 * PI).toFloat()
        while (d > PI) d -= twoPi
        while (d <= -PI) d += twoPi
        return d
    }
}
