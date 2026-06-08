package syncro.app.game

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.simulation.NoOpGameLogger
import syncro.domain.simulation.VehicleMovementEngineImpl
import syncro.domain.traffic.PhaseSchedulerImpl
import syncro.domain.traffic.SplitProviderImpl
import syncro.domain.vehicle.VehicleDepartureScheduler
import syncro.domain.vehicle.VehicleDestinationSelector

class RenderFrameTest {

    private val cityGenerator = HardCodedCityGenerator()
    private val initialSession = initialSessionState(cityGenerator)

    private fun engine(scope: CoroutineScope): SimulationEngineImpl {
        val config = initialSession.config
        return SimulationEngineImpl(
            clock = RealGameClock(initialSession.time, config),
            orchestrator = DayCycleOrchestrator(
                cityGenerator = cityGenerator,
                logger = NoOpGameLogger,
                scope = scope,
                config = config,
                cityGenRandom = Random(0),
                orchestratorRandom = Random(0),
                initialCity = initialSession.city,
            ),
            movementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger),
            topology = initialSession.city.topology,
            random = Random(0),
            departureScheduler = VehicleDepartureScheduler(
                destinationSelector = VehicleDestinationSelector(NoOpGameLogger, Random(0)),
                logger = NoOpGameLogger,
                random = Random(0),
                config = config,
            ),
            splitProvider = SplitProviderImpl(),
            phaseScheduler = PhaseSchedulerImpl(config),
            logger = NoOpGameLogger,
        )
    }

    @Test
    fun renderFrameInitialisedWithSentinel() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        val frame = vm.renderFrame.value
        // Snapshots are GameState — compare a GameState-visible field rather than the raw session.
        assertEquals(initialSession.time, frame.prevSnapshot.time)
        assertEquals(initialSession.time, frame.nextSnapshot.time)
        assertEquals(0L, frame.lastTickNs)
        assertEquals(1L, frame.tickIntervalNs)
        vm.close()
    }

    @Test
    fun onTickUpdatesPrevAndNextSnapshot() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        val session2 = initialSession.copy(time = initialSession.time.copy(tick = initialSession.time.tick + 1))
        vm.onTick(session2, tickNs = 1_000_000L, tickIntervalNs = 16_666_667L)
        val frame = vm.renderFrame.value
        assertEquals(initialSession.time, frame.prevSnapshot.time)
        assertEquals(session2.time, frame.nextSnapshot.time)
        vm.close()
    }

    @Test
    fun prevSnapshotEqualsPreviousNextSnapshot() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        val session2 = initialSession.copy(time = initialSession.time.copy(tick = initialSession.time.tick + 1))
        val session3 = initialSession.copy(time = initialSession.time.copy(tick = initialSession.time.tick + 2))
        vm.onTick(session2, tickNs = 1_000_000L, tickIntervalNs = 16_666_667L)
        vm.onTick(session3, tickNs = 2_000_000L, tickIntervalNs = 1_000_000L)
        val frame = vm.renderFrame.value
        assertEquals(session2.time, frame.prevSnapshot.time)
        assertEquals(session3.time, frame.nextSnapshot.time)
        vm.close()
    }

    @Test
    fun lastTickNsReflectsPassedTimestamp() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        vm.onTick(initialSession, tickNs = 42_000_000L, tickIntervalNs = 16_666_667L)
        assertEquals(42_000_000L, vm.renderFrame.value.lastTickNs)
        vm.close()
    }

    @Test
    fun tickIntervalNsStoredDynamically() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        vm.onTick(initialSession, tickNs = 100L, tickIntervalNs = 55_000_000L)
        assertEquals(55_000_000L, vm.renderFrame.value.tickIntervalNs)
        vm.close()
    }

    @Test
    fun alphaStaysInRangeForBoundaryInputs() {
        val lastTickNs = 1_000_000_000L
        val tickIntervalNs = 16_666_667L

        fun alpha(frameNs: Long): Double =
            ((frameNs - lastTickNs).toDouble() / tickIntervalNs.toDouble()).coerceIn(0.0, 1.0)

        // At the tick boundary → α = 0
        assertEquals(0.0, alpha(lastTickNs))

        // One full interval later → α = 1
        assertEquals(1.0, alpha(lastTickNs + tickIntervalNs))

        // Before the tick (e.g. frame arrived slightly early) → clamped to 0
        assertEquals(0.0, alpha(lastTickNs - 1_000_000L))

        // Two intervals later (tick was delayed) → clamped to 1
        assertEquals(1.0, alpha(lastTickNs + 2L * tickIntervalNs))

        // Mid-interval → strictly in (0, 1)
        val midAlpha = alpha(lastTickNs + tickIntervalNs / 2)
        assertTrue(midAlpha > 0.0 && midAlpha < 1.0, "mid-interval α=$midAlpha not in (0, 1)")
    }
}
