package syncro.app.game

import syncro.domain.city.IntersectionId
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.PlayerAction
import syncro.domain.traffic.SignalOutput
import syncro.domain.traffic.SignalTier
import syncro.domain.traffic.SignalTierType

// Result of applying a player action: the (possibly unchanged) state plus an optional one-shot
// feedback event. Feedback is emitted by GameViewModel.dispatch() only — the GameLoop path reads
// `.state` and ignores feedback so a single user action produces exactly one feedback event.
internal data class ActionOutcome(
    val state: SessionState,
    val feedback: UserFeedback? = null,
)

internal fun applyPlayerAction(action: PlayerAction, state: SessionState): ActionOutcome = when (action) {
    // Pause/Resume are app-layer flow control intercepted in GameViewModel.dispatch() and never
    // forwarded to the reducer; kept here only to satisfy the exhaustive when.
    PlayerAction.Pause -> ActionOutcome(state)
    PlayerAction.Resume -> ActionOutcome(state)
    is PlayerAction.AdvancePhase -> ActionOutcome(applyAdvancePhase(action.intersectionId, state))
    // SkipToMorning is app-layer flow control intercepted in GameViewModel.dispatch() and never
    // forwarded to the reducer; kept here only to satisfy the exhaustive when.
    PlayerAction.SkipToMorning -> ActionOutcome(state)
    is PlayerAction.UpgradeSignalTier ->
        applyUpgradeSignalTier(action.intersectionId, action.targetTier, state)
    is PlayerAction.SetCycleLength ->
        applySetCycleLength(action.intersectionId, action.newCycleLengthTicks, state)
    is PlayerAction.AddAutomation -> throw NotImplementedError("AddAutomation")
    is PlayerAction.SetPhaseDuration -> throw NotImplementedError("SetPhaseDuration")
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

// Upgrades an intersection's signal tier one step up the ladder
// (ManualControl → FixedTime → InductiveLoop → TrafficCamera), deducting the tier cost from the
// wallet. Placing an automatic signal (FixedTime) is the FIXED_TIME case: the phases then cycle
// automatically based on IntersectionControl.cycleLength and the tier's split. Business-rule
// violations leave the state untouched and return a ValidationError for the feedback flow.
private fun applyUpgradeSignalTier(
    intersectionId: IntersectionId,
    targetTier: SignalTierType,
    state: SessionState,
): ActionOutcome {
    val control = state.intersectionControl[intersectionId]
        ?: return ActionOutcome(state, UserFeedback.ValidationError("No signal control at this intersection"))

    val expected = nextTierType(control.signalTier)
    if (expected == null || expected != targetTier) {
        return ActionOutcome(
            state,
            UserFeedback.ValidationError("Signal upgrade to $targetTier not available from ${control.signalTier}"),
        )
    }

    val cost = tierCost(targetTier, state.config)
    if (state.inventory.currency < cost) {
        return ActionOutcome(
            state,
            UserFeedback.ValidationError("Not enough currency: $targetTier costs $cost"),
        )
    }

    val newControl = control.copy(signalTier = newTierInstance(targetTier))
    val newInventory = state.inventory.copy(currency = state.inventory.currency - cost)
    return ActionOutcome(
        state.copy(
            intersectionControl = state.intersectionControl + (intersectionId to newControl),
            inventory = newInventory,
        ),
        UserFeedback.UpgradePurchased(upgradeName = targetTier.name, cost = cost),
    )
}

// Sets an automatic intersection's cycle length, clamped to the configured bounds. The cycle-position
// model is scale-independent (cyclePhase ∈ [0,1)), so changing cycleLength mid-cycle needs no remapping:
// the next PhaseScheduler.tick() simply advances by the new 1/cycleLength step. ManualControl has no
// cycle to set, so it is left untouched. A greenway member's cycle length is owned by its greenway
// (intersectionControl[id].cycleLength == greenway.cycleLength must hold), so that is rejected.
private fun applySetCycleLength(
    intersectionId: IntersectionId,
    newCycleLengthTicks: Int,
    state: SessionState,
): ActionOutcome {
    val control = state.intersectionControl[intersectionId] ?: return ActionOutcome(state)
    if (control.signalTier is SignalTier.ManualControl) return ActionOutcome(state)

    val inGreenway = state.greenways.any { gw ->
        gw.edges.any { it.from == intersectionId || it.to == intersectionId }
    }
    if (inGreenway) {
        return ActionOutcome(
            state,
            UserFeedback.ValidationError("Cycle length is controlled by this intersection's greenway"),
        )
    }

    val clamped = newCycleLengthTicks
        .coerceIn(state.config.minCycleLengthTicks, state.config.maxCycleLengthTicks)
    if (clamped == control.cycleLength) return ActionOutcome(state)

    return ActionOutcome(
        state.copy(
            intersectionControl = state.intersectionControl +
                (intersectionId to control.copy(cycleLength = clamped)),
        ),
    )
}

// The single tier reachable one step up from `tier`; null when already at the top tier.
private fun nextTierType(tier: SignalTier): SignalTierType? = when (tier) {
    is SignalTier.ManualControl -> SignalTierType.FIXED_TIME
    is SignalTier.FixedTime -> SignalTierType.INDUCTIVE_LOOP
    SignalTier.InductiveLoop -> SignalTierType.CAMERA
    SignalTier.TrafficCamera -> null
}

private fun newTierInstance(target: SignalTierType): SignalTier = when (target) {
    SignalTierType.MANUAL -> SignalTier.ManualControl()
    SignalTierType.FIXED_TIME -> SignalTier.FixedTime()   // empty split = equal share per phase
    SignalTierType.INDUCTIVE_LOOP -> SignalTier.InductiveLoop
    SignalTierType.CAMERA -> SignalTier.TrafficCamera
}

private fun tierCost(target: SignalTierType, config: BalanceConfig): Int = when (target) {
    SignalTierType.MANUAL -> 0
    SignalTierType.FIXED_TIME -> config.costFixedTimeSignal
    SignalTierType.INDUCTIVE_LOOP -> config.costInductiveLoop
    SignalTierType.CAMERA -> config.costTrafficCamera
}
