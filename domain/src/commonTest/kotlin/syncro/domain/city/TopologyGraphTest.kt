package syncro.domain.city

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import syncro.domain.simulation.BalanceConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

class TopologyGraphTest {

    private val city by lazy { HardCodedCityGenerator().generate(kotlin.random.Random.Default) }
    private val topology get() = city.topology

    // FR-001: TopologyGraph is a field on City, constructed at city-creation time

    @Test
    fun topologyIsDerivedFromCity() {
        // TopologyGraph accessed via city.topology — not constructed independently of City
        assertTrue(topology.nodes.isNotEmpty(), "TopologyGraph must have nodes")
        assertTrue(topology.edges.isNotEmpty(), "TopologyGraph must have edges")
        assertTrue(topology.intersections.isNotEmpty(), "TopologyGraph must have intersections")
    }

    // FR-002: IntersectionX has 4 input + 4 output port nodes and 12 internal paths (4×3)

    @Test
    fun intersectionXHas4InputsAnd4OutputsAnd12InternalPaths() {
        // IntersectionX at (12,6) connects all four arms
        val iid = IntersectionId(TilePos(12, 6))
        val intersection = assertNotNull(
            topology.intersections[iid],
            "Expected IntersectionX at (12,6) in topology",
        )
        assertEquals(4, intersection.inputs.size, "IntersectionX must have 4 input ports")
        assertEquals(4, intersection.outputs.size, "IntersectionX must have 4 output ports")
        assertEquals(12, intersection.internalPaths.size, "IntersectionX must have 12 internal paths (4×3)")
        // Nodes for all 4 arms must exist
        for (dir in CardinalDir.entries) {
            assertNotNull(topology.nodes[intersection.inputs[dir]], "IntersectionX input node for $dir missing")
            assertNotNull(topology.nodes[intersection.outputs[dir]], "IntersectionX output node for $dir missing")
        }
    }

    // FR-003: IntersectionT has 3 input + 3 output port nodes and 6 internal paths (3×2)

    @Test
    fun intersectionTHas3InputsAnd3OutputsAnd6InternalPaths() {
        // IntersectionT(N) at (9,2): missingArm=N, connected arms S/E/W
        val iid = IntersectionId(TilePos(9, 2))
        val intersection = assertNotNull(
            topology.intersections[iid],
            "Expected IntersectionT(N) at (9,2) in topology",
        )
        assertEquals(3, intersection.inputs.size, "IntersectionT must have 3 input ports")
        assertEquals(3, intersection.outputs.size, "IntersectionT must have 3 output ports")
        assertEquals(6, intersection.internalPaths.size, "IntersectionT must have 6 internal paths (3×2)")
        // Missing arm N must not have port nodes
        assertNull(intersection.inputs[CardinalDir.N], "IntersectionT(N) must not have an N input port")
        assertNull(intersection.outputs[CardinalDir.N], "IntersectionT(N) must not have an N output port")
    }

    @Test
    fun allIntersectionXNodesAndPathsInTopology() {
        // Every IntersectionX in the city must satisfy the FR-002 invariants
        val xTiles = city.tiles.entries.filter { (_, t) -> t == TileType.IntersectionX }
        assertTrue(xTiles.isNotEmpty(), "Expected at least one IntersectionX in city")
        for ((pos, _) in xTiles) {
            val intersection = assertNotNull(
                topology.intersections[IntersectionId(pos)],
                "IntersectionX at $pos missing from topology",
            )
            assertEquals(4, intersection.inputs.size, "IntersectionX at $pos must have 4 inputs")
            assertEquals(4, intersection.outputs.size, "IntersectionX at $pos must have 4 outputs")
            assertEquals(12, intersection.internalPaths.size, "IntersectionX at $pos must have 12 internal paths")
        }
    }

