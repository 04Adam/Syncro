package syncro.app.game

import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.GamePhase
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
            val origin = TimeSource.Monotonic.markNow()
            var prevTickNs = origin.elapsedNow().inWholeNanoseconds

            while (isActive) {
                val phase = viewModel.gameState.value.phase
                if (phase is GamePhase.Paused) {
                    delay(50L)
                    continue
                }
                val effectiveMultiplier = if (phase is GamePhase.SkippingToMorning) {
                    speedMultiplier * 4f
                } else {
                    speedMultiplier
                }
                val ticksPerSec = (NORMAL_TICKS_PER_SEC * effectiveMultiplier).toInt().coerceAtLeast(1)
                val targetIntervalMs = 1000L / ticksPerSec

                val tickStart = TimeSource.Monotonic.markNow()
                session = engine.tick(session)
                val currentTickNs = origin.elapsedNow().inWholeNanoseconds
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
        const val NORMAL_TICKS_PER_SEC = 7
    }
}
