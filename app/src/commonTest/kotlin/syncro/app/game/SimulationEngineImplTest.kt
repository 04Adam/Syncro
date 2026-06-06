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
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.NoOpGameLogger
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
        repeat(5) { state = engine.tick(state) }
        // min(5 ticks, cap=3) → rolling window keeps the latest 3 samples.
        assertEquals(cap, state.performanceHistory.size)
        // Newest sample is stamped with the latest tick time.
        assertEquals(state.time, state.performanceHistory.last().time)
    }

    @Test
    fun tickAppendsSamplesInChronologicalOrder() = runTest {
        val engine = buildEngine(this)
        var state = initialSessionState(cityGenerator, config)
        repeat(4) { state = engine.tick(state) }
        val ticks = state.performanceHistory.map { it.time.tick }
        assertEquals(ticks.sorted(), ticks, "performance history must be in tick order, newest last")
        assertEquals(state.time.tick, state.performanceHistory.last().time.tick)
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun buildEngine(scope: TestScope): SimulationEngineImpl {
        val session = initialSessionState(cityGenerator, config)
        return SimulationEngineImpl(
            clock = RealGameClock(session.time, config),
            orchestrator = DayCycleOrchestrator(
                cityGenerator = cityGenerator,
                logger = NoOpGameLogger,
                scope = scope,
                config = config,
            ),
            movementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger),
            topology = session.city.topology,
            random = Random(0),
            departureScheduler = VehicleDepartureScheduler(
                destinationSelector = VehicleDestinationSelector(NoOpGameLogger, Random(0)),
                logger = NoOpGameLogger,
                random = Random(0),
            ),
            splitProvider = SplitProviderImpl(),
            phaseScheduler = PhaseSchedulerImpl(config),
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
                ),
            )
        }
    }
}
