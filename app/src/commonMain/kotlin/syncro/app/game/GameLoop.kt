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
                    session = applyPlayerAction(action, session)
                }
                session = engine.tick(session)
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

}

// Real-world ticks per second at normal speed. App-layer cadence: the domain never knows it
// (GameClock is wall-clock-agnostic) and the UI consumes it only through GameViewModel, never by
// importing GameLoop. `internal` keeps it confined to the app module.
internal const val NORMAL_TICKS_PER_SEC = 2

