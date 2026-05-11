package syncro.app.game

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.GameState
import syncro.domain.simulation.PlayerAction
import syncro.domain.simulation.SimulationEngine
import kotlin.time.TimeSource

class GameLoop(
    private val viewModel: DefaultGameViewModel,
    private val engine: SimulationEngine,
    initialSession: SessionState,
    private val tickIntervalMs: Long = DEFAULT_TICK_INTERVAL_MS,
) {

    private var session: SessionState = initialSession
    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = viewModel.scope.launch {
            val timeSource = TimeSource.Monotonic
            var lastMark = timeSource.markNow()
            while (isActive) {
                val now = timeSource.markNow()
                val deltaSeconds = (now - lastMark).inWholeMicroseconds / MICROS_PER_SECOND
                lastMark = now

                while (true) {
                    val action = viewModel.actionChannel.tryReceive().getOrNull() ?: break
                    session = applyAction(session, action)
                }

                session = engine.tick(session, deltaSeconds)
                val metrics = engine.computeMetrics(session)
                viewModel.mutableGameState.value =
                    project(session, metrics, viewModel.mutableGameState.value)

                delay(tickIntervalMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun applyAction(state: SessionState, action: PlayerAction): SessionState = when (action) {
        is PlayerAction.Pause -> state.copy(time = state.time.copy(isPaused = true))
        is PlayerAction.Resume -> state.copy(time = state.time.copy(isPaused = false))
        else -> state // wired up in later phases
    }

    private fun project(
        session: SessionState,
        metrics: PerformanceSnapshot,
        previous: GameState,
    ): GameState = previous.copy(
        city = session.city,
        vehicles = session.vehicles,
        greenways = session.greenways,
        activeEvents = session.activeEvents,
        time = session.time,
        inventory = session.inventory,
        latestMetrics = metrics,
        metricsHistory = session.performanceHistory,
    )

    private companion object {
        const val DEFAULT_TICK_INTERVAL_MS = 16L
        const val MICROS_PER_SECOND = 1_000_000f
    }
}
