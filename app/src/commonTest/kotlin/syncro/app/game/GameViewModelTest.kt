package syncro.app.game

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import syncro.domain.city.BuildingId
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.NoOpGameLogger
import syncro.domain.simulation.PlayerAction
import syncro.domain.simulation.VehicleMovementEngineImpl
import syncro.domain.traffic.PhaseSchedulerImpl
import syncro.domain.traffic.SplitProviderImpl
import syncro.domain.vehicle.VehicleDepartureScheduler
import syncro.domain.vehicle.VehicleDestinationSelector

class GameViewModelTest {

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
            movementEngine = VehicleMovementEngineImpl(config),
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

    private val nightSession = initialSession.copy(
        time = GameTime(day = 1, tick = 2, hourOfDay = 2f, phase = DayPhase.NIGHT),
    )

    @Test
    fun skipToMorningTogglesSkippingPhase() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, nightSession, this)
        assertEquals(GamePhase.Playing, vm.renderFrame.value.nextSnapshot.phase)

        vm.dispatch(PlayerAction.SkipToMorning)
        assertEquals(GamePhase.SkippingToMorning, vm.renderFrame.value.nextSnapshot.phase)

        vm.dispatch(PlayerAction.SkipToMorning)
        assertEquals(GamePhase.Playing, vm.renderFrame.value.nextSnapshot.phase)
        vm.close()
    }

    @Test
    fun skipToMorningIsNoOpOutsideNight() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        // initialSession is at MORNING_RUSH — dispatch must not change phase
        vm.dispatch(PlayerAction.SkipToMorning)
        assertEquals(GamePhase.Playing, vm.renderFrame.value.nextSnapshot.phase)
        vm.close()
    }

    @Test
    fun isSkippingToMorningClearsWhenOnTickDeliversNonNightSession() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, nightSession, this)
        vm.dispatch(PlayerAction.SkipToMorning)
        assertEquals(GamePhase.SkippingToMorning, vm.renderFrame.value.nextSnapshot.phase)

        val morningSession = nightSession.copy(
            time = GameTime(day = 2, tick = 0, hourOfDay = 6f, phase = DayPhase.EARLY_MORNING),
        )
        vm.onTick(morningSession, tickNs = 1L, tickIntervalNs = 1L)
        assertEquals(GamePhase.Playing, vm.renderFrame.value.nextSnapshot.phase)
        vm.close()
    }

    @Test
    fun pauseSetsPausedPhaseAndResumeClearsIt() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        assertFalse(vm.isPaused())
        assertEquals(GamePhase.Playing, vm.renderFrame.value.nextSnapshot.phase)

        vm.dispatch(PlayerAction.Pause)
        assertTrue(vm.isPaused())
        assertEquals(GamePhase.Paused, vm.renderFrame.value.nextSnapshot.phase)

        vm.dispatch(PlayerAction.Resume)
        assertFalse(vm.isPaused())
        assertEquals(GamePhase.Playing, vm.renderFrame.value.nextSnapshot.phase)
        vm.close()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun emitFeedbackDeliversTripRewardOnFeedbackFlow() = runTest {
        // GameLoop maps each TickResult.TripArrival to emitFeedback(UserFeedback.TripReward); this
        // verifies that seam delivers to the public feedback flow.
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        val received = mutableListOf<UserFeedback>()
        val collector = launch { vm.feedback.collect { received += it } }
        runCurrent()  // ensure the collector subscribes before emitting (SharedFlow has no replay)

        val reward: UserFeedback = UserFeedback.TripReward(BuildingId("dst"), 12f)
        vm.emitFeedback(reward)
        runCurrent()

        assertEquals(listOf(reward), received)
        collector.cancel()
        vm.close()
    }

    @Test
    fun gameStateSignalMapsMatchSessionKeys() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        val gs = vm.renderFrame.value.nextSnapshot
        assertEquals(initialSession.intersectionControl.keys, gs.intersectionControl.keys)
        assertEquals(initialSession.signalOutput.keys, gs.signalOutput.keys)
        vm.close()
    }

    @Test
    fun dispatchOptimisticUpdatePreservesTimingFields() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        // Establish non-sentinel timing via a tick, then dispatch a valid action.
        vm.onTick(initialSession, tickNs = 123L, tickIntervalNs = 45L)
        val before = vm.renderFrame.value
        val id = initialSession.intersectionControl.keys.first { iid ->
            (initialSession.city.topology.intersections[iid]?.phases?.size ?: 0) > 1
        }
        vm.dispatch(PlayerAction.AdvancePhase(id))
        val after = vm.renderFrame.value
        // Optimistic update replaced nextSnapshot but left timing fields untouched.
        assertEquals(before.lastTickNs, after.lastTickNs)
        assertEquals(before.tickIntervalNs, after.tickIntervalNs)
        assertNotEquals(before.nextSnapshot.signalOutput, after.nextSnapshot.signalOutput)
        vm.close()
    }
}
