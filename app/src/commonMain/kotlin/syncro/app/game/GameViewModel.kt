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
import kotlinx.coroutines.flow.update
import kotlin.random.Random
import syncro.domain.city.CityGenerator
import syncro.domain.city.isControllableIntersection
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.NoOpGameLogger
import syncro.domain.simulation.PlayerAction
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
    // Plain diagnostic logger — used only to mirror successful purchases (CurrencySpent). Trip-reward
    // feedback no longer flows through a logger; the GameLoop emits it from TickResult.arrivals.
    private val logger: GameLogger = NoOpGameLogger,
) {
    // Shared epoch for interpolation: GameLoop records lastTickNs relative to this mark,
    // and GameScreen computes frameNs against the same mark so their difference is always
    // a proper sub-tick duration rather than an arbitrary offset between two different clocks.
    val epochMark: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow()

    // App-layer flow-control state (pause). GameViewModel-private; never exposed to composeApp.
    private val _appControl = MutableStateFlow(AppControlState())

    // Optimistic SessionState mirror. GameLoop.session is authoritative; this is overwritten by
    // onTick() each tick and updated optimistically by dispatch() in between. Never exposed.
    private var _currentSession: SessionState = initialSession

    private val _renderFrame = MutableStateFlow(
        RenderFrame(
            prevSnapshot = toGameState(initialSession, _appControl.value),
            nextSnapshot = toGameState(initialSession, _appControl.value),
            lastTickNs = 0L,
            tickIntervalNs = 1L,  // sentinel — avoids division-by-zero before first tick
        )
    )
    // Sole data channel to composeApp; nextSnapshot is GameState.
    val renderFrame: StateFlow<RenderFrame> = _renderFrame.asStateFlow()

    private val _feedback = MutableSharedFlow<UserFeedback>(extraBufferCapacity = 8)
    val feedback: SharedFlow<UserFeedback> = _feedback.asSharedFlow()

    // Emit a one-shot UI feedback event. Called by the GameLoop (on Dispatchers.Default) to surface
    // TickResult.arrivals as "+§reward" labels, matching the feedback emission contract.
    fun emitFeedback(f: UserFeedback) {
        _feedback.tryEmit(f)
    }

    private val actions = Channel<PlayerAction>(Channel.UNLIMITED)

    fun dispatch(action: PlayerAction) {
        // App-layer flow control: handled here, never forwarded to GameLoop.
        when (action) {
            PlayerAction.Pause -> return setPaused(true)
            PlayerAction.Resume -> return setPaused(false)
            PlayerAction.SkipToMorning -> return toggleSkippingToMorning()
            else -> {}
        }
        // Apply eagerly to the optimistic mirror so the UI responds before the next game-loop tick.
        // Timing fields are preserved — only nextSnapshot is replaced (RenderFrame contract).
        // Feedback is emitted here (and only here): the GameLoop applies the same action to its
        // authoritative session but ignores feedback, so each action yields exactly one event.
        val outcome = applyPlayerAction(action, _currentSession)
        outcome.feedback?.let { feedback ->
            _feedback.tryEmit(feedback)
            // Mirror a successful purchase onto the diagnostic log, symmetric to the domain's
            // CurrencyEarned for trip rewards. The wallet floor is 0, so state.inventory.currency
            // is the authoritative post-deduction total.
            if (feedback is UserFeedback.UpgradePurchased) {
                logger.log(
                    GameLogEvent.CurrencySpent(
                        reason = feedback.upgradeName,
                        amount = feedback.cost,
                        newTotal = outcome.state.inventory.currency,
                    )
                )
            }
        }
        val updated = outcome.state
        if (updated !== _currentSession) {
            _currentSession = updated
            val derived = toGameState(updated, _appControl.value)
            _renderFrame.update { it.copy(nextSnapshot = derived) }
        }
        // Enqueue so the game loop also applies it to its authoritative session.
        actions.trySend(action)
    }

    private fun setPaused(paused: Boolean) {
        _appControl.update { it.copy(isPaused = paused) }
        val derived = toGameState(_currentSession, _appControl.value)
        _renderFrame.update { it.copy(nextSnapshot = derived) }
    }

    private fun toggleSkippingToMorning() {
        if (_currentSession.time.phase != DayPhase.NIGHT) return
        _appControl.update { it.copy(isSkippingToMorning = !it.isSkippingToMorning) }
        val derived = toGameState(_currentSession, _appControl.value)
        _renderFrame.update { it.copy(nextSnapshot = derived) }
    }

    internal fun isPaused(): Boolean = _appControl.value.isPaused

    internal fun tryReceiveAction(): PlayerAction? = actions.tryReceive().getOrNull()

    internal fun onTick(session: SessionState, tickNs: Long, tickIntervalNs: Long) {
        if (_appControl.value.isSkippingToMorning && session.time.phase != DayPhase.NIGHT) {
            _appControl.update { it.copy(isSkippingToMorning = false) }
        }
        val derived = toGameState(session, _appControl.value)
        _renderFrame.update { old ->
            RenderFrame(
                prevSnapshot = old.nextSnapshot,
                nextSnapshot = derived,
                lastTickNs = tickNs,
                tickIntervalNs = tickIntervalNs,
            )
        }
        // Authoritative state wins: discard the optimistic delta accumulated in _currentSession.
        _currentSession = session
    }

    fun close() {
        actions.close()
    }

    private fun toGameState(session: SessionState, appControl: AppControlState): GameState {
        val score = ScoreSummary(
            survivedHours = session.time.day.toFloat() * 24f + session.time.hourOfDay,
            metricGrades = emptyMap(),
        )
        val phase = when {
            appControl.isPaused -> GamePhase.Paused
            appControl.isSkippingToMorning && session.time.phase == DayPhase.NIGHT -> GamePhase.SkippingToMorning
            engine.isGridlocked(session, session.config) -> GamePhase.GameOver(score)
            else -> GamePhase.Playing
        }
        return GameState(
            city = session.city,
            vehicles = session.vehicles,
            greenways = session.greenways,
            activeEvents = session.activeEvents,
            time = session.time,
            inventory = session.inventory,
            latestMetrics = session.performanceHistory.lastOrNull() ?: engine.computeMetrics(session),
            metricsHistory = session.performanceHistory,
            score = score,
            phase = phase,
            intersectionControl = session.intersectionControl,
            signalOutput = session.signalOutput,
            config = session.config,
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
    val randomSeed = 43L
    val city = cityGenerator.generate(Random(randomSeed))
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
        randomSeed = randomSeed,
        totalPenaltyTicks = 0,
        savedAt = 0L,
        intersectionControl = signalledIntersections.mapValues {
            IntersectionControl(
                signalTier = SignalTier.ManualControl(),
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
