package syncro.domain.vehicle

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.BuildingType
import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId
import syncro.domain.city.NodeId
import syncro.domain.city.TilePos
import syncro.domain.city.TileType
import syncro.domain.city.TopologyEdge
import syncro.domain.city.TopologyGraph
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.DepartureAbortReason
import syncro.domain.simulation.DepartureParameters
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GaussianSpatialMap
import syncro.domain.simulation.NoOpGameLogger

class VehicleDepartureSchedulerTest {

    // ── IDs ──────────────────────────────────────────────────────────────────

    private val srcId  = BuildingId("src")
    private val dstId  = BuildingId("dst")
    private val vid    = VehicleId("v1")

    // ── Topology: minimal two-edge graph that yields a valid shortestPath ────
    //  nodeA ──exitEdge──> nodeB ──destEdge──> nodeC
    //  exit cell = CellPos(exitEdgeId, 0), dest cell = CellPos(destEdgeId, 0)

    private val nodeA      = NodeId("A")
    private val nodeB      = NodeId("B")
    private val nodeC      = NodeId("C")
    private val exitEdgeId = EdgeId("exit")
    private val destEdgeId = EdgeId("dest")
    private val exitCell   = CellPos(exitEdgeId, 0)
    private val destCell   = CellPos(destEdgeId, 0)
    private val dummyCell  = CellPos(EdgeId("dummy"), 0)

    private val exitEdge = TopologyEdge(exitEdgeId, nodeA, nodeB, cellCount = 3, isIntersectionPath = false)
    private val destEdge = TopologyEdge(destEdgeId, nodeB, nodeC, cellCount = 3, isIntersectionPath = false)

    // Topology with a reachable path from exitCell to destCell
    private val validTopology = TopologyGraph(
        nodes = emptyMap(),
        edges = mapOf(exitEdgeId to exitEdge, destEdgeId to destEdge),
        intersections = emptyMap(),
        exitMap = mapOf(srcId to listOf(exitCell)),
        buildingEntrancesMap = mapOf(dstId to listOf(destCell)),
    )

    // ── Buildings ────────────────────────────────────────────────────────────

    private val srcBuilding = Building(srcId, BuildingType.Office,      emptyList(), setOf(TilePos(0, 0)))
    private val dstBuilding = Building(dstId, BuildingType.Residential, emptyList(), setOf(TilePos(1, 0)))
    private val buildings   = mapOf(srcId to srcBuilding, dstId to dstBuilding)

    // ── Parked vehicles ──────────────────────────────────────────────────────

    private val parked = mapOf(srcId to listOf(Vehicle(vid, srcId, dummyCell, VehicleState.Parked(srcId, 0))))

    // ── Gaussian / weights ───────────────────────────────────────────────────

    private val tiles       = mapOf(TilePos(0, 0) to TileType.StraightH, TilePos(1, 0) to TileType.StraightH)
    private val gaussianMap = GaussianSpatialMap.compute(tiles, BalanceConfig())
    private val config      = BalanceConfig()
    private val rushWeights = config.typeWeightsByPhase.getValue(DayPhase.MORNING_RUSH)

    // ── Helper: build a scheduler with capturing logger ──────────────────────

    private fun scheduler(logger: GameLogger = NoOpGameLogger, seed: Long = 0L) =
        VehicleDepartureScheduler(
            destinationSelector = VehicleDestinationSelector(logger, Random(seed)),
            logger = logger,
            random = Random(seed),
            config = config,
        )

    // ────────────────────────────────────────────────────────────────────────
    // 1. Emission rate: fraction of ticks producing a decision ≈ p
    // ────────────────────────────────────────────────────────────────────────

    @Test
    fun `emission fraction approximates departureProbabilityPerBuilding over many ticks`() {
        val p    = 0.25f
        val runs = 400
        val sched = scheduler(seed = 42L)
        val params = DepartureParameters(p)

        val decisions = (1..runs).sumOf { _ ->
            sched.schedule(
                dayPhase = DayPhase.MORNING_RUSH,
                departureParams = params,
                buildings = buildings,
                parkedVehiclesByBuilding = parked,
                topology = validTopology,
                typeWeights = rushWeights,
                gaussianMap = gaussianMap,
                occupiedCells = emptySet(),
            ).size
        }

        // Expected: p × runs = 100; 3σ ≈ 8.7 → safe range [50, 150]
        assertTrue(decisions in 50..150,
            "Expected ~${(p * runs).toInt()} decisions over $runs ticks, got $decisions")
    }

    // ────────────────────────────────────────────────────────────────────────
    // 2. Abort: EXITS_OCCUPIED — route exists but all routable exit cells are occupied
    // ────────────────────────────────────────────────────────────────────────

    @Test
    fun `DepartureAborted EXITS_OCCUPIED when all routable exit cells are occupied`() {
        val logger = CapLog()
        val sched  = VehicleDepartureScheduler(
            destinationSelector = VehicleDestinationSelector(logger, Random(0)),
            logger = logger,
            random = Random(0),  // seed 0: first nextFloat() < 1.0 → trial fires
            config = config,
        )
        val decisions = sched.schedule(
            dayPhase = DayPhase.MORNING_RUSH,
            departureParams = DepartureParameters(1.0f),   // always fires
            buildings = buildings,
            parkedVehiclesByBuilding = parked,
            topology = validTopology,
            typeWeights = rushWeights,
            gaussianMap = gaussianMap,
            occupiedCells = setOf(exitCell),               // exit cell occupied
        )

        assertTrue(decisions.isEmpty(), "No decisions should be produced")
        assertTrue(
            logger.events.any { it is GameLogEvent.DepartureAborted && it.reason == DepartureAbortReason.EXITS_OCCUPIED },
            "Expected DepartureAborted(EXITS_OCCUPIED) to be logged",
        )
    }

