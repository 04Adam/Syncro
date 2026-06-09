package syncro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlin.random.Random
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
import syncro.domain.simulation.NoOpGameLogger
import syncro.domain.simulation.VehicleMovementEngineImpl
import syncro.domain.traffic.PhaseSchedulerImpl
import syncro.domain.traffic.SplitProviderImpl
import syncro.domain.vehicle.VehicleDepartureScheduler
import syncro.domain.vehicle.VehicleDestinationSelector
import syncro.ui.game.GameScreen

class MainActivity : ComponentActivity() {

    private lateinit var viewModel: GameViewModel
    private lateinit var gameLoop: GameLoop

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GameLogger.output = { tag, msg -> System.err.println("[$tag] $msg") }
        val platformIO = PlatformIOImpl(this)
        val config = BalanceConfig()
        val cityGenerator = ProceduralCityGenerator(config)
        val initialSession = initialSessionState(cityGenerator, config)
        val clock = RealGameClock(startTime = initialSession.time, config = config)
        // Bridges vehicle-arrival log events onto the UI feedback channel (floating "+§reward" labels).
        val feedbackLogger = FeedbackGameLogger(NoOpGameLogger)
        val cityGenRandom      = Random(initialSession.randomSeed)
        val orchestratorRandom = Random(initialSession.randomSeed)
        val departureRandom    = Random(initialSession.randomSeed)
        val movementRandom     = Random(initialSession.randomSeed)
        val orchestrator = DayCycleOrchestrator(
            cityGenerator = cityGenerator,
            logger = NoOpGameLogger,
            scope = lifecycleScope,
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
                destinationSelector = VehicleDestinationSelector(NoOpGameLogger, departureRandom),
                logger = NoOpGameLogger,
                random = departureRandom,
                config = config,
            ),
            splitProvider = SplitProviderImpl(),
            phaseScheduler = PhaseSchedulerImpl(config),
            logger = NoOpGameLogger,
        )
        viewModel = GameViewModel(engine = engine, cityGenerator = cityGenerator, initialSession = initialSession, scope = lifecycleScope, feedbackLogger = feedbackLogger)
        gameLoop = GameLoop(engine = engine, viewModel = viewModel)
        gameLoop.start(scope = lifecycleScope, initialSession = initialSession)

        // Hide system stuff for immersiveness
        actionBar?.hide()
        enableEdgeToEdge()
        val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())

        setContent {
            GameScreen(viewModel = viewModel)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        viewModel.close()
    }
}
