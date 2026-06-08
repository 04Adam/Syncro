package syncro.domain.traffic

import syncro.domain.city.BuildingId
import syncro.domain.city.CardinalDir
import syncro.domain.city.CellPos
import syncro.domain.city.City
import syncro.domain.city.EdgeId
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.IntersectionId
import syncro.domain.city.NodeId
import syncro.domain.city.TilePos
import syncro.domain.city.TopologyGraph
import kotlin.random.Random
import syncro.domain.city.VehicleId
import syncro.domain.events.TrafficEvent
import syncro.domain.greenway.Greenway
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.UpgradeInventory
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SplitProviderTest {

    private val provider: SplitProvider = SplitProviderImpl()
    private val config = BalanceConfig()
    private val city: City = HardCodedCityGenerator().generate(Random.Default)
    private val topology: TopologyGraph = city.topology

    // X-intersection at (12,6) in the hard-coded city — 4 arms, 12 paths, 4 phases.
    private val xIid = IntersectionId(TilePos(12, 6))
    private val xIntersection get() = topology.intersections.getValue(xIid)

    // Returns the approach edge (road-lane edge whose `to` is the input node for [arm]).
    private fun approachEdge(iid: IntersectionId, arm: CardinalDir): EdgeId {
        val inputNodeId = topology.intersections.getValue(iid).inputs.getValue(arm)
        return topology.edges.values
            .first { !it.isIntersectionPath && it.to == inputNodeId }
            .id
    }

    // Returns the internal path EdgeId for the given (from arm → to arm) at [iid].
    private fun internalPath(iid: IntersectionId, from: CardinalDir, to: CardinalDir): EdgeId {
        val intersection = topology.intersections.getValue(iid)
        val fromNode = intersection.inputs.getValue(from)
        val toNode = intersection.outputs.getValue(to)
        return topology.edges.values
            .first { it.isIntersectionPath && it.from == fromNode && it.to == toNode }
            .id
    }

    // Creates a stopped vehicle at the front of [edgeId] intending [intendedPath] next.
    private fun movingVehicle(id: String, edgeId: EdgeId, intendedPath: EdgeId, cell: Int = 0): Vehicle {
        val route = listOf(edgeId, intendedPath)
        return Vehicle(
            id = VehicleId(id),
            homeBuilding = BuildingId("home"),
            currentDestination = CellPos(edgeId, 0),
            state = VehicleState.Moving(
                position = CellPos(edgeId, cell),
                velocity = 0,
                stationaryTicks = 0,
                remainingRoute = route,
                wholeRoute = route,
                scheduledPerfectTravelTicks = 0,
            ),
        )
    }

    private fun compute(state: SessionState): Map<IntersectionId, SplitOutput> {
        val approachQueues = computeApproachQueues(topology, state.vehicles)
        return provider.compute(state, topology, approachQueues)
    }

    private fun sessionWith(
        vehicles: List<Vehicle> = emptyList(),
        tierOverrides: Map<IntersectionId, SignalTier> = emptyMap(),
        phaseStateOverrides: Map<IntersectionId, PhaseSchedulerState> = emptyMap(),
    ): SessionState {
        val intersections = topology.intersections
        val control = intersections.mapValues { (iid, _) ->
            IntersectionControl(
                signalTier = tierOverrides[iid] ?: SignalTier.ManualControl(),
                automations = emptySet(),
                cycleLength = config.defaultCycleLengthTicks,
            )
        }
        val signalOutput = intersections
            .filterValues { inter -> inter.phases.isNotEmpty() }
            .mapValues { (_, inter) ->
                SignalOutput(inter.phases[0], inter.phases.getOrNull(1), Int.MAX_VALUE)
            }
        val phaseState = intersections.mapValues { (iid, _) ->
            phaseStateOverrides[iid] ?: PhaseSchedulerState(0f)
        }
        return SessionState(
            city = city,
            vehicles = vehicles,
            greenways = emptyList<Greenway>(),
            activeEvents = emptyList<TrafficEvent>(),
            time = GameTime(1, 0, 8f, DayPhase.MORNING_RUSH),
            inventory = UpgradeInventory(0f, emptySet(), emptyMap(), emptySet()),
            performanceHistory = emptyList<PerformanceSnapshot>(),
            config = config,
            randomSeed = 0L,
            totalPenaltyTicks = 0,
            savedAt = 0L,
            intersectionControl = control,
            signalOutput = signalOutput,
            phaseSchedulerState = phaseState,
        )
    }

    // T-SP-001: Fair-share attribution — exclusive paths on W approach drive Phase W (index 1)
    @Test
    fun fairShareAttributionExclusivePathsDrivesPhaseW() {
        // W→E and W→N are both exclusive to Phase W (index 1).
        val wApproach = approachEdge(xIid, CardinalDir.W)
        val wToE = internalPath(xIid, CardinalDir.W, CardinalDir.E)
        val wToN = internalPath(xIid, CardinalDir.W, CardinalDir.N)

        val vehicles = (0 until 4).map { movingVehicle("we$it", wApproach, wToE) } +
                       (0 until 4).map { movingVehicle("wn$it", wApproach, wToN) }

        val state = sessionWith(vehicles, tierOverrides = mapOf(xIid to SignalTier.InductiveLoop))
        val (_, split, _) = compute(state).getValue(xIid)

        assertEquals(4, split.size, "X-intersection must have 4 split values")
        assertTrue(split[1] > split[0], "split[1] (Phase W) must be largest; W exclusive paths dominate")
        assertTrue(split[1] > split[2], "split[1] must be larger than split[2]")
        assertTrue(split[1] > split[3], "split[1] must be larger than split[3]")
    }

    // T-SP-002: Fair-share attribution — N→W (shared Phase N=0 and Phase W=1) + N→S (exclusive Phase N=0)
    @Test
    fun fairShareAttributionSharedPathDistributesEqually() {
        // N→W is shared between Phase N (index 0) and Phase W (index 1): contributes 0.5 to each.
        // N→S is exclusive to Phase N (index 0): contributes 1.0 to phase 0.
        // Total: phaseDemand[0] = 1.5, phaseDemand[1] = 0.5 → split[0] > split[1].
        val nApproach = approachEdge(xIid, CardinalDir.N)
        val nToW = internalPath(xIid, CardinalDir.N, CardinalDir.W)
        val nToS = internalPath(xIid, CardinalDir.N, CardinalDir.S)

        val vehicles = listOf(
            movingVehicle("nw", nApproach, nToW),
            movingVehicle("ns", nApproach, nToS),
        )

        val state = sessionWith(vehicles, tierOverrides = mapOf(xIid to SignalTier.InductiveLoop))
        val (_, split, _) = compute(state).getValue(xIid)

        assertEquals(0f, split[2], absoluteTolerance = 1e-5f, "No S demand → split[2] must be 0")
        assertEquals(0f, split[3], absoluteTolerance = 1e-5f, "No E demand → split[3] must be 0")
        assertTrue(split[0] > split[1], "N→S exclusive to Phase N makes split[0] > split[1]")
        assertTrue(split[1] > 0f, "N→W shared path must give Phase W a non-zero share")
    }

    // T-SP-003: All-zero demand → equal split
    @Test
    fun allZeroDemandProducesEqualSplit() {
        val state = sessionWith(
            vehicles = emptyList(),
            tierOverrides = mapOf(xIid to SignalTier.InductiveLoop),
        )
        val (_, split, _) = compute(state).getValue(xIid)

        val expected = 1f / xIntersection.phases.size
        for (s in split) {
            assertEquals(expected, s, absoluteTolerance = 1e-5f, "Equal split expected with no demand")
        }
    }

    // T-SP-004: Split always sums to 1.0 for all tiers and vehicle distributions
    @Test
    fun splitAlwaysSumsToOne() {
        val wApproach = approachEdge(xIid, CardinalDir.W)
        val wToE = internalPath(xIid, CardinalDir.W, CardinalDir.E)
        val vehicles = (0 until 3).map { movingVehicle("v$it", wApproach, wToE) }

        val tiers = listOf(
            SignalTier.ManualControl(1),
            SignalTier.FixedTime(listOf(0.4f, 0.3f, 0.2f, 0.1f)),
            SignalTier.InductiveLoop,
            SignalTier.TrafficCamera,
        )
        for (tier in tiers) {
            val state = sessionWith(vehicles, tierOverrides = mapOf(xIid to tier))
            val (_, split, _) = compute(state).getValue(xIid)
            assertEquals(
                1f, split.sum(), absoluteTolerance = 1e-5f,
                "split must sum to 1.0 for tier $tier; got ${split.sum()}",
            )
        }
    }

    // T-SP-005: FixedTime with playerSplit=[1,0,0,0] preserves zero-split phases
    @Test
    fun fixedTimeZeroSplitPhasesArePreserved() {
        val playerSplit = listOf(1f, 0f, 0f, 0f)
        val state = sessionWith(tierOverrides = mapOf(xIid to SignalTier.FixedTime(playerSplit)))
        val (_, split, _) = compute(state).getValue(xIid)

        assertEquals(listOf(1f, 0f, 0f, 0f), split, "FixedTime playerSplit must be returned as-is")
    }

    // T-SP-006: TrafficCamera caches demand; refreshes every trafficCameraUpdateIntervalTicks
    @Test
    fun trafficCameraRefreshesEveryUpdateInterval() {
        val nApproach = approachEdge(xIid, CardinalDir.N)
        val nToS = internalPath(xIid, CardinalDir.N, CardinalDir.S)  // exclusive to Phase N (index 0)
        val updateInterval = config.trafficCameraUpdateIntervalTicks

        // Tick 0: 3 vehicles on N approach intending N→S → demand for Phase N (index 0) is non-zero
        val vehiclesAtTick0 = (0 until 3).map { movingVehicle("n$it", nApproach, nToS) }
        val state0 = sessionWith(vehiclesAtTick0, tierOverrides = mapOf(xIid to SignalTier.TrafficCamera))
        val result0 = compute(state0)
        val (_, split0, camera0) = result0.getValue(xIid)

        assertTrue(split0[0] > 0f, "N→S vehicles must drive Phase N (index 0) split at tick 0")

        // Tick 1: 0 vehicles — but camera must still use cached demand from tick 0
        val state1 = state0.copy(
            vehicles = emptyList(),
            phaseSchedulerState = state0.phaseSchedulerState + (xIid to
                state0.phaseSchedulerState.getValue(xIid).copy(cameraState = camera0)),
        )
        val result1 = compute(state1)
        val (_, split1, camera1) = result1.getValue(xIid)

        assertEquals(split0, split1, "split must be unchanged at tick 1 (< updateInterval): cache must be used")
        assertEquals(1, camera1.ticksSinceUpdate, "ticksSinceUpdate must be 1 after one cache tick")

        // Advance to tick updateInterval: demand must be recomputed (0 vehicles → equal split)
        var cameraState = camera1
        var state = state1
        repeat(updateInterval - 1) {
            state = state.copy(
                phaseSchedulerState = state.phaseSchedulerState + (xIid to
                    state.phaseSchedulerState.getValue(xIid).copy(cameraState = cameraState)),
            )
            val r = compute(state)
            cameraState = r.getValue(xIid).cameraState
        }
        val finalSplit = compute(state.copy(
            phaseSchedulerState = state.phaseSchedulerState + (xIid to
                state.phaseSchedulerState.getValue(xIid).copy(cameraState = cameraState)),
        )).getValue(xIid).split

        val expected = 1f / xIntersection.phases.size
        for (s in finalSplit) {
            assertEquals(expected, s, absoluteTolerance = 1e-5f,
                "After updateInterval ticks with 0 vehicles, split must be equal (refreshed)")
        }
    }

    // T-SP-007: A gap > 1 cell between consecutive vehicles breaks the queue.
    @Test
    fun queueGapBreaksQueue() {
        val wApproach = approachEdge(xIid, CardinalDir.W)
        val wInputNode: NodeId = topology.intersections.getValue(xIid).inputs.getValue(CardinalDir.W)
        val wToE = internalPath(xIid, CardinalDir.W, CardinalDir.E)

        // Vehicles at cells 5, 3, 0 on the approach edge (cells used are arbitrary;
        // computeApproachQueues does not validate bounds against edge.cellCount).
        // A→B gap: cell 5 - cell 3 = 2 ≤ 2 (1 empty cell) → B included.
        // B→C gap: cell 3 - cell 0 = 3 > 2 (2 empty cells) → queue breaks; C excluded.
        fun vehicleAtCell(id: String, cell: Int) = movingVehicle(id, wApproach, wToE, cell)
        val vehicles = listOf(
            vehicleAtCell("a", 5),
            vehicleAtCell("b", 3),
            vehicleAtCell("c", 0),
        )

        val approachQueues = computeApproachQueues(topology, vehicles)
        val queue = approachQueues[wInputNode].orEmpty()

        assertEquals(2, queue.size, "Only vehicles A and B are in the queue; C is past the gap limit")
        assertEquals(VehicleId("a"), queue[0].vehicle.id)
        assertEquals(VehicleId("b"), queue[1].vehicle.id)
    }

    // T-SP-008: A vehicle with velocity > 1 breaks the queue at that point.
    @Test
    fun queueVelocityBreaksQueue() {
        val wApproach = approachEdge(xIid, CardinalDir.W)
        val wInputNode: NodeId = topology.intersections.getValue(xIid).inputs.getValue(CardinalDir.W)
        val wToE = internalPath(xIid, CardinalDir.W, CardinalDir.E)

        val route = listOf(wApproach, wToE)
        fun vehicleWithVelocity(id: String, cell: Int, velocity: Int) = Vehicle(
            id = VehicleId(id),
            homeBuilding = BuildingId("home"),
            currentDestination = CellPos(wApproach, 0),
            state = VehicleState.Moving(
                position = CellPos(wApproach, cell),
                velocity = velocity,
                stationaryTicks = 0,
                remainingRoute = route,
                wholeRoute = route,
                scheduledPerfectTravelTicks = 0,
            ),
        )

        // Vehicle A at cell 4, velocity=0 (stopped at front of queue).
        // Vehicle B at cell 2, velocity=2 (freely moving) → queue breaks at B; C excluded too.
        // Vehicle C at cell 0, velocity=0.
        val vehicles = listOf(
            vehicleWithVelocity("a", 4, 0),
            vehicleWithVelocity("b", 2, 2),
            vehicleWithVelocity("c", 0, 0),
        )

        val approachQueues = computeApproachQueues(topology, vehicles)
        val queue = approachQueues[wInputNode].orEmpty()

        assertEquals(1, queue.size, "Only vehicle A is in the queue; B's velocity > 1 breaks the queue")
        assertEquals(VehicleId("a"), queue[0].vehicle.id)
    }
}