    // ────────────────────────────────────────────────────────────────────────
    // 3. Abort: NO_DESTINATION — selector returns null (zero-weight typeWeights)
    // ────────────────────────────────────────────────────────────────────────

    @Test
    fun `DepartureAborted NO_DESTINATION when selector returns null`() {
        val logger = CapLog()
        val sched  = VehicleDepartureScheduler(
            destinationSelector = VehicleDestinationSelector(logger, Random(0)),
            logger = logger,
            random = Random(0),
            config = config,
        )
        // Empty type-weights → every weight = 0f → selector returns null
        val decisions = sched.schedule(
            dayPhase = DayPhase.MORNING_RUSH,
            departureParams = DepartureParameters(1.0f),
            buildings = buildings,
            parkedVehiclesByBuilding = parked,
            topology = validTopology,
            typeWeights = emptyMap(),
            gaussianMap = gaussianMap,
            occupiedCells = emptySet(),
        )

        assertTrue(decisions.isEmpty(), "No decisions should be produced")
        assertTrue(
            logger.events.any { it is GameLogEvent.DepartureAborted && it.reason == DepartureAbortReason.NO_DESTINATION },
            "Expected DepartureAborted(NO_DESTINATION) to be logged",
        )
    }

    // ────────────────────────────────────────────────────────────────────────
    // 4. Abort: NO_ROUTE — topology has no edges for the exit cell
    // ────────────────────────────────────────────────────────────────────────

    @Test
    fun `DepartureAborted NO_ROUTE when shortestPath returns null`() {
        // Topology: exit cell is listed but its edge is not in the edges map
        // → shortestPath returns null immediately (fromEdge not found)
        val noRouteTopology = TopologyGraph(
            nodes = emptyMap(),
            edges = emptyMap(),                                  // no edges → shortestPath = null
            intersections = emptyMap(),
            exitMap = mapOf(srcId to listOf(exitCell)),
            buildingEntrancesMap = mapOf(dstId to listOf(destCell)),
        )

        val logger = CapLog()
        val sched  = VehicleDepartureScheduler(
            destinationSelector = VehicleDestinationSelector(logger, Random(0)),
            logger = logger,
            random = Random(0),
            config = config,
        )
        val decisions = sched.schedule(
            dayPhase = DayPhase.MORNING_RUSH,
            departureParams = DepartureParameters(1.0f),
            buildings = buildings,
            parkedVehiclesByBuilding = parked,
            topology = noRouteTopology,
            typeWeights = rushWeights,
            gaussianMap = gaussianMap,
            occupiedCells = emptySet(),
        )

        assertTrue(decisions.isEmpty(), "No decisions should be produced")
        assertTrue(
            logger.events.any { it is GameLogEvent.DepartureAborted && it.reason == DepartureAbortReason.NO_ROUTE },
            "Expected DepartureAborted(NO_ROUTE) to be logged",
        )
    }

    // ────────────────────────────────────────────────────────────────────────
    // 5. LATE_EVENING (p = 0.0) → zero decisions
    // ────────────────────────────────────────────────────────────────────────

    @Test
    fun `LATE_EVENING produces zero decisions regardless of city state`() {
        val logger = CapLog()
        val sched  = scheduler(logger, seed = 42L)
        val lateParams = config.departureParamsByPhase.getValue(DayPhase.LATE_EVENING)

        assertEquals(0.0f, lateParams.departureProbabilityPerBuilding, "LATE_EVENING p must be 0.0")

        val decisions = sched.schedule(
            dayPhase = DayPhase.LATE_EVENING,
            departureParams = lateParams,
            buildings = buildings,
            parkedVehiclesByBuilding = parked,
            topology = validTopology,
            typeWeights = rushWeights,
            gaussianMap = gaussianMap,
            occupiedCells = emptySet(),
        )

        assertTrue(decisions.isEmpty(), "LATE_EVENING must produce zero decisions")
        assertFalse(
            logger.events.any { it is GameLogEvent.DepartureAborted || it is GameLogEvent.DeparturePlanned },
            "LATE_EVENING must log no departure events",
        )
    }

    // ────────────────────────────────────────────────────────────────────────
    // 6. Buildings absent from parkedVehiclesByBuilding produce no events at all
    // ────────────────────────────────────────────────────────────────────────

    @Test
    fun `buildings with zero parked vehicles produce no events and no decisions`() {
        val emptyBuilding = Building(srcId, BuildingType.Office, emptyList(), setOf(TilePos(0, 0)))
        val emptyBuildings = mapOf(srcId to emptyBuilding, dstId to dstBuilding)

        val logger = CapLog()
        val sched  = VehicleDepartureScheduler(
            destinationSelector = VehicleDestinationSelector(logger, Random(0)),
            logger = logger,
            random = Random(0),
            config = config,
        )
        val decisions = sched.schedule(
            dayPhase = DayPhase.MORNING_RUSH,
            departureParams = DepartureParameters(1.0f),   // would always fire if eligible
            buildings = emptyBuildings,
            parkedVehiclesByBuilding = emptyMap(),
            topology = validTopology,
            typeWeights = rushWeights,
            gaussianMap = gaussianMap,
            occupiedCells = emptySet(),
        )

        assertTrue(decisions.isEmpty(), "No decisions for empty building")
        assertTrue(logger.events.isEmpty(), "No events should be logged for skipped buildings")
    }
}

private class CapLog : GameLogger {
    val events = mutableListOf<GameLogEvent>()
    override fun log(event: GameLogEvent) { events.add(event) }
}
