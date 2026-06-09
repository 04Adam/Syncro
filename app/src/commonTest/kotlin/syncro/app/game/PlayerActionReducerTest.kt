package syncro.app.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.simulation.PlayerAction
import syncro.domain.traffic.SignalTier
import syncro.domain.traffic.SignalTierType

class PlayerActionReducerTest {

    private val cityGenerator = HardCodedCityGenerator()
    private val baseSession = initialSessionState(cityGenerator)

    // Any signalled intersection starts under ManualControl, so it is a valid FixedTime upgrade target.
    private val manualId = baseSession.intersectionControl.entries
        .first { it.value.signalTier is SignalTier.ManualControl }
        .key

    @Test
    fun upgradeToFixedTimeDeductsCostAndCyclesAutomatically() {
        val cost = baseSession.config.costFixedTimeSignal
        val funded = baseSession.copy(
            inventory = baseSession.inventory.copy(currency = cost.toFloat() + 10f),
        )

        val outcome = applyPlayerAction(
            PlayerAction.UpgradeSignalTier(manualId, SignalTierType.FIXED_TIME),
            funded,
        )

        // Tier becomes the automatic FixedTime signal (equal split by default).
        assertIs<SignalTier.FixedTime>(outcome.state.intersectionControl[manualId]!!.signalTier)
        // Cost was deducted from the wallet.
        assertEquals(10f, outcome.state.inventory.currency)
        // A purchase confirmation is surfaced to the UI.
        val feedback = assertIs<UserFeedback.UpgradePurchased>(outcome.feedback)
        assertEquals(cost, feedback.cost)
    }

    @Test
    fun upgradeWithInsufficientCurrencyLeavesStateUnchangedAndReportsError() {
        // baseSession starts with currency = 0f, below costFixedTimeSignal.
        val outcome = applyPlayerAction(
            PlayerAction.UpgradeSignalTier(manualId, SignalTierType.FIXED_TIME),
            baseSession,
        )

        assertSame(baseSession, outcome.state)
        assertIs<UserFeedback.ValidationError>(outcome.feedback)
    }

    @Test
    fun skippingTierLevelsIsRejected() {
        val funded = baseSession.copy(
            inventory = baseSession.inventory.copy(currency = 10_000f),
        )

        // CAMERA is two steps above ManualControl — not reachable in one upgrade.
        val outcome = applyPlayerAction(
            PlayerAction.UpgradeSignalTier(manualId, SignalTierType.CAMERA),
            funded,
        )

        assertSame(funded, outcome.state)
        assertIs<UserFeedback.ValidationError>(outcome.feedback)
    }

    @Test
    fun advancePhaseProducesNoFeedback() {
        val multiPhaseId = baseSession.intersectionControl.keys.first { id ->
            (baseSession.city.topology.intersections[id]?.phases?.size ?: 0) > 1
        }
        val outcome = applyPlayerAction(PlayerAction.AdvancePhase(multiPhaseId), baseSession)
        assertNull(outcome.feedback)
        assertTrue(outcome.state.signalOutput[multiPhaseId] != baseSession.signalOutput[multiPhaseId])
    }
}
