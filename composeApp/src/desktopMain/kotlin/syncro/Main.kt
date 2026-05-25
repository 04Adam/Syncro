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
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.NoOpGameLogger
import syncro.domain.simulation.VehicleMovementEngineImpl
import syncro.ui.game.GameScreen

fun main() {
    GameLogger.output = { tag, msg -> System.err.println("[$tag] $msg") }
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    val config = BalanceConfig()
    val cityGenerator = HardCodedCityGenerator()
    val initialSession = initialSessionState(cityGenerator, config)
    val clock = RealGameClock(startTime = initialSession.time, config = config)
    val orchestrator = DayCycleOrchestrator(
        cityGenerator = cityGenerator,
        logger = NoOpGameLogger,
        scope = scope,
        config = config,
    )
    val engine = SimulationEngineImpl(
        clock = clock,
        orchestrator = orchestrator,
        movementEngine = VehicleMovementEngineImpl(config),
        topology = initialSession.city.topology,
        random = Random(initialSession.randomSeed),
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
