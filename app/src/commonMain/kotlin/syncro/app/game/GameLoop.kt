package syncro.app.game

import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.PlayerAction
import syncro.domain.simulation.SimulationEngine

class GameLoop(
    private val engine: SimulationEngine,
    private val viewModel: GameViewModel,
) {
    // speedMultiplier lives in GameLoop, not domain. 4× is used for SkipToMorning.
    var speedMultiplier: Float = 1f

    fun start(scope: CoroutineScope, initialSession: SessionState) {
        scope.launch(Dispatchers.Default) {
            var session = initialSession
            val epoch = viewModel.epochMark
            var prevTickNs = epoch.elapsedNow().inWholeNanoseconds

            while (isActive) {
                if (viewModel.isPaused()) {
                    delay(50L)
                    continue
                }
                val phase = viewModel.renderFrame.value.nextSnapshot.phase
                val effectiveMultiplier = if (phase is GamePhase.SkippingToMorning) {
                    speedMultiplier * 4f
                } else {
                    speedMultiplier
                }
                val ticksPerSec = (NORMAL_TICKS_PER_SEC * effectiveMultiplier).toInt().coerceAtLeast(1)
                val targetIntervalMs = 1000L / ticksPerSec

                val tickStart = TimeSource.Monotonic.markNow()
                while (true) {
                    val action = viewModel.tryReceiveAction() ?: break
                    // Authoritative apply; feedback was already emitted by the optimistic path in
                    // GameViewModel.dispatch(), so only the resulting state is taken here.
                    session = applyPlayerAction(action, session).state
                }
                val result = engine.tick(session)
                session = result.state
                // Surface each trip arrival as a one-shot "+§reward" feedback event. This is the
                // sole feedback path for arrivals — driven by TickResult data, not a logger sink.
                result.arrivals.forEach {
                    viewModel.emitFeedback(UserFeedback.TripReward(it.buildingId, it.reward))
                }
                val currentTickNs = epoch.elapsedNow().inWholeNanoseconds
                val tickIntervalNs = currentTickNs - prevTickNs
                prevTickNs = currentTickNs
                viewModel.onTick(session, currentTickNs, tickIntervalNs)
                val elapsedMs = tickStart.elapsedNow().inWholeMilliseconds

                val remainingMs = targetIntervalMs - elapsedMs
                if (remainingMs > 0) delay(remainingMs)
            }
        }
    }

    private companion object {
        const val NORMAL_TICKS_PER_SEC = 2
    }
}

