package syncro.domain.simulation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId
import syncro.domain.city.NodeId
import syncro.domain.city.TopologyEdge
import syncro.domain.city.TopologyGraph

/**
 * Tests for [perfectTravelTime] (§2). The function consults only [TopologyGraph.edges], so the
 * fixtures populate just the edges map and leave nodes/intersections empty.
 */
class TravelTimeCalculatorTest {

    private val config = BalanceConfig(vMax = 5f)

    private fun graph(vararg edges: TopologyEdge): TopologyGraph =
        TopologyGraph(
            nodes = emptyMap(),
            edges = edges.associateBy { it.id },
            intersections = emptyMap(),
        )

    private fun edge(id: String, cellCount: Int, maxVelocity: Int = Int.MAX_VALUE): TopologyEdge =
        TopologyEdge(
            id = EdgeId(id),
            from = NodeId("${id}_from"),
            to = NodeId("${id}_to"),
            cellCount = cellCount,
            isIntersectionPath = false,
            maxVelocity = maxVelocity,
        )

    // T-PTT-01: straight 3-cell edge, (e,0) → (e,2), vMax=5.
    // tick 1: gap=2 → v=1 → (e,1); tick 2: gap=1 → v=1 → (e,2); next iteration position==to → 2.
    // (Returns 2 to match the §2 algorithm and the real engine's stored elapsedTicks at arrival.)
    @Test
    fun straightThreeCellEdge() {
        val e = edge("e", cellCount = 3)
        val topology = graph(e)
        assertEquals(2, topology.perfectTravelTime(CellPos(e.id, 0), CellPos(e.id, 2), listOf(e.id), config))
    }

    // T-PTT-02: multi-edge route, vMax larger than any single edge's cellCount → free acceleration.
    // Hand-traced NS (v=0 start, vMax=5): (e1,0)→(e1,1)→(e2,0)→(e2,2), arriving at tick 3.
    @Test
    fun multiEdgeRouteAcceleratesFreely() {
        val e1 = edge("e1", cellCount = 3)
        val e2 = edge("e2", cellCount = 3)
        val topology = graph(e1, e2)
        val result = topology.perfectTravelTime(CellPos(e1.id, 0), CellPos(e2.id, 2), listOf(e1.id, e2.id), config)
        assertEquals(3, result)
    }

    // T-PTT-03: a low-maxVelocity edge mid-route (roundabout-style) costs extra deceleration ticks.
    @Test
    fun lowMaxVelocityEdgeIncreasesTravelTime() {
        val from = CellPos(EdgeId("a"), 0)
        val a = edge("a", cellCount = 3)
        val c = edge("c", cellCount = 3)

        val slowMid = edge("b", cellCount = 3, maxVelocity = 1)
        val fastMid = edge("b", cellCount = 3, maxVelocity = Int.MAX_VALUE)

        val slowGraph = graph(a, slowMid, c)
        val fastGraph = graph(a, fastMid, c)
        val to = CellPos(c.id, 2)
        val path = listOf(a.id, slowMid.id, c.id)

        val slow = slowGraph.perfectTravelTime(from, to, path, config)
        val fast = fastGraph.perfectTravelTime(from, to, path, config)
        assertTrue(slow > fast, "low-maxVelocity route ($slow) must cost more than fast route ($fast)")
    }

    // T-PTT-04: from == to → 0.
    @Test
    fun sameCellReturnsZero() {
        val e = edge("e", cellCount = 3)
        val topology = graph(e)
        val cell = CellPos(e.id, 1)
        assertEquals(0, topology.perfectTravelTime(cell, cell, listOf(e.id), config))
    }

    // T-PTT-05: pure function — identical args yield identical results.
    @Test
    fun isPure() {
        val e1 = edge("e1", cellCount = 4)
        val e2 = edge("e2", cellCount = 4)
        val topology = graph(e1, e2)
        val from = CellPos(e1.id, 1)
        val to = CellPos(e2.id, 3)
        val path = listOf(e1.id, e2.id)
        assertEquals(
            topology.perfectTravelTime(from, to, path, config),
            topology.perfectTravelTime(from, to, path, config),
        )
    }
}
