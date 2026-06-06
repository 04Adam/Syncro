package syncro.app.game

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.simulation.GamePhase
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
            orchestrator = DayCycleOrchestrator(cityGenerator, NoOpGameLogger, scope, config),
            movementEngine = VehicleMovementEngineImpl(config, NoOpGameLogger),
            topology = initialSession.city.topology,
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

    @Test
    fun pauseSetsPausedPhaseAndResumeClearsIt() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        assertFalse(vm.isPaused())
        assertEquals(GamePhase.Playing, vm.gameState.value.phase)

        vm.dispatch(PlayerAction.Pause)
        assertTrue(vm.isPaused())
        assertEquals(GamePhase.Paused, vm.gameState.value.phase)

        vm.dispatch(PlayerAction.Resume)
        assertFalse(vm.isPaused())
        assertEquals(GamePhase.Playing, vm.gameState.value.phase)
        vm.close()
    }

    @Test
    fun gameStateSignalMapsMatchSessionKeys() = runTest {
        val vm = GameViewModel(engine(this), cityGenerator, initialSession, this)
        val gs = vm.gameState.value
        assertEquals(initialSession.intersectionControl.keys, gs.intersectionControl.keys)
        assertEquals(initialSession.signalOutput.keys, gs.signalOutput.keys)
        vm.close()
    }
}
