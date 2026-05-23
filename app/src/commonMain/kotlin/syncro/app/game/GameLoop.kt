package syncro.app.game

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
                delay(1000L / ticksPerSec)
                session = engine.tick(session)
                viewModel.onTick(session)
            }
        }
    }

    private companion object {
        const val NORMAL_TICKS_PER_SEC = 7
    }
}
