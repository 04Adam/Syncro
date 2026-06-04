package syncro.app.game

import kotlin.test.Test
import kotlin.test.assertIs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.IntersectionId
import syncro.domain.city.TilePos
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.PlayerAction
import syncro.domain.simulation.SimulationEngine
import syncro.domain.traffic.IntersectionAutomationRequest
import syncro.domain.traffic.SignalTierType

@OptIn(ExperimentalCoroutinesApi::class)
class GameViewModelTest {

    private val config = BalanceConfig()
    private val cityGenerator = HardCodedCityGenerator()

    // Dead-end tile at (22, 6) added by the NE cul-de-sac in HardCodedCityGenerator.
    private val deadEndId = IntersectionId(TilePos(22, 6))

    private fun buildViewModel(scope: kotlinx.coroutines.CoroutineScope): GameViewModel {
        val engine = object : SimulationEngine {
            override fun tick(current: SessionState) = current
            override fun computeMetrics(state: SessionState) = PerformanceSnapshot(
                time = state.time,
                controlDelayTicks = 0f,
                avgQueueLength = 0f,
                throughputPerHour = 0f,
                avgCellOccupancyRatio = 0f,
            )
            override fun isGridlocked(state: SessionState, config: BalanceConfig) = false
        }
        val session = initialSessionState(cityGenerator, config)
        return GameViewModel(engine, cityGenerator, session, scope)
    }

    // ── T5: Signal control actions rejected for dead-end intersections ──────────

    @Test
    fun upgradeSignalTierRejectedForDeadEnd() = runTest(UnconfinedTestDispatcher()) {
        val viewModel = buildViewModel(this)
        val received = mutableListOf<UserFeedback>()
        val collectJob = launch { viewModel.feedback.collect { received.add(it) } }

        viewModel.dispatch(PlayerAction.UpgradeSignalTier(deadEndId, SignalTierType.FIXED_TIME))

        assertIs<UserFeedback.ValidationError>(received.single())
        collectJob.cancel()
        viewModel.close()
    }

    @Test
    fun addAutomationRejectedForDeadEnd() = runTest(UnconfinedTestDispatcher()) {
        val viewModel = buildViewModel(this)
        val received = mutableListOf<UserFeedback>()
        val collectJob = launch { viewModel.feedback.collect { received.add(it) } }

        viewModel.dispatch(PlayerAction.AddAutomation(deadEndId, IntersectionAutomationRequest.PhaseSkip))

        assertIs<UserFeedback.ValidationError>(received.single())
        collectJob.cancel()
        viewModel.close()
    }

    @Test
    fun setPhaseDurationRejectedForDeadEnd() = runTest(UnconfinedTestDispatcher()) {
        val viewModel = buildViewModel(this)
        val received = mutableListOf<UserFeedback>()
        val collectJob = launch { viewModel.feedback.collect { received.add(it) } }

        viewModel.dispatch(PlayerAction.SetPhaseDuration(deadEndId, "any_phase", 60))

        assertIs<UserFeedback.ValidationError>(received.single())
        collectJob.cancel()
        viewModel.close()
    }

    @Test
    fun drawGreenwayRejectedWhenPathIncludesDeadEnd() = runTest(UnconfinedTestDispatcher()) {
        val viewModel = buildViewModel(this)
        val received = mutableListOf<UserFeedback>()
        val collectJob = launch { viewModel.feedback.collect { received.add(it) } }

        viewModel.dispatch(PlayerAction.DrawGreenway(listOf(deadEndId)))

        assertIs<UserFeedback.ValidationError>(received.single())
        collectJob.cancel()
        viewModel.close()
    }
}