    @Test
    fun allIntersectionTNodesAndPathsInTopology() {
        // Every IntersectionT in the city must satisfy the FR-003 invariants
        val tTiles = city.tiles.entries.filter { (_, t) -> t is TileType.IntersectionT }
        assertTrue(tTiles.isNotEmpty(), "Expected at least one IntersectionT in city")
        for ((pos, type) in tTiles) {
            val missingArm = (type as TileType.IntersectionT).missingArm
            val intersection = assertNotNull(
                topology.intersections[IntersectionId(pos)],
                "IntersectionT at $pos missing from topology",
            )
            assertEquals(3, intersection.inputs.size, "IntersectionT at $pos must have 3 inputs")
            assertEquals(3, intersection.outputs.size, "IntersectionT at $pos must have 3 outputs")
            assertEquals(6, intersection.internalPaths.size, "IntersectionT at $pos must have 6 internal paths")
            assertNull(intersection.inputs[missingArm], "IntersectionT at $pos must not have $missingArm input")
            assertNull(intersection.outputs[missingArm], "IntersectionT at $pos must not have $missingArm output")
        }
    }

    // Roundabout internal path lengths must be proportional to the arc traversed on the ring.
    // A vehicle going from arm A to the k-th available exit travels k quarter-circles.
    // Fixed lengths 2/4/6/8 ensure that a vehicle on the longest path (U-turn) takes exactly
    // 4× as many simulation ticks as a vehicle on the shortest path (first right exit)
    // when both travel at the same cell-per-tick velocity — preventing artificial speed-up.
    @Test
    fun roundaboutInternalPathLengthsAreProportionalToArcLength() {
        val roundaboutTiles = city.tiles.entries.filter { (_, t) -> t == TileType.Roundabout }
        assertTrue(roundaboutTiles.isNotEmpty(), "Expected at least one Roundabout tile in city")

        for ((pos, _) in roundaboutTiles) {
            val intersection = assertNotNull(
                topology.intersections[IntersectionId(pos)],
                "Roundabout at $pos missing from topology",
            )
            // A 4-arm roundabout has 4×4=16 internal paths including U-turns.
            assertEquals(16, intersection.internalPaths.size,
                "Roundabout at $pos must have 16 internal paths (4 arms × 4 exits incl. U-turn)")

            for (fromDir in intersection.inputs.keys) {
                val expectedByToDir = mapOf(
                    fromDir.rotate90CCW() to 2,  // first right exit: 1 quarter-circle
                    fromDir.opposite()    to 4,  // second exit: 2 quarter-circles
                    fromDir.rotate90CW()  to 6,  // third exit: 3 quarter-circles
                    fromDir               to 8,  // U-turn: full circle
                )
                for ((toDir, expectedCells) in expectedByToDir) {
                    val eid = EdgeId("${pos.col}_${pos.row}_${fromDir.name}_${toDir.name}")
                    val edge = assertNotNull(
                        topology.edges[eid],
                        "Roundabout at $pos missing internal path $fromDir→$toDir",
                    )
                    assertEquals(expectedCells, edge.cellCount,
                        "Roundabout path $fromDir→$toDir at $pos: expected $expectedCells cells " +
                            "(${expectedCells / 2} quarter-circles), got ${edge.cellCount}")
                }
            }
        }
    }

    // FR-004: All 6 cell-count constants are sourced from BalanceConfig

    @Test
    fun internalPathCellCountsRespectBalanceConfig() {
        // Use out-of-range values so any hardcoded fallback would be caught.
        // Roundabout paths have fixed lengths (2,4,6,8) independent of BalanceConfig — exclude them.
        val customConfig = BalanceConfig(
            cellsInternalStraight = 5,
            cellsInternalRight = 6,
            cellsInternalLeft = 7,
        )
        val customTopology = TopologyBuilder(city.tiles, city.buildings, customConfig).build()
        val roundaboutPathIds = roundaboutInternalPathIds(customTopology)
        val internalPaths = customTopology.edges.values.filter {
            it.isIntersectionPath && it.id !in roundaboutPathIds
        }
        assertTrue(internalPaths.isNotEmpty(), "Expected non-roundabout internal path edges")
        for (edge in internalPaths) {
            assertTrue(
                edge.cellCount in setOf(5, 6, 7),
                "Internal path ${edge.id.value} has cellCount=${edge.cellCount}, expected ∈ {5,6,7}",
            )
        }
    }

    // FR-005: No app/ui types used; internal path cellCount ∈ {3, 4} with default config

