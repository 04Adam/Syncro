package syncro.app.game

import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import syncro.domain.city.IntersectionId
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.GamePhase
import syncro.domain.simulation.PlayerAction
import syncro.domain.simulation.SimulationEngine
import syncro.domain.traffic.SignalOutput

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
                while (true) {
                    val action = viewModel.tryReceiveAction() ?: break
                    session = applyPlayerAction(action, session)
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

internal fun applyPlayerAction(action: PlayerAction, state: SessionState): SessionState = when (action) {
    is PlayerAction.AdvancePhase -> applyAdvancePhase(action.intersectionId, state)
    else -> state
}

private fun applyAdvancePhase(intersectionId: IntersectionId, state: SessionState): SessionState {
    val intersection = state.city.topology.intersections[intersectionId] ?: return state
    val phases = intersection.phases
    if (phases.size <= 1) return state
    val oldSched = state.phaseSchedulerState[intersectionId] ?: return state
    val nextIdx = (oldSched.currentPhaseIdx + 1) % phases.size
    val newSched = oldSched.copy(
        currentPhaseIdx = nextIdx,
        ticksInCurrentPhase = 0,
        // Jump cyclePhase to the start of the new phase (uniform-split approximation).
        // The PhaseScheduler self-corrects after minGreenTicks once it takes over.
        cyclePhase = nextIdx.toFloat() / phases.size,
    )
    val newOutput = SignalOutput(
        currentPhase = phases[nextIdx],
        nextPhase = phases[(nextIdx + 1) % phases.size],
        nextPhaseIn = Int.MAX_VALUE,
    )
    return state.copy(
        signalOutput = state.signalOutput + (intersectionId to newOutput),
        phaseSchedulerState = state.phaseSchedulerState + (intersectionId to newSched),
    )
}
