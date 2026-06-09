package syncro.app.game

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import syncro.domain.city.BuildingId
import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.TopologyGraph
import syncro.domain.city.VehicleId
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.NoOpGameLogger
import syncro.domain.simulation.TickResult
import syncro.domain.simulation.TripArrival
import syncro.domain.simulation.VehicleMovementEngine
import syncro.domain.simulation.VehicleMovementEngineImpl
import syncro.domain.traffic.PhaseSchedulerImpl
import syncro.domain.traffic.SplitProviderImpl
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleDepartureScheduler
import syncro.domain.vehicle.VehicleDestinationSelector
import syncro.domain.vehicle.VehicleState

class SimulationEngineImplTest {

    private val config = BalanceConfig()
    private val cityGenerator = HardCodedCityGenerator()

    // ── T022: isGridlocked() threshold (FR-014) ───────────────────────────────

    @Test
    fun isGridlockedReturnsTrueWhenSixtyPercentOfVehiclesExceedThreshold() = runTest {
        val engine = buildEngine(this)
        // 6 of 10 vehicles at threshold → 60% ≥ gridlockCityThresholdPercent (0.6f) → true
        val vehicles = vehiclesWithStationaryTicks(10) { idx ->
            if (idx < 6) config.gridlockVehicleThresholdTicks else config.gridlockVehicleThresholdTicks - 1
        }
        val state = initialSessionState(cityGenerator, config).copy(vehicles = vehicles)
        assertTrue(engine.isGridlocked(state, config))
    }

    @Test
    fun isGridlockedReturnsFalseWhenBelowSixtyPercent() = runTest {
        val engine = buildEngine(this)
        // 5 of 10 vehicles at threshold → 50% < gridlockCityThresholdPercent (0.6f) → false
        val vehicles = vehiclesWithStationaryTicks(10) { idx ->
            if (idx < 5) config.gridlockVehicleThresholdTicks else config.gridlockVehicleThresholdTicks - 1
        }
        val state = initialSessionState(cityGenerator, config).copy(vehicles = vehicles)
        assertFalse(engine.isGridlocked(state, config))
    }

    @Test
    fun isGridlockedReturnsFalseWhenNoActiveVehicles() = runTest {
        val engine = buildEngine(this)
        val state = initialSessionState(cityGenerator, config)
        assertFalse(engine.isGridlocked(state, config))
    }

    // ── Metrics writer: bounded performance history ───────────────────────────

    @Test
    fun tickAppendsPerformanceHistoryCappedToWindow() = runTest {
        val cap = 3
        val engine = buildEngine(this)
        var state = initialSessionState(cityGenerator, config.copy(performanceHistorySize = cap))
        assertEquals(0, state.performanceHistory.size)
        repeat(5) { state = engine.tick(state).state }
        // min(5 ticks, cap=3) → rolling window keeps the latest 3 samples.
        assertEquals(cap, state.performanceHistory.size)
        // Newest sample is stamped with the latest tick time.
        assertEquals(state.time, state.performanceHistory.last().time)
    }

    @Test
    fun tickAppendsSamplesInChronologicalOrder() = runTest {
        val engine = buildEngine(this)
        var state = initialSessionState(cityGenerator, config)
        repeat(4) { state = engine.tick(state).state }
        val ticks = state.performanceHistory.map { it.time.tick }
        assertEquals(ticks.sorted(), ticks, "performance history must be in tick order, newest last")
        assertEquals(state.time.tick, state.performanceHistory.last().time.tick)
    }

    // ── NIGHT phase: no departures scheduled ────────────────────────────────

    @Test
    fun `no vehicle departs during NIGHT phase`() = runTest {
        val nightStart = GameTime(day = 1, tick = 2, hourOfDay = 2f, phase = DayPhase.NIGHT)
        val engine = buildEngine(this, clockStart = nightStart)
        val base = initialSessionState(cityGenerator, config)
        val edgeId = base.city.topology.edges.keys.first()
        val buildingId = base.city.buildings.keys.first()
        val parkedVehicle = Vehicle(
            id = VehicleId("parked"),
            homeBuilding = buildingId,
            currentDestination = CellPos(edgeId, 0),
            state = VehicleState.Parked(buildingId, 0),
        )
        val nightSession = base.copy(
            time = nightStart,
            vehicles = listOf(parkedVehicle),
        )
        val result = engine.tick(nightSession).state
        assertTrue(
            result.vehicles.none { it.state is VehicleState.Moving },
            "No vehicle should depart during NIGHT phase",
        )
    }

    // ── TickResult: arrivals pass through from the movement engine ────────────

    @Test
    fun tickResultCarriesArrivalsFromMovementEngine() = runTest {
        val arrival = TripArrival(
            vehicleId = VehicleId("v1"),
            buildingId = BuildingId("dst"),
            reward = 12f,
            perfectTravelTicks = 5,
            elapsedTicks = 5,
        )
        val engine = buildEngine(this, movementEngine = FakeMovementEngine(listOf(arrival)))
        val state = initialSessionState(cityGenerator, config)

        val result = engine.tick(state)

        assertEquals(listOf(arrival), result.arrivals, "SimulationEngine must pass movement-engine arrivals through")
    }

    private class FakeMovementEngine(private val arrivals: List<TripArrival>) : VehicleMovementEngine {
        override fun tick(state: SessionState, topology: TopologyGraph, random: Random): TickResult =
            TickResult(state, arrivals)
    }