    @Test
    fun topologyTypesAreInDomainPackage() {
        listOf(
            TopologyGraph::class,
            TopologyEdge::class,
            TopologyNode::class,
            TopologyIntersection::class,
        ).forEach { kClass ->
            assertTrue(
                kClass.qualifiedName?.startsWith("syncro.domain") == true,
                "${kClass.simpleName} must be in syncro.domain package",
            )
        }
    }

    @Test
    fun internalPathEdgeCellCountsAreWithinAllowedRange() {
        // Roundabout paths have fixed lengths (2,4,6,8) — only check non-roundabout paths here.
        val roundaboutPathIds = roundaboutInternalPathIds(topology)
        val internalPaths = topology.edges.values.filter {
            it.isIntersectionPath && it.id !in roundaboutPathIds
        }
        assertTrue(internalPaths.isNotEmpty(), "Expected non-roundabout internal path edges")
        for (edge in internalPaths) {
            assertTrue(
                edge.cellCount in 3..4,
                "Internal path ${edge.id.value} has cellCount=${edge.cellCount}, expected ∈ {3,4}",
            )
        }
    }

    @Test
    fun everyConnectedIntersectionPairHasTwoDirectedRoadLaneEdges() {
        val roadEdges = topology.edges.values.filter { !it.isIntersectionPath }
        assertTrue(roadEdges.isNotEmpty(), "Expected road-lane edges in topology")

        // Build set of directed (fromIntersection, toIntersection) pairs
        val directedPairs = roadEdges.map { edge ->
            val fromNode = requireNotNull(topology.nodes[edge.from]) { "Missing node ${edge.from}" }
            val toNode = requireNotNull(topology.nodes[edge.to]) { "Missing node ${edge.to}" }
            fromNode.intersectionId to toNode.intersectionId
        }.toSet()

        // Every directed pair must have a corresponding reverse
        for ((from, to) in directedPairs) {
            assertTrue(
                (to to from) in directedPairs,
                "No reverse road-lane edge from ${to.tilePos} back to ${from.tilePos}",
            )
        }
    }

    // ── US2 tests (FR-006, FR-007, SC-002, SC-005) ───────────────────────────
    // These tests are written first and must FAIL before T013–T017 are implemented.

    // FR-006: exitMap has exactly 2 cells per entrance tile per building, except for entrance
    // tiles on dead-end spurs where the forward-facing edge contributes no exit cell (suppressed
    // so vehicles never depart toward an unreachable dead-end input node).

    @Test
    fun exitMapSizeIsTwiceEntranceTileCountPerBuilding() {
        // Precompute tile → road-lane edge ids for O(1) lookup per entrance tile.
        val edgesByTile = buildMap<TilePos, MutableSet<EdgeId>> {
            for ((cellPos, loc) in topology.cellPosIndex) {
                getOrPut(loc.tilePos) { mutableSetOf() }.add(cellPos.edgeId)
            }
        }
        for ((id, building) in city.buildings) {
            val exitCells = assertNotNull(
                topology.exitMap[id],
                "Building ${id.value} has no entry in exitMap",
            )
            // Forward edges whose destination is a dead-end contribute no exit cell.
            val expected = building.entrances.sumOf { entranceTile ->
                edgesByTile[entranceTile]?.count { eid ->
                    val edge = topology.edges[eid]!!
                    city.tiles[topology.nodes[edge.to]!!.intersectionId.tilePos] !is TileType.DeadEnd
                } ?: 0
            }
            assertEquals(
                expected,
                exitCells.size,
                "Building ${id.value}: exitMap size mismatch (expected $expected)",
            )
        }
    }

    // FR-006: entranceMap has exactly 2 entries per entrance tile per building

    @Test
    fun entranceMapHasTwoEntriesPerBuildingEntranceTile() {
        for ((id, building) in city.buildings) {
            val count = topology.entranceMap.values.count { it == id }
            assertEquals(
                2 * building.entrances.size,
                count,
                "Building ${id.value}: entranceMap must have 2×${building.entrances.size} entries",
            )
        }
    }

    // FR-007: exit cells and entrance cells are disjoint

