package syncro

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import syncro.app.game.DayCycleOrchestrator
import syncro.app.game.FeedbackGameLogger
import syncro.app.game.GameLoop
import syncro.app.game.GameViewModel
import syncro.app.game.RealGameClock
import syncro.app.game.SimulationEngineImpl
import syncro.app.game.initialSessionState
import syncro.app.util.GameLogger
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.ProceduralCityGenerator
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.VehicleMovementEngineImpl
import syncro.domain.traffic.PhaseSchedulerImpl
import syncro.domain.traffic.SplitProviderImpl
import syncro.domain.vehicle.VehicleDepartureScheduler
import syncro.domain.vehicle.VehicleDestinationSelector
import syncro.ui.game.GameScreen

fun main() {
    GameLogger.output = { tag, msg -> System.err.println("[$tag] $msg") }
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    val config = BalanceConfig()
    val cityGenerator = ProceduralCityGenerator(config)
    val initialSession = initialSessionState(cityGenerator, config)
    val clock = RealGameClock(startTime = initialSession.time, config = config)
    // Bridges vehicle-arrival log events onto the UI feedback channel (floating "+§reward" labels),
    // while still forwarding everything to the stderr diagnostic logger.
    val feedbackLogger = FeedbackGameLogger(StderrGameLogger)
    val cityGenRandom      = Random(initialSession.randomSeed)
    val orchestratorRandom = Random(initialSession.randomSeed)
    val departureRandom    = Random(initialSession.randomSeed)
    val movementRandom     = Random(initialSession.randomSeed)
    val orchestrator = DayCycleOrchestrator(
        cityGenerator = cityGenerator,
        logger = StderrGameLogger,
        scope = scope,
        config = config,
        cityGenRandom = cityGenRandom,
        orchestratorRandom = orchestratorRandom,
        initialCity = initialSession.city,
    )
    val engine = SimulationEngineImpl(
        clock = clock,
        orchestrator = orchestrator,
        movementEngine = VehicleMovementEngineImpl(config, feedbackLogger),
        topology = initialSession.city.topology,
        random = movementRandom,
        departureScheduler = VehicleDepartureScheduler(
            destinationSelector = VehicleDestinationSelector(StderrGameLogger, departureRandom),
            logger = StderrGameLogger,
            random = departureRandom,
            config = config,
        ),
        splitProvider = SplitProviderImpl(),
        phaseScheduler = PhaseSchedulerImpl(config),
        logger = StderrGameLogger,
    )
    val viewModel = GameViewModel(engine = engine, cityGenerator = cityGenerator, initialSession = initialSession, scope = scope, feedbackLogger = feedbackLogger)
    val gameLoop = GameLoop(engine = engine, viewModel = viewModel)
    gameLoop.start(scope = scope, initialSession = initialSession)

    application {
        Window(title = "Syncro", onCloseRequest = {
            viewModel.close()
            scope.cancel()
            exitApplication()
        }) {
            GameScreen(viewModel = viewModel)
        }
    }
}
