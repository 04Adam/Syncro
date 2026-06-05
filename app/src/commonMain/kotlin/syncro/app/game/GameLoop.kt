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
import syncro.domain.traffic.SignalTier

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
    PlayerAction.Pause -> state.copy(isPaused = true)
    PlayerAction.Resume -> state.copy(isPaused = false)
    is PlayerAction.AdvancePhase -> applyAdvancePhase(action.intersectionId, state)
    PlayerAction.SkipToMorning -> TODO("SkipToMorning not yet implemented")
    is PlayerAction.UpgradeSignalTier -> TODO("UpgradeSignalTier not yet implemented")
    is PlayerAction.AddAutomation -> TODO("AddAutomation not yet implemented")
    is PlayerAction.SetPhaseDuration -> TODO("SetPhaseDuration not yet implemented")
    is PlayerAction.DrawGreenway -> TODO("DrawGreenway not yet implemented")
    is PlayerAction.DeleteGreenway -> TODO("DeleteGreenway not yet implemented")
    is PlayerAction.PurchaseGlobalUpgrade -> TODO("PurchaseGlobalUpgrade not yet implemented")
    is PlayerAction.UpgradeEdge -> TODO("UpgradeEdge not yet implemented")
    is PlayerAction.ActivateAccidentCleaning -> TODO("ActivateAccidentCleaning not yet implemented")
    is PlayerAction.ResolvePriorityConflict -> TODO("ResolvePriorityConflict not yet implemented")
}

private fun applyAdvancePhase(intersectionId: IntersectionId, state: SessionState): SessionState {
    val control = state.intersectionControl[intersectionId] ?: return state
    val tier = control.signalTier as? SignalTier.ManualControl ?: return state
    val phases = state.city.topology.intersections[intersectionId]?.phases ?: return state
    if (phases.size <= 1) return state
    val nextIdx = (tier.activePhaseIndex + 1) % phases.size
    val newControl = control.copy(signalTier = tier.copy(activePhaseIndex = nextIdx))
    val newOutput = SignalOutput(
        currentPhase = phases[nextIdx],
        nextPhase = phases.getOrNull((nextIdx + 1) % phases.size),
        nextPhaseIn = Int.MAX_VALUE,
    )
    return state.copy(
        intersectionControl = state.intersectionControl + (intersectionId to newControl),
        signalOutput = state.signalOutput + (intersectionId to newOutput),
    )
}
