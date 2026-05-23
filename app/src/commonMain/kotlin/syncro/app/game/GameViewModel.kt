package syncro.app.game

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import syncro.domain.city.City
import syncro.domain.city.TopologyGraph
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GamePhase
import syncro.domain.simulation.GameState
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.PlayerAction
import syncro.domain.simulation.ScoreSummary
import syncro.domain.simulation.SimulationEngine
import syncro.domain.simulation.UpgradeInventory

class GameViewModel(
    private val engine: SimulationEngine,
    initialSession: SessionState,
    private val scope: CoroutineScope,
) {
    private val _gameState = MutableStateFlow(initialSession.toGameState())
    val gameState: StateFlow<GameState> = _gameState.asStateFlow()

    private val _feedback = MutableSharedFlow<UserFeedback>(extraBufferCapacity = 8)
    val feedback: SharedFlow<UserFeedback> = _feedback.asSharedFlow()

    private val actions = Channel<PlayerAction>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.Default) {
            for (action in actions) {
                // stub: action processing implemented in future branches
            }
        }
    }

    fun dispatch(action: PlayerAction) {
        actions.trySend(action)
    }

    internal fun onTick(session: SessionState) {
        _gameState.value = session.toGameState()
    }

    fun close() {
        actions.close()
    }

    private fun SessionState.toGameState(): GameState {
        val metrics = engine.computeMetrics(this)
        return GameState(
            city = city,
            vehicles = vehicles,
            greenways = greenways,
            activeEvents = activeEvents,
            time = time,
            inventory = inventory,
            latestMetrics = metrics,
            metricsHistory = performanceHistory,
            score = ScoreSummary(
                survivedHours = time.day.toFloat() * 24f + time.hourOfDay,
                metricGrades = emptyMap(),
            ),
            phase = if (isPaused) GamePhase.Paused else GamePhase.Playing,
        )
    }
}

fun initialSessionState(config: BalanceConfig = BalanceConfig()): SessionState {
    val morningTick = (8f / 24f * config.ticksPerInGameDay).toInt()
    val initialTime = GameTime(
        day = 1,
        tick = morningTick,
        hourOfDay = 8f,
        phase = DayPhase.MORNING_RUSH,
    )
    return SessionState(
        city = City(
            tiles = emptyMap(),
            topology = TopologyGraph(
                nodes = emptyMap(),
                edges = emptyMap(),
                intersections = emptyMap(),
            ),
            buildings = emptyMap(),
            day = 1,
        ),
        vehicles = emptyList(),
        greenways = emptyList(),
        activeEvents = emptyList(),
        time = initialTime,
        inventory = UpgradeInventory(
            currency = 0f,
            ownedGlobalUpgrades = emptySet(),
            intersectionUpgrades = emptyMap(),
            roadUpgrades = emptySet(),
        ),
        performanceHistory = emptyList(),
        config = config,
        isPaused = false,
        randomSeed = 42L,
        totalPenaltyTicks = 0,
        savedAt = 0L,
    )
}
