package syncro.app.game

import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import syncro.domain.city.CityGenerator
import syncro.domain.city.isControllableIntersection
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
import syncro.domain.traffic.IntersectionControl
import syncro.domain.traffic.PhaseSchedulerState
import syncro.domain.traffic.SignalOutput
import syncro.domain.traffic.SignalTier

class GameViewModel(
    private val engine: SimulationEngine,
    private val cityGenerator: CityGenerator,
    initialSession: SessionState,
    private val scope: CoroutineScope,
) {
    // Shared epoch for interpolation: GameLoop records lastTickNs relative to this mark,
    // and GameScreen computes frameNs against the same mark so their difference is always
    // a proper sub-tick duration rather than an arbitrary offset between two different clocks.
    val epochMark: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow()

    private val _gameState = MutableStateFlow(initialSession.toGameState())
    val gameState: StateFlow<GameState> = _gameState.asStateFlow()

    private val _renderFrame = MutableStateFlow(
        RenderFrame(
            prevSnapshot = initialSession,
            nextSnapshot = initialSession,
            lastTickNs = 0L,
            tickIntervalNs = 1L,  // sentinel — avoids division-by-zero before first tick
        )
    )
    val renderFrame: StateFlow<RenderFrame> = _renderFrame.asStateFlow()

    private val _feedback = MutableSharedFlow<UserFeedback>(extraBufferCapacity = 8)
    val feedback: SharedFlow<UserFeedback> = _feedback.asSharedFlow()

    private val actions = Channel<PlayerAction>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (action in actions) {
                val session = _renderFrame.value.nextSnapshot
                when (action) {
                    is PlayerAction.UpgradeSignalTier -> {
                        if (session.city.tiles[action.intersectionId.tilePos]?.isControllableIntersection() != true) {
                            _feedback.emit(UserFeedback.ValidationError("Intersection does not support signal control"))
                            continue
                        }
                    }
                    is PlayerAction.AddAutomation -> {
                        if (session.city.tiles[action.intersectionId.tilePos]?.isControllableIntersection() != true) {
                            _feedback.emit(UserFeedback.ValidationError("Intersection does not support automation modules"))
                            continue
                        }
                    }
                    is PlayerAction.SetPhaseDuration -> {
                        if (session.city.tiles[action.intersectionId.tilePos]?.isControllableIntersection() != true) {
                            _feedback.emit(UserFeedback.ValidationError("Intersection does not support phase configuration"))
                            continue
                        }
                    }
                    is PlayerAction.DrawGreenway -> {
                        val nonControllable = action.intersections.firstOrNull { id ->
                            session.city.tiles[id.tilePos]?.isControllableIntersection() != true
                        }
                        if (nonControllable != null) {
                            _feedback.emit(UserFeedback.ValidationError("Greenway path includes an intersection that does not support signal coordination"))
                            continue
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    fun dispatch(action: PlayerAction) {
        actions.trySend(action)
    }

    internal fun onTick(session: SessionState, tickNs: Long, tickIntervalNs: Long) {
        val prev = _renderFrame.value.nextSnapshot
        _renderFrame.value = RenderFrame(
            prevSnapshot = prev,
            nextSnapshot = session,
            lastTickNs = tickNs,
            tickIntervalNs = tickIntervalNs,
        )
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

fun initialSessionState(cityGenerator: CityGenerator, config: BalanceConfig = BalanceConfig()): SessionState {
    val morningTick = (8f / 24f * config.ticksPerInGameDay).toInt()
    val initialTime = GameTime(
        day = 1,
        tick = morningTick,
        hourOfDay = 8f,
        phase = DayPhase.MORNING_RUSH,
    )
    val city = cityGenerator.generate()
    // Dead-end intersections have no phases and no signal control concepts.
    // Exclude them from all three signal maps so the phase scheduler never tries
    // to advance a zero-phase intersection.
    val signalledIntersections = city.topology.intersections
        .filter { (_, intersection) -> intersection.phases.isNotEmpty() }
    return SessionState(
        city = city,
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
        intersectionControl = signalledIntersections.mapValues {
            IntersectionControl(
                signalTier = SignalTier.TrafficCamera,
                automations = emptySet(),
                cycleLength = config.defaultCycleLengthTicks,
            )
        },
        signalOutput = signalledIntersections.mapValues { (_, intersection) ->
            SignalOutput(
                currentPhase = intersection.phases[0],
                nextPhase = intersection.phases.getOrNull(1),
                nextPhaseIn = Int.MAX_VALUE,
            )
        },
        phaseSchedulerState = signalledIntersections.mapValues {
            PhaseSchedulerState(cyclePhase = 0f)
        },
    )
}
