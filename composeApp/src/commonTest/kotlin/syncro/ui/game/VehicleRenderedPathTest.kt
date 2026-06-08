package syncro.ui.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import syncro.domain.city.BuildingId
import syncro.domain.city.CardinalDir
import syncro.domain.city.CellPos
import syncro.domain.city.City
import syncro.domain.city.EdgeId
import syncro.domain.city.TilePos
import syncro.domain.city.TileType
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState

class VehicleRenderedPathTest {

    // T031: arcLengthAt() values are strictly monotone increasing across all cells of all
    //       route edges, ordered by (routeIdx, cell).
    @Test
    fun arcLengthAtIsMonotonicallyIncreasing() {
        // 3 edges, each 3 cells; arc lengths 3, 2, 4 tile-units.
        val path = VehicleRenderedPath(
            routeSignature = listOf(EdgeId("e1"), EdgeId("e2"), EdgeId("e3")),
            edgeStartArcLengths = floatArrayOf(0f, 3f, 5f, 9f),
            arcLengthPerCell = floatArrayOf(1f, 2f / 3f, 4f / 3f),
            totalArcLength = 9f,
        )
        val cellCount = 3
        var prev = -1f
        for (ri in 0..2) {
            for (c in 0 until cellCount) {
                val s = path.arcLengthAt(ri, c)
                assertTrue(s > prev, "arcLengthAt($ri, $c)=$s must be > previous $prev")
                prev = s
            }
        }
    }

    // T032: edgeIndexAt() binary search returns the correct edge index for arc-length
    //       positions just inside each edge's range, and for the last cell.
    @Test
    fun edgeIndexAtBinarySearch() {
        val path = VehicleRenderedPath(
            routeSignature = listOf(EdgeId("e1"), EdgeId("e2"), EdgeId("e3")),
            edgeStartArcLengths = floatArrayOf(0f, 3f, 5f, 9f),
            arcLengthPerCell = floatArrayOf(1f, 2f / 3f, 4f / 3f),
            totalArcLength = 9f,
        )
        assertEquals(0, path.edgeIndexAt(0f),   "s=0 → edge 0")
        assertEquals(0, path.edgeIndexAt(0.5f), "s=0.5 → edge 0")
        assertEquals(0, path.edgeIndexAt(2.99f), "s=2.99 → edge 0")
        assertEquals(1, path.edgeIndexAt(3f),   "s=3 (start of e2) → edge 1")
        assertEquals(1, path.edgeIndexAt(4f),   "s=4 → edge 1")
        assertEquals(2, path.edgeIndexAt(5f),   "s=5 (start of e3) → edge 2")
        assertEquals(2, path.edgeIndexAt(8.99f), "s just before totalArcLength → last edge")
        assertEquals(2, path.edgeIndexAt(9f),   "s=totalArcLength → last edge")
    }