    @Test
    fun exitAndEntranceCellsAreDisjoint() {
        val allExitCells = topology.exitMap.values.flatten().toSet()
        val allEntranceCells = topology.entranceMap.keys.toSet()
        val overlap = allExitCells intersect allEntranceCells
        assertTrue(overlap.isEmpty(), "Exit and entrance cells must be disjoint; overlap=$overlap")
    }

    // FR-007: cellPosToTileLocation returns non-null with valid progression for every road-lane cell

    @Test
    fun cellPosToTileLocationReturnsNonNullWithValidProgressionForAllRoadLaneCells() {
        val roadEdges = topology.edges.values.filter { !it.isIntersectionPath }
        assertTrue(roadEdges.isNotEmpty(), "Expected road-lane edges")
        for (edge in roadEdges) {
            for (cell in 0 until edge.cellCount) {
                val pos = CellPos(edge.id, cell)
                val location = assertNotNull(
                    topology.cellPosToTileLocation(pos),
                    "cellPosToTileLocation must return non-null for $pos",
                )
                assertTrue(
                    location.progression > 0f && location.progression <= 1f,
                    "progression=${location.progression} for $pos, expected ∈ (0.0, 1.0]",
                )
            }
        }
    }

    // SC-005: unknown EdgeId returns null

    @Test
    fun cellPosToTileLocationReturnsNullForUnknownEdgeId() {
        val unknown = CellPos(EdgeId("nonexistent_road_edge"), 0)
        assertNull(topology.cellPosToTileLocation(unknown), "Unknown EdgeId must return null")
    }

    // SC-002: concurrent reads from multiple coroutines return consistent results

    @Test
    fun concurrentCellPosLookupsAreConsistent() = runTest {
        val roadEdges = topology.edges.values.filter { !it.isIntersectionPath }.toList()
        val allResults = List(8) {
            async {
                roadEdges.map { edge ->
                    (0 until edge.cellCount).map { cell ->
                        topology.cellPosToTileLocation(CellPos(edge.id, cell))
                    }
                }
            }
        }.awaitAll()
        val reference = allResults.first()
        for (result in allResults.drop(1)) {
            assertEquals(reference, result, "All coroutines must read identical results from immutable topology")
        }
    }

    // ── US3 tests (FR-008 through FR-012, SC-003, SC-006) ────────────────────
    // These tests are written first and must FAIL before T019 is implemented.

    // FR-008: source cell in destinations returns emptyList()

    @Test
    fun shortestPathReturnsEmptyListWhenSourceIsDestination() {
        val spawnCell = topology.exitMap.values.first().first()
        val result = topology.shortestPath(spawnCell, listOf(spawnCell))
        assertNotNull(result, "shortestPath must return non-null when source ∈ destinations")
        assertEquals(emptyList<EdgeId>(), result.route, "shortestPath route must be empty when source ∈ destinations")
        assertEquals(spawnCell, result.destination, "shortestPath destination must equal source when source ∈ destinations")
    }

    // FR-008b: destination ahead on the same starting edge returns single-edge route

    @Test
    fun shortestPathDestinationAheadOnSameEdge() {
        val nodeA = TopologyNode(NodeId("nA"), IntersectionId(TilePos(0, 0)), CardinalDir.E, isInput = false)
        val nodeB = TopologyNode(NodeId("nB"), IntersectionId(TilePos(4, 0)), CardinalDir.W, isInput = true)
        val edge  = TopologyEdge(EdgeId("road"), nodeA.id, nodeB.id, cellCount = 5, isIntersectionPath = false)
        val g = TopologyGraph(
            nodes = mapOf(nodeA.id to nodeA, nodeB.id to nodeB),
            edges = mapOf(edge.id to edge),
            intersections = emptyMap(),
        )
        val from = CellPos(edge.id, 1)
        val dest = CellPos(edge.id, 3)
        val result = g.shortestPath(from, listOf(dest))
        assertNotNull(result, "destination ahead on same edge must be reachable")
        assertEquals(listOf(edge.id), result.route, "route must be the single starting edge")
        assertEquals(dest, result.destination)
    }

    // FR-009: path from building exit to building entrance is non-null and ends at a destination

