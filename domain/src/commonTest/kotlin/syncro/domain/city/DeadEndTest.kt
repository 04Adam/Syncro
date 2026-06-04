package syncro.domain.city

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Tests T1–T4 and T7 from the dead-ends feature spec.
 *
 * Shared city layout (single row, 6 tiles wide):
 *
 *   IntersectionT(W)(0,5)  StraightH(1,5)  StraightH(2,5)
 *   IntersectionX(3,5)     StraightH(4,5)  DeadEnd(E)(5,5)
 *
 * IntersectionT(W) opens N/S/E (missingArm=W).  IntersectionX opens all 4 arms.
 * Westward road: IntersectionX(3,5) ↔ IntersectionT(W)(0,5)  — b_far entrance at (1,5).
 * Dead-end spur: IntersectionX(3,5) → DeadEnd(E)(5,5)         — b_test entrance at (4,5).
 */
class DeadEndTest {

    private val deadEndPos  = TilePos(5, 5)
    private val mainIntPos  = TilePos(3, 5)

    private val sharedTiles = mapOf(
        TilePos(0, 5) to TileType.IntersectionT(CardinalDir.W),
        TilePos(1, 5) to TileType.StraightH,
        TilePos(2, 5) to TileType.StraightH,
        TilePos(3, 5) to TileType.IntersectionX,
        TilePos(4, 5) to TileType.StraightH,
        TilePos(5, 5) to TileType.DeadEnd(CardinalDir.E),
    )

    private val bTest = Building(
        id = BuildingId("b_test"),
        type = BuildingType.Residential,
        entrances = listOf(TilePos(4, 5)),
        occupiedTiles = setOf(TilePos(4, 4)),  // above the spur road tile
    )
    private val bFar = Building(
        id = BuildingId("b_far"),
        type = BuildingType.Residential,
        entrances = listOf(TilePos(1, 5)),
        occupiedTiles = setOf(TilePos(1, 4)),  // above the far road tile
    )

    // T1 — no buildings needed; only road tiles
    private val baseCity = City.create(tiles = sharedTiles, buildings = emptyMap(), day = 1)

    // T2–T4 — both buildings present
    private val city = City.create(
        tiles = sharedTiles,
        buildings = mapOf(bTest.id to bTest, bFar.id to bFar),
        day = 1,
    )

    // ── T1 — Dead-end intersection record ────────────────────────────────────

    @Test
    fun deadEndProducesIntersectionRecordWithNoPathsOrPhases() {
        val record = assertNotNull(
            baseCity.topology.intersections[IntersectionId(deadEndPos)],
            "Dead-end tile must produce a TopologyIntersection",
        )
        assertTrue(record.internalPaths.isEmpty(), "Dead-end must have no internal paths")
        assertTrue(record.phases.isEmpty(), "Dead-end must have no phases")
        assertTrue(record.cellConflicts.isEmpty(), "Dead-end must have no cell conflicts")
        assertEquals(
            setOf(CardinalDir.W), record.inputs.keys,
            "Dead-end(E) open arm = E.opposite() = W; must have W input only",
        )
        assertEquals(
            setOf(CardinalDir.W), record.outputs.keys,
            "Dead-end(E) open arm = E.opposite() = W; must have W output only",
        )
    }

    // ── T2 — Forward edge has no exit cells; backward edge has exit cells ─────

    @Test
    fun forwardEdgeHasNoExitCellsBackwardEdgeHasThem() {
        val topology = city.topology
        val mainInt  = topology.intersections[IntersectionId(mainIntPos)]!!
        val deadInt  = topology.intersections[IntersectionId(deadEndPos)]!!

        val forwardEdge = topology.edges.values.single { e ->
            !e.isIntersectionPath && e.from == mainInt.outputs[CardinalDir.E]
        }
        val backwardEdge = topology.edges.values.single { e ->
            !e.isIntersectionPath && e.from == deadInt.outputs[CardinalDir.W]
        }

        val exitCells = topology.exitMap[BuildingId("b_test")] ?: emptyList()
        assertFalse(
            exitCells.any { it.edgeId == forwardEdge.id },
            "Forward edge (toward dead-end) must contribute no exit cells for b_test",
        )
        assertTrue(
            exitCells.any { it.edgeId == backwardEdge.id },
            "Backward edge (away from dead-end) must contribute exit cells for b_test",
        )
    }

    // ── T3 — Entrance cells exist on both edges ───────────────────────────────

    @Test
    fun entranceCellsExistOnBothForwardAndBackwardEdges() {
        val topology = city.topology
        val mainInt  = topology.intersections[IntersectionId(mainIntPos)]!!
        val deadInt  = topology.intersections[IntersectionId(deadEndPos)]!!

        val forwardEdge = topology.edges.values.single { e ->
            !e.isIntersectionPath && e.from == mainInt.outputs[CardinalDir.E]
        }
        val backwardEdge = topology.edges.values.single { e ->
            !e.isIntersectionPath && e.from == deadInt.outputs[CardinalDir.W]
        }

        val entranceCells = topology.buildingEntrancesMap[BuildingId("b_test")] ?: emptyList()
        assertTrue(
            entranceCells.any { it.edgeId == forwardEdge.id },
            "Entrance cells must exist on the forward edge",
        )
        assertTrue(
            entranceCells.any { it.edgeId == backwardEdge.id },
            "Entrance cells must exist on the backward edge",
        )
    }

    // ── T4 — shortestPath from backward-edge exit cell reaches b_far ──────────

    @Test
    fun shortestPathFromBackwardEdgeExitCellSucceeds() {
        val topology  = city.topology
        val deadInt   = topology.intersections[IntersectionId(deadEndPos)]!!

        val backwardEdge = topology.edges.values.single { e ->
            !e.isIntersectionPath && e.from == deadInt.outputs[CardinalDir.W]
        }

        val exitCells  = topology.exitMap[BuildingId("b_test")] ?: emptyList()
        val exitCell   = exitCells.first { it.edgeId == backwardEdge.id }
        val destinations = topology.buildingEntrancesMap[BuildingId("b_far")] ?: emptyList()

        assertNotNull(
            topology.shortestPath(exitCell, destinations),
            "shortestPath from backward-edge exit cell must find a route to b_far",
        )
    }

    // ── T7 — exitMap ∩ entranceMap invariant holds with dead-end tiles present ─

    @Test
    fun exitMapAndEntranceMapAreDisjointWithDeadEndTiles() {
        // City.create() asserts this invariant internally via TopologyBuilder.
        // This test proves that City.create() does not throw and that the
        // disjointness holds explicitly.
        val topology = city.topology
        val allExitCells    = topology.exitMap.values.flatten().toSet()
        val allEntranceCells = topology.entranceMap.keys
        assertTrue(
            (allExitCells intersect allEntranceCells).isEmpty(),
            "exitMap and entranceMap cells must be disjoint when dead-end tiles are present",
        )
    }
}