    // T033: For a straight road → intersection internal → straight road route built from
    //       real topology and geometry, the prefix sums in edgeStartArcLengths equal the
    //       cumulative tileLength of each edge in order.
    @Test
    fun multiEdgePrefixSumsMatchTileLengths() = runTest {
        val tiles = mapOf(
            TilePos(0, 0) to TileType.IntersectionX,
            TilePos(1, 0) to TileType.StraightH,
            TilePos(2, 0) to TileType.IntersectionX,
            TilePos(2, 1) to TileType.StraightV,
            TilePos(2, 2) to TileType.IntersectionX,
        )
        val config = BalanceConfig()
        val city = City.create(tiles, emptyMap(), day = 1, config = config)
        val geometry = LaneGeometryBuilder.build(city.topology, city.tiles, emptyMap(), config)

        // Road edge E1: IntersectionX(0,0) → IntersectionX(2,0) going east.
        val e1 = city.topology.edges.values.single { e ->
            !e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).intersectionId.tilePos == TilePos(0, 0) &&
                city.topology.nodes.getValue(e.to).intersectionId.tilePos == TilePos(2, 0)
        }
        // Internal path E2: W-input → S-output in IntersectionX(2,0).
        val e2 = city.topology.edges.values.single { e ->
            e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).let { n ->
                    n.intersectionId.tilePos == TilePos(2, 0) && n.direction == CardinalDir.W
                } &&
                city.topology.nodes.getValue(e.to).let { n ->
                    n.intersectionId.tilePos == TilePos(2, 0) && n.direction == CardinalDir.S
                }
        }
        // Road edge E3: IntersectionX(2,0) → IntersectionX(2,2) going south.
        val e3 = city.topology.edges.values.single { e ->
            !e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).intersectionId.tilePos == TilePos(2, 0) &&
                city.topology.nodes.getValue(e.to).intersectionId.tilePos == TilePos(2, 2)
        }

        val route = listOf(e1.id, e2.id, e3.id)
        val vehicle = Vehicle(
            id = VehicleId("v1"),
            homeBuilding = BuildingId("b1"),
            currentDestination = CellPos(e3.id, 0),
            state = VehicleState.Moving(
                position = CellPos(e1.id, 0),
                remainingRoute = route,
                wholeRoute = route,
                scheduledPerfectTravelTicks = 0,
            ),
        )

        val cache = VehiclePathCache()
        cache.update(listOf(vehicle), city.topology, geometry)

        val path = cache.paths[vehicle.id]!!
        val arcE1 = geometry.laneByEdge.getValue(e1.id).tileLength
        val arcE2 = geometry.laneByEdge.getValue(e2.id).tileLength
        val arcE3 = geometry.laneByEdge.getValue(e3.id).tileLength

        assertEquals(0f,                    path.edgeStartArcLengths[0], 1e-4f, "route start at arc 0")
        assertEquals(arcE1,                 path.edgeStartArcLengths[1], 1e-4f, "start of E2 = E1 tileLength")
        assertEquals(arcE1 + arcE2,         path.edgeStartArcLengths[2], 1e-4f, "start of E3 = E1+E2 tileLength")
        assertEquals(arcE1 + arcE2 + arcE3, path.edgeStartArcLengths[3], 1e-4f, "totalArcLength = sum of all")
        assertEquals(path.totalArcLength,   path.edgeStartArcLengths[3], 1e-4f, "last entry == totalArcLength")
    }

    // T034: Path is reused when wholeRoute reference is the same (vehicle advancing); rebuilt when
    //       wholeRoute reference changes (reroute). O(1) invalidation check.
    @Test
    fun pathCacheInvalidatesOnWholeRouteReferenceChange() = runTest {
        val tiles = mapOf(
            TilePos(0, 0) to TileType.IntersectionX,
            TilePos(1, 0) to TileType.StraightH,
            TilePos(2, 0) to TileType.IntersectionX,
            TilePos(2, 1) to TileType.StraightV,
            TilePos(2, 2) to TileType.IntersectionX,
        )
        val config = BalanceConfig()
        val city = City.create(tiles, emptyMap(), day = 1, config = config)
        val geometry = LaneGeometryBuilder.build(city.topology, city.tiles, emptyMap(), config)

        val e1 = city.topology.edges.values.single { e ->
            !e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).intersectionId.tilePos == TilePos(0, 0) &&
                city.topology.nodes.getValue(e.to).intersectionId.tilePos == TilePos(2, 0)
        }
        val e2 = city.topology.edges.values.single { e ->
            e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).let { n ->
                    n.intersectionId.tilePos == TilePos(2, 0) && n.direction == CardinalDir.W
                } &&
                city.topology.nodes.getValue(e.to).let { n ->
                    n.intersectionId.tilePos == TilePos(2, 0) && n.direction == CardinalDir.S
                }
        }
        val e3 = city.topology.edges.values.single { e ->
            !e.isIntersectionPath &&
                city.topology.nodes.getValue(e.from).intersectionId.tilePos == TilePos(2, 0) &&
                city.topology.nodes.getValue(e.to).intersectionId.tilePos == TilePos(2, 2)
        }

        // wholeRoute is set once at schedule time and the same reference is carried across ticks.
        val wholeRoute = listOf(e1.id, e2.id, e3.id)

        fun vehicleAt(edgeId: EdgeId, cell: Int, remaining: List<EdgeId>, whole: List<EdgeId>) = Vehicle(
            id = VehicleId("v1"),
            homeBuilding = BuildingId("b1"),
            currentDestination = CellPos(e3.id, e3.cellCount - 1),
            state = VehicleState.Moving(
                position = CellPos(edgeId, cell),
                remainingRoute = remaining,
                wholeRoute = whole,
                scheduledPerfectTravelTicks = 0,
            ),
        )

        val cache = VehiclePathCache()

        // Spawn on E1; path built from wholeRoute.
        cache.update(listOf(vehicleAt(e1.id, 0, wholeRoute, wholeRoute)), city.topology, geometry)
        val original = cache.paths[VehicleId("v1")]!!
        assertEquals(3, original.routeSignature.size, "path covers whole 3-edge route")
        assertTrue(original.routeSignature === wholeRoute, "routeSignature is wholeRoute reference")

        // Advance to E2: remainingRoute shrinks but wholeRoute reference unchanged → reused.
        cache.update(listOf(vehicleAt(e2.id, 0, listOf(e2.id, e3.id), wholeRoute)), city.topology, geometry)
        assertTrue(cache.paths[VehicleId("v1")]!! === original, "path reused after crossing into E2")

        // Advance to E3: remainingRoute shrinks further, wholeRoute still same reference → reused.
        cache.update(listOf(vehicleAt(e3.id, 0, listOf(e3.id), wholeRoute)), city.topology, geometry)
        assertTrue(cache.paths[VehicleId("v1")]!! === original, "path reused after crossing into E3")

        // Reroute: new wholeRoute reference assigned → path rebuilt.
        val reroutedWholeRoute = listOf(e3.id, e1.id)
        cache.update(listOf(vehicleAt(e3.id, 0, reroutedWholeRoute, reroutedWholeRoute)), city.topology, geometry)
        assertTrue(cache.paths[VehicleId("v1")]!! !== original, "path rebuilt after reroute")
    }
}