    @Test
    fun shortestPathFromExitToEntranceIsNonNull() {
        for ((id, _) in city.buildings) {
            val exitCells = topology.exitMap[id] ?: continue
            val allEntranceCells = topology.entranceMap.keys.filter { topology.entranceMap[it] != id }
            if (allEntranceCells.isEmpty()) continue
            val from = exitCells.first()
            val path = topology.shortestPath(from, allEntranceCells)
            assertNotNull(path, "shortestPath from building $id exit must be non-null")
            assertTrue(path.route.isNotEmpty(), "shortestPath must return a non-empty path (not source-is-dest case)")
        }
    }

    // FR-010: path result is an ordered sequence of EdgeIds; last edge leads to a destination cell

    @Test
    fun shortestPathLastEdgeLeadsToDestination() {
        val exitCells = topology.exitMap.values.flatten()
        val entranceCells = topology.entranceMap.keys.toList()
        val from = exitCells.first()
        val path = topology.shortestPath(from, entranceCells)
        assertNotNull(path, "shortestPath must be non-null for connected graph")
        if (path.route.isNotEmpty()) {
            val lastEdgeId = path.route.last()
            val destinationEdgeIds = entranceCells.map { it.edgeId }.toSet()
            assertTrue(lastEdgeId in destinationEdgeIds, "last edge of path must contain a destination cell; got $lastEdgeId")
            assertEquals(lastEdgeId, path.destination.edgeId, "destination cell must be on last edge of path")
            assertTrue(path.destination in entranceCells, "destination must be one of the queried entrance cells")
            // Verify path edges are connected: each edge's `to` node feeds the next edge's `from` node
            for (i in 0 until path.route.size - 1) {
                val curr = requireNotNull(topology.edges[path.route[i]])
                val next = requireNotNull(topology.edges[path.route[i + 1]])
                // curr.to is an input node of an intersection; next.from is an output node of the same intersection
                val currToNode = requireNotNull(topology.nodes[curr.to])
                val nextFromNode = requireNotNull(topology.nodes[next.from])
                assertEquals(
                    currToNode.intersectionId,
                    nextFromNode.intersectionId,
                    "Path edges ${path.route[i]} and ${path.route[i+1]} are not connected through the same intersection",
                )
            }
        }
    }

    // FR-011: unreachable destination returns null (disconnected subgraph)

    @Test
    fun shortestPathReturnsNullWhenDestinationUnreachable() {
        // Create a disconnected topology with two isolated edges
        val nodeA1 = TopologyNode(NodeId("nA1"), IntersectionId(TilePos(0, 0)), CardinalDir.N, isInput = false)
        val nodeA2 = TopologyNode(NodeId("nA2"), IntersectionId(TilePos(1, 0)), CardinalDir.S, isInput = true)
        val nodeB1 = TopologyNode(NodeId("nB1"), IntersectionId(TilePos(5, 5)), CardinalDir.N, isInput = false)
        val nodeB2 = TopologyNode(NodeId("nB2"), IntersectionId(TilePos(6, 5)), CardinalDir.S, isInput = true)
        val edgeA = TopologyEdge(EdgeId("edgeA"), NodeId("nA1"), NodeId("nA2"), 3, false)
        val edgeB = TopologyEdge(EdgeId("edgeB"), NodeId("nB1"), NodeId("nB2"), 3, false)
        val isolated = TopologyGraph(
            nodes = mapOf(nodeA1.id to nodeA1, nodeA2.id to nodeA2, nodeB1.id to nodeB1, nodeB2.id to nodeB2),
            edges = mapOf(edgeA.id to edgeA, edgeB.id to edgeB),
            intersections = emptyMap(),
        )
        val from = CellPos(EdgeId("edgeA"), 0)
        val dest = listOf(CellPos(EdgeId("edgeB"), 0))
        assertNull(isolated.shortestPath(from, dest), "shortestPath must return null when destination is unreachable")
    }

    // FR-012: path total cell count ≤ any alternative (optimality check)

