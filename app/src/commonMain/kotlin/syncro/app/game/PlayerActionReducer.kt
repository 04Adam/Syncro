package syncro.app.game

import syncro.domain.city.IntersectionId
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.PlayerAction
import syncro.domain.traffic.SignalOutput
import syncro.domain.traffic.SignalTier

internal fun applyPlayerAction(action: PlayerAction, state: SessionState): SessionState = when (action) {
    // Pause/Resume are app-layer flow control intercepted in GameViewModel.dispatch() and never
    // forwarded to the reducer; kept here only to satisfy the exhaustive when.
    PlayerAction.Pause -> state
    PlayerAction.Resume -> state
    is PlayerAction.AdvancePhase -> applyAdvancePhase(action.intersectionId, state)
    // SkipToMorning is app-layer flow control intercepted in GameViewModel.dispatch() and never
    // forwarded to the reducer; kept here only to satisfy the exhaustive when.
    PlayerAction.SkipToMorning -> state
    is PlayerAction.UpgradeSignalTier -> throw NotImplementedError("UpgradeSignalTier")
    is PlayerAction.AddAutomation -> throw NotImplementedError("AddAutomation")
    is PlayerAction.SetPhaseDuration -> throw NotImplementedError("SetPhaseDuration")
    is PlayerAction.SetCycleLength -> applySetCycleLength(action.intersectionId, action.newCycleLengthTicks, state)
    is PlayerAction.DrawGreenway -> throw NotImplementedError("DrawGreenway")
    is PlayerAction.DeleteGreenway -> throw NotImplementedError("DeleteGreenway")
    is PlayerAction.PurchaseGlobalUpgrade -> throw NotImplementedError("PurchaseGlobalUpgrade")
    is PlayerAction.UpgradeEdge -> throw NotImplementedError("UpgradeEdge")
    is PlayerAction.ActivateAccidentCleaning -> throw NotImplementedError("ActivateAccidentCleaning")
    is PlayerAction.ResolvePriorityConflict -> throw NotImplementedError("ResolvePriorityConflict")
}

private fun applyAdvancePhase(intersectionId: IntersectionId, state: SessionState): SessionState {
    val intersection = state.city.topology.intersections[intersectionId] ?: return state
    val phases = intersection.phases
    if (phases.size <= 1) return state
    val control = state.intersectionControl[intersectionId] ?: return state
    val tier = control.signalTier as? SignalTier.ManualControl ?: return state
    val nextIdx = (tier.activePhaseIndex + 1) % phases.size
    val newOutput = SignalOutput(
        currentPhase = phases[nextIdx],
        nextPhase = phases[(nextIdx + 1) % phases.size],
        nextPhaseIn = Int.MAX_VALUE,
    )
    return state.copy(
        intersectionControl = state.intersectionControl + (intersectionId to control.copy(
            signalTier = tier.copy(activePhaseIndex = nextIdx),
        )),
        signalOutput = state.signalOutput + (intersectionId to newOutput),
    )
}

// Sets the standalone cycle length for one intersection, clamped to the configured bounds.
// Greenway members are skipped: their cycleLength is owned by Greenway.cycleLength and must only
// change via the (future) SetGreenwayCycleLength action. cyclePhase is scale-independent, so no
// PhaseSchedulerState remapping is required (see signal-control.md).
private fun applySetCycleLength(
    intersectionId: IntersectionId,
    newCycleLengthTicks: Int,
    state: SessionState,
): SessionState {
    val control = state.intersectionControl[intersectionId] ?: return state
    val isGreenwayMember = state.greenways.any { greenway ->
        greenway.edges.any { it.from == intersectionId || it.to == intersectionId }
    }
    if (isGreenwayMember) return state
    val clamped = newCycleLengthTicks.coerceIn(
        state.config.minCycleLengthTicks,
        state.config.maxCycleLengthTicks,
    )
    if (clamped == control.cycleLength) return state
    return state.copy(
        intersectionControl = state.intersectionControl +
            (intersectionId to control.copy(cycleLength = clamped)),
    )
}
