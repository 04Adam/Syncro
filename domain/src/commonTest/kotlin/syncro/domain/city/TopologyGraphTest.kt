package syncro.domain.city

import syncro.domain.simulation.BalanceConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TopologyGraphTest {

    private val city by lazy { HardCodedCityGenerator().generate() }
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

    // FR-004: All 6 cell-count constants are sourced from BalanceConfig

    @Test
    fun internalPathCellCountsRespectBalanceConfig() {
        // Use out-of-range values so any hardcoded fallback would be caught
        val customConfig = BalanceConfig(
            cellsInternalStraight = 5,
            cellsInternalRight = 6,
            cellsInternalLeft = 7,
        )
        val customTopology = TopologyBuilder(city.tiles, city.buildings, customConfig).build()
        val internalPaths = customTopology.edges.values.filter { it.isIntersectionPath }
        assertTrue(internalPaths.isNotEmpty(), "Expected internal path edges")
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
        val internalPaths = topology.edges.values.filter { it.isIntersectionPath }
        assertTrue(internalPaths.isNotEmpty(), "Expected internal path edges")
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
}
