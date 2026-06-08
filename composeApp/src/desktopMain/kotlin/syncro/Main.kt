package syncro

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import syncro.app.game.DayCycleOrchestrator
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
    val orchestrator = DayCycleOrchestrator(
        cityGenerator = cityGenerator,
        logger = StderrGameLogger,
        scope = scope,
        config = config,
        initialCity = initialSession.city,
    )
    val random = Random(initialSession.randomSeed)
    val engine = SimulationEngineImpl(
        clock = clock,
        orchestrator = orchestrator,
        movementEngine = VehicleMovementEngineImpl(config, StderrGameLogger),
        topology = initialSession.city.topology,
        random = random,
        departureScheduler = VehicleDepartureScheduler(
            destinationSelector = VehicleDestinationSelector(StderrGameLogger, random),
            logger = StderrGameLogger,
            random = random,
            config = config,
        ),
        splitProvider = SplitProviderImpl(),
        phaseScheduler = PhaseSchedulerImpl(config),
        logger = StderrGameLogger,
    )
    val viewModel = GameViewModel(engine = engine, cityGenerator = cityGenerator, initialSession = initialSession, scope = scope)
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