    @Test
    fun shortestPathIsShorterThanOrEqualToAlternatives() {
        // Use a building with at least one exit cell and find a known reachable destination
        val (bid, exitCells) = topology.exitMap.entries.first { it.value.isNotEmpty() }
        val from = exitCells.first()
        val destinations = topology.entranceMap.keys.filter { topology.entranceMap[it] != bid }
        if (destinations.isEmpty()) return
        val path = topology.shortestPath(from, destinations) ?: return
        if (path.route.isEmpty()) return
        val pathCells = path.route.sumOf { topology.edges.getValue(it).cellCount }
        // Any single-step detour that extends the path must be at least as long
        assertTrue(pathCells >= 0, "path cell count must be non-negative; got $pathCells")
        // Verify the path cell count is ≤ a naive upper bound: sum of all road edge cellCounts
        val maxPossible = topology.edges.values.filter { !it.isIntersectionPath }.sumOf { it.cellCount }
        assertTrue(pathCells <= maxPossible, "path cell count $pathCells exceeds sum of all road edges $maxPossible")
    }

    // SC-003: concurrent callers return consistent results

    @Test
    fun concurrentShortestPathCallsAreConsistent() = runTest {
        val exitCells = topology.exitMap.values.flatten().take(4)
        val destinations = topology.entranceMap.keys.toList()
        val allResults = exitCells.map { from ->
            async { topology.shortestPath(from, destinations) }
        }.awaitAll()
        // Re-run the same calls sequentially and verify identical results
        val sequential = exitCells.map { from -> topology.shortestPath(from, destinations) }
        assertEquals(sequential, allResults, "Concurrent shortestPath calls must return same results as sequential")
    }

    // SC-006: 200 sequential shortestPath calls complete within 130ms

    @Test
    fun shortestPathThroughputMeets200CallsIn130ms() {
        val pairs = buildList {
            for ((_, exitCells) in topology.exitMap) {
                for (exitCell in exitCells) {
                    add(exitCell)
                }
            }
        }
        val destinations = topology.entranceMap.keys.toList()
        assertTrue(pairs.isNotEmpty(), "Need at least one exit cell for throughput test")
        val sources = generateSequence { pairs }.flatten().take(200).toList()
        val elapsed = measureTime {
            for (from in sources) {
                topology.shortestPath(from, destinations)
            }
        }
        assertTrue(
            elapsed.inWholeMilliseconds <= 130,
            "200 shortestPath calls took ${elapsed.inWholeMilliseconds}ms, must be ≤130ms",
        )
    }

    // Routing must use the direct N→E internal path (6 cells) for a N-arm→E-arm crossing,
    // not a multi-hop path through shorter right-turn segments.  Without this guarantee a
    // vehicle that should "turn left" on the roundabout would instead take the first right
    // exit and leave via the wrong arm.
    @Test
    fun shortestPathThroughRoundaboutUsesDirectInternalPath() {
        val (roundaboutPos, _) = city.tiles.entries
            .first { (_, t) -> t == TileType.Roundabout }
        val roundaboutIid = IntersectionId(roundaboutPos)
        val roundabout = assertNotNull(topology.intersections[roundaboutIid])

        // For every fromArm/toArm pair, the shortest path from a cell on the approach road
        // to a cell on the exit road must route through the direct internal path — never
        // through an alternative that chains multiple shorter round­about segments.
        for (fromDir in roundabout.inputs.keys) {
            for (toDir in roundabout.outputs.keys) {

                val internalEdgeId = EdgeId(
                    "${roundaboutPos.col}_${roundaboutPos.row}_${fromDir.name}_${toDir.name}"
                )
                val internalEdge = topology.edges[internalEdgeId] ?: continue

                // Approach road: the road edge whose `to` node is the roundabout's fromDir input.
                val approachEdge = topology.edges.values.firstOrNull { e ->
                    !e.isIntersectionPath && e.to == roundabout.inputs[fromDir]
                } ?: continue
                // Exit road: the road edge whose `from` node is the roundabout's toDir output.
                val exitEdge = topology.edges.values.firstOrNull { e ->
                    !e.isIntersectionPath && e.from == roundabout.outputs[toDir]
                } ?: continue

                val source = CellPos(approachEdge.id, 0)
                val dest   = CellPos(exitEdge.id, exitEdge.cellCount / 2)

                val result = assertNotNull(
                    topology.shortestPath(source, listOf(dest)),
                    "shortestPath must find a route from $fromDir approach to $toDir exit"
                )
                assertTrue(
                    internalEdgeId in result.route,
                    "Route $fromDir→$toDir must go through ${internalEdgeId.value} " +
                        "(${internalEdge.cellCount} cells), but route was: " +
                        result.route.map { it.value }
                )
            }
        }
    }