    // ── §6: end-of-day force-park penalty ─────────────────────────────────────

    // T-ECO-06: forceParkPenalty = 5f; 3 vehicles force-parked at midnight; wallet was 8f.
    // The wallet floor is 0, so the 15f penalty is clamped to the 8f available.
    @Test
    fun forceParkPenaltyClampsAtWalletFloorAndEmitsEvent() = runTest {
        val cfg = config.copy(forceParkPenalty = 5f)
        val logger = CapLog()
        val state = nearMidnightSession(cfg, movingVehicleCount = 3, currency = 8f)
        val engine = buildEngine(this, cfg, logger, clockStart = state.time)

        val result = engine.tick(state).state

        assertEquals(0f, result.inventory.currency, "wallet floors at 0")
        val event = logger.events.filterIsInstance<GameLogEvent.ForceParkPenaltyApplied>().single()
        assertEquals(3, event.vehicleCount)
        assertEquals(15f, event.totalPenalty)
        assertEquals(8f, event.actualDeducted)
        assertEquals(0f, event.newTotal)
    }

    // T-ECO-07: forceParkPenalty = 0f → no event emitted, wallet unchanged.
    @Test
    fun forceParkPenaltyZeroEmitsNoEvent() = runTest {
        val cfg = config.copy(forceParkPenalty = 0f)
        val logger = CapLog()
        val state = nearMidnightSession(cfg, movingVehicleCount = 3, currency = 8f)
        val engine = buildEngine(this, cfg, logger, clockStart = state.time)

        val result = engine.tick(state).state

        assertEquals(8f, result.inventory.currency, "wallet unchanged at zero penalty")
        assertTrue(
            logger.events.none { it is GameLogEvent.ForceParkPenaltyApplied },
            "no ForceParkPenaltyApplied event at forceParkPenalty = 0f",
        )
    }

    /**
     * Session positioned one tick before the day wrap (tick = ticksPerInGameDay − 1). The next
     * clock tick wraps to hour 0 (NIGHT), triggering the orchestrator's midnight force-park of all
     * Moving vehicles.
     */
    private fun nearMidnightSession(
        cfg: BalanceConfig,
        movingVehicleCount: Int,
        currency: Float,
    ): SessionState {
        val base = initialSessionState(cityGenerator, cfg)
        val edgeId = base.city.topology.edges.keys.first()
        val moving = (0 until movingVehicleCount).map { idx ->
            Vehicle(
                id = VehicleId("mv$idx"),
                homeBuilding = BuildingId("home"),
                currentDestination = CellPos(edgeId, 0),
                state = VehicleState.Moving(
                    position = CellPos(edgeId, idx),
                    velocity = 1,
                    stationaryTicks = 0,
                    remainingRoute = listOf(edgeId),
                    wholeRoute = listOf(edgeId),
                    scheduledPerfectTravelTicks = 0,
                ),
            )
        }
        val lastTick = cfg.ticksPerInGameDay - 1
        return base.copy(
            time = GameTime(
                day = 1,
                tick = lastTick,
                hourOfDay = lastTick.toFloat() / cfg.ticksPerInGameDay * 24f,
                phase = DayPhase.LATE_EVENING,
            ),
            vehicles = moving,
            inventory = base.inventory.copy(currency = currency),
        )
    }

    private class CapLog : GameLogger {
        val events = mutableListOf<GameLogEvent>()
        override fun log(event: GameLogEvent) { events.add(event) }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun buildEngine(
        scope: TestScope,
        cfg: BalanceConfig = config,
        logger: GameLogger = NoOpGameLogger,
        clockStart: GameTime? = null,
        movementEngine: VehicleMovementEngine = VehicleMovementEngineImpl(cfg),
    ): SimulationEngineImpl {
        val session = initialSessionState(cityGenerator, cfg)
        return SimulationEngineImpl(
            clock = RealGameClock(clockStart ?: session.time, cfg),
            orchestrator = DayCycleOrchestrator(
                cityGenerator = cityGenerator,
                logger = NoOpGameLogger,
                scope = scope,
                config = cfg,
                cityGenRandom = Random(0),
                orchestratorRandom = Random(0),
                initialCity = session.city,
            ),
            movementEngine = movementEngine,
            topology = session.city.topology,
            random = Random(0),
            departureScheduler = VehicleDepartureScheduler(
                destinationSelector = VehicleDestinationSelector(NoOpGameLogger, Random(0)),
                logger = NoOpGameLogger,
                random = Random(0),
                config = cfg,
            ),
            splitProvider = SplitProviderImpl(),
            phaseScheduler = PhaseSchedulerImpl(cfg),
            logger = logger,
        )
    }

    private fun vehiclesWithStationaryTicks(count: Int, stationaryFn: (Int) -> Int): List<Vehicle> {
        val edgeId = EdgeId("gridlock_test_edge")
        val route = listOf(edgeId)
        return (0 until count).map { idx ->
            Vehicle(
                id = VehicleId("v$idx"),
                homeBuilding = BuildingId("home"),
                currentDestination = CellPos(edgeId, idx),
                state = VehicleState.Moving(
                    position = CellPos(edgeId, idx),
                    velocity = 0,
                    stationaryTicks = stationaryFn(idx),
                    remainingRoute = route,
                    wholeRoute = route,
                    scheduledPerfectTravelTicks = 0,
                ),
            )
        }
    }
}
