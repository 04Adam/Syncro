package syncro.domain.traffic

import syncro.domain.city.BuildingId
import syncro.domain.city.CardinalDir
import syncro.domain.city.CellPos
import syncro.domain.city.City
import syncro.domain.city.EdgeId
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.IntersectionId
import syncro.domain.city.TilePos
import syncro.domain.city.TopologyGraph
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
    private val city: City = HardCodedCityGenerator().generate()
    private val topology: TopologyGraph = city.topology

    // X-intersection at (12,6) in the hard-coded city — 4 arms, 12 paths, 4 phases.
    private val xIid = IntersectionId(TilePos(12, 6))
    private val xIntersection get() = topology.intersections.getValue(xIid)

    // Returns the first road-lane edge whose destination is the intersection's input node for [arm].
    private fun approachEdge(iid: IntersectionId, arm: CardinalDir): EdgeId {
        val intersection = topology.intersections.getValue(iid)
        val inputNodeId = intersection.inputs.getValue(arm)
        return topology.edges.values
            .first { !it.isIntersectionPath && it.to == inputNodeId }
            .id
    }

    private fun movingVehicle(id: String, edgeId: EdgeId): Vehicle {
        val route = listOf(edgeId)
        return Vehicle(
            id = VehicleId(id),
            homeBuilding = BuildingId("home"),
            currentDestination = CellPos(edgeId, 0),
            state = VehicleState.Moving(
                position = CellPos(edgeId, 0),
                velocity = 0,
                stationaryTicks = 0,
                remainingRoute = route,
                wholeRoute = route,
            ),
        )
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
        val signalOutput = intersections.mapValues { (_, inter) ->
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
            isPaused = false,
            randomSeed = 0L,
            totalPenaltyTicks = 0,
            savedAt = 0L,
            intersectionControl = control,
            signalOutput = signalOutput,
            phaseSchedulerState = phaseState,
        )
    }

    // T-SP-001: Fair-share attribution — exclusive paths on W/E approaches drive phase 0
    @Test
    fun fairShareAttributionExclusivePathsDrivesPhase0() {
        // W→E and E→W are exclusive to phase 0. Placing vehicles on W and E approaches
        // means phase 0 receives the largest share.
        val wApproach = approachEdge(xIid, CardinalDir.W)
        val eApproach = approachEdge(xIid, CardinalDir.E)
        val vehicles = (0 until 4).map { movingVehicle("w$it", wApproach) } +
                       (0 until 4).map { movingVehicle("e$it", eApproach) }

        val state = sessionWith(vehicles, tierOverrides = mapOf(xIid to SignalTier.InductiveLoop))
        val result = provider.compute(state, topology)
        val (_, split, _) = result.getValue(xIid)

        assertEquals(4, split.size, "X-intersection must have 4 split values")
        assertTrue(split[0] > split[1], "split[0] must be largest; W/E exclusive paths dominate phase 0")
        assertTrue(split[0] > split[2], "split[0] must be larger than split[2]")
        assertTrue(split[0] > split[3], "split[0] must be larger than split[3]")
    }

    // T-SP-002: Fair-share attribution — N→W (shared between phases 1 and 2) distributes equally
    @Test
    fun fairShareAttributionSharedPathDistributesEqually() {
        // Only N approach has vehicles. N→W is in phases 1 and 2 (equal share to both).
        // N→S is only in phase 1, N→E only in phase 3.
        // So phaseDemand[1] > phaseDemand[2] (N→S adds extra to phase 1),
        // but both phases 1 and 2 receive N→W's contribution equally.
        val nApproach = approachEdge(xIid, CardinalDir.N)
        val vehicles = (0 until 2).map { movingVehicle("n$it", nApproach) }

        val state = sessionWith(vehicles, tierOverrides = mapOf(xIid to SignalTier.InductiveLoop))
        val result = provider.compute(state, topology)
        val (_, split, _) = result.getValue(xIid)

        // phase 0 gets nothing (no W or E demand)
        assertEquals(0f, split[0], absoluteTolerance = 1e-5f, "No W/E demand → split[0] must be 0")
        // phase 2 only receives N→W's half-share; phase 1 receives N→W half-share + N→S full-share
        assertTrue(split[1] > split[2], "phase 1 gets more than phase 2 (N→S exclusive to phase 1)")
        // Both phases 1 and 2 receive a non-zero share from N→W
        assertTrue(split[2] > 0f, "N→W shared path must give phase 2 a non-zero share")
    }

    // T-SP-003: All-zero demand → equal split
    @Test
    fun allZeroDemandProducesEqualSplit() {
        val state = sessionWith(
            vehicles = emptyList(),
            tierOverrides = mapOf(xIid to SignalTier.InductiveLoop),
        )
        val result = provider.compute(state, topology)
        val (_, split, _) = result.getValue(xIid)

        val expected = 1f / xIntersection.phases.size
        for (s in split) {
            assertEquals(expected, s, absoluteTolerance = 1e-5f, "Equal split expected with no demand")
        }
    }

    // T-SP-004: Split always sums to 1.0 for all tiers and vehicle distributions
    @Test
    fun splitAlwaysSumsToOne() {
        val wApproach = approachEdge(xIid, CardinalDir.W)
        val vehicles = (0 until 3).map { movingVehicle("v$it", wApproach) }

        val tiers = listOf(
            SignalTier.ManualControl(1),
            SignalTier.FixedTime(listOf(0.4f, 0.3f, 0.2f, 0.1f)),
            SignalTier.InductiveLoop,
            SignalTier.TrafficCamera,
        )
        for (tier in tiers) {
            val state = sessionWith(vehicles, tierOverrides = mapOf(xIid to tier))
            val result = provider.compute(state, topology)
            val (_, split, _) = result.getValue(xIid)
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
        val result = provider.compute(state, topology)
        val (_, split, _) = result.getValue(xIid)

        assertEquals(listOf(1f, 0f, 0f, 0f), split, "FixedTime playerSplit must be returned as-is")
    }

    // T-SP-006: TrafficCamera caches demand; refreshes every trafficCameraUpdateIntervalTicks
    @Test
    fun trafficCameraRefreshesEveryUpdateInterval() {
        val nApproach = approachEdge(xIid, CardinalDir.N)
        val updateInterval = config.trafficCameraUpdateIntervalTicks  // 5

        // Tick 0: 3 vehicles on N approach → demand computed
        val vehiclesAtTick0 = (0 until 3).map { movingVehicle("n$it", nApproach) }
        val state0 = sessionWith(vehiclesAtTick0, tierOverrides = mapOf(xIid to SignalTier.TrafficCamera))
        val result0 = provider.compute(state0, topology)
        val (_, split0, camera0) = result0.getValue(xIid)

        // Phases driven by N demand must be non-zero
        assertTrue(split0[1] > 0f || split0[2] > 0f || split0[3] > 0f,
            "N-approach vehicles must influence split at tick 0")

        // Tick 1: 0 vehicles — but camera should still use cached demand from tick 0
        val state1 = state0.copy(
            vehicles = emptyList(),
            phaseSchedulerState = state0.phaseSchedulerState + (xIid to
                state0.phaseSchedulerState.getValue(xIid).copy(cameraState = camera0)),
        )
        val result1 = provider.compute(state1, topology)
        val (_, split1, camera1) = result1.getValue(xIid)

        assertEquals(split0, split1, "split must be unchanged at tick 1 (< updateInterval): cache must be used")
        assertEquals(1, camera1.ticksSinceUpdate, "ticksSinceUpdate must be 1 after one cache tick")

        // Advance to tick updateInterval: demand should be recomputed (0 vehicles → equal split)
        var cameraState = camera1
        var state = state1
        repeat(updateInterval - 1) {
            state = state.copy(
                phaseSchedulerState = state.phaseSchedulerState + (xIid to
                    state.phaseSchedulerState.getValue(xIid).copy(cameraState = cameraState)),
            )
            val r = provider.compute(state, topology)
            cameraState = r.getValue(xIid).third
        }
        val finalSplit = provider.compute(state.copy(
            phaseSchedulerState = state.phaseSchedulerState + (xIid to
                state.phaseSchedulerState.getValue(xIid).copy(cameraState = cameraState)),
        ), topology).getValue(xIid).second

        val expected = 1f / xIntersection.phases.size
        for (s in finalSplit) {
            assertEquals(expected, s, absoluteTolerance = 1e-5f,
                "After updateInterval ticks with 0 vehicles, split must be equal (refreshed)")
        }
    }
}