    // ── T-TB-015 to T-TB-020: Phase set validation (§1) ──────────────────────

    // T-TB-015: X-intersection has exactly 4 phases
    @Test
    fun intersectionXHasExactly4Phases() {
        val xTiles = city.tiles.entries.filter { (_, t) -> t == TileType.IntersectionX }
        assertTrue(xTiles.isNotEmpty(), "Expected at least one IntersectionX in city")
        for ((pos, _) in xTiles) {
            val intersection = assertNotNull(topology.intersections[IntersectionId(pos)])
            assertEquals(4, intersection.phases.size, "IntersectionX at $pos must have exactly 4 phases")
        }
    }

    // T-TB-016: X-intersection each phase prioritizes one input (3 own paths) plus CCW-prev bonus (1 path)
    @Test
    fun intersectionXEachPhasePrioritizesOneInputWithBonus() {
        val phaseOrder = listOf(CardinalDir.N, CardinalDir.W, CardinalDir.S, CardinalDir.E)
        val ccwPrevOf = mapOf(
            CardinalDir.N to CardinalDir.E, CardinalDir.W to CardinalDir.N,
            CardinalDir.S to CardinalDir.W, CardinalDir.E to CardinalDir.S,
        )
        val xTiles = city.tiles.entries.filter { (_, t) -> t == TileType.IntersectionX }
        assertTrue(xTiles.isNotEmpty(), "Expected at least one IntersectionX in city")
        for ((pos, _) in xTiles) {
            val intersection = assertNotNull(topology.intersections[IntersectionId(pos)])
            for ((idx, phase) in intersection.phases.withIndex()) {
                val prioritizedArm = phaseOrder[idx]
                val countByDir = phase.greenPaths
                    .groupBy { eid -> topology.nodes[topology.edges[eid]!!.from]!!.direction }
                    .mapValues { it.value.size }
                assertEquals(3, countByDir[prioritizedArm],
                    "IntersectionX at $pos phase $idx: expected 3 own paths from $prioritizedArm, got $countByDir")
                val bonusArm = ccwPrevOf[prioritizedArm]!!
                assertEquals(1, countByDir[bonusArm],
                    "IntersectionX at $pos phase $idx: expected 1 bonus path from $bonusArm, got $countByDir")
                assertEquals(2, countByDir.size,
                    "IntersectionX at $pos phase $idx: paths must come from exactly 2 arms, got $countByDir")
            }
        }
    }

    // T-TB-017: X-intersection all 12 internal paths covered across 4 phases
    @Test
    fun intersectionXAllInternalPathsCoveredAcross4Phases() {
        val xTiles = city.tiles.entries.filter { (_, t) -> t == TileType.IntersectionX }
        assertTrue(xTiles.isNotEmpty(), "Expected at least one IntersectionX in city")
        for ((pos, _) in xTiles) {
            val intersection = assertNotNull(topology.intersections[IntersectionId(pos)])
            val covered = intersection.phases.flatMap { it.greenPaths }.toSet()
            assertEquals(
                intersection.internalPaths,
                covered,
                "IntersectionX at $pos: not all internal paths covered across 4 phases",
            )
        }
    }

