package syncro.app.game

import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.GameClock
import syncro.domain.simulation.SimulationEngine

class SimulationEngineImpl(
    private val clock: GameClock,
) : SimulationEngine {

    override fun tick(current: SessionState): SessionState {
        val newTime = clock.tick()
        return current.copy(time = newTime)
    }

    override fun computeMetrics(state: SessionState): PerformanceSnapshot = PerformanceSnapshot(
        time = state.time,
        controlDelayTicks = 0f,
        avgQueueLength = 0f,
        throughputPerHour = 0f,
        avgCellOccupancyRatio = 0f,
    )

    override fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean = false
}