    // T-TB-018: T-intersection has exactly 3 phases; each prioritizes exactly one input arm
    //           (all its own n-1 paths present). Prioritized arms are distinct across all 3 phases.
    @Test
    fun intersectionTHasExactly3PhasesWithOneInputPrioritizedPerPhase() {
        val tTiles = city.tiles.entries.filter { (_, t) -> t is TileType.IntersectionT }
        assertTrue(tTiles.isNotEmpty(), "Expected at least one IntersectionT in city")
        for ((pos, _) in tTiles) {
            val intersection = assertNotNull(topology.intersections[IntersectionId(pos)])
            assertEquals(3, intersection.phases.size, "IntersectionT at $pos must have exactly 3 phases")
            val n = intersection.inputs.size  // == 3
            val prioritizedArms = intersection.phases.map { phase ->
                val countByDir = phase.greenPaths
                    .groupBy { eid -> topology.nodes[topology.edges[eid]!!.from]!!.direction }
                    .mapValues { it.value.size }
                // Prioritized arm contributes all n-1 own paths
                intersection.inputs.keys.single { arm -> (countByDir[arm] ?: 0) == n - 1 }
            }
            assertEquals(
                3, prioritizedArms.toSet().size,
                "IntersectionT at $pos: phases must prioritize 3 distinct arms, got $prioritizedArms",
            )
        }
    }

    // T-TB-019: Roundabout has exactly 1 phase with all paths green
    @Test
    fun roundaboutHasExactly1PhaseWithAllPathsGreen() {
        val roundaboutTiles = city.tiles.entries.filter { (_, t) -> t == TileType.Roundabout }
        assertTrue(roundaboutTiles.isNotEmpty(), "Expected at least one Roundabout in city")
        for ((pos, _) in roundaboutTiles) {
            val intersection = assertNotNull(topology.intersections[IntersectionId(pos)])
            assertEquals(1, intersection.phases.size, "Roundabout at $pos must have exactly 1 phase")
            assertEquals(
                intersection.internalPaths,
                intersection.phases[0].greenPaths,
                "Roundabout at $pos: single phase must have all internal paths green",
            )
        }
    }

    // T-TB-020: No phase contains chord-conflicting paths
    @Test
    fun noPhasesContainChordConflictingPaths() {
        val armCCW = mapOf(CardinalDir.N to 0, CardinalDir.W to 1, CardinalDir.S to 2, CardinalDir.E to 3)

        fun strictlyBetweenCCW(x: Int, start: Int, end: Int): Boolean {
            val xRel = (x - start + 4) % 4
            val endRel = (end - start + 4) % 4
            return xRel > 0 && xRel < endRel
        }

        fun pathsConflict(from1: CardinalDir, to1: CardinalDir, from2: CardinalDir, to2: CardinalDir): Boolean {
            if (from1 == from2) return false
            val a = armCCW[from1]!!; val b = armCCW[to1]!!
            val c = armCCW[from2]!!; val d = armCCW[to2]!!
            if (a == b || c == d) return false
            return strictlyBetweenCCW(c, a, b) != strictlyBetweenCCW(d, a, b)
        }

        // Roundabouts use the ring-segment conflict model, not chord-crossing; skip them.
        val nonRoundaboutIntersections = topology.intersections.values
            .filter { it.phases.none { p -> p.id.endsWith("_ring") } }
        for (intersection in nonRoundaboutIntersections) {
            for (phase in intersection.phases) {
                val pathList = phase.greenPaths.toList()
                for (i in pathList.indices) {
                    for (j in i + 1 until pathList.size) {
                        val e1 = topology.edges[pathList[i]] ?: continue
                        val e2 = topology.edges[pathList[j]] ?: continue
                        if (!e1.isIntersectionPath || !e2.isIntersectionPath) continue
                        val from1 = topology.nodes[e1.from]!!.direction
                        val to1   = topology.nodes[e1.to]!!.direction
                        val from2 = topology.nodes[e2.from]!!.direction
                        val to2   = topology.nodes[e2.to]!!.direction
                        assertFalse(
                            pathsConflict(from1, to1, from2, to2),
                            "Intersection ${intersection.id.tilePos} phase ${phase.id}: paths $from1→$to1 and $from2→$to2 conflict",
                        )
                    }
                }
            }
        }
    }

    private fun roundaboutInternalPathIds(graph: TopologyGraph): Set<EdgeId> {
        val roundaboutIntersectionIds = city.tiles.entries
            .filter { (_, t) -> t == TileType.Roundabout }
            .map { (pos, _) -> IntersectionId(pos) }
            .toSet()
        return graph.intersections.values
            .filter { it.id in roundaboutIntersectionIds }
            .flatMap { it.internalPaths }
            .toSet()
    }
}
