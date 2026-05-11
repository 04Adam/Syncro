package syncro.app.game

import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.SimulationEngine

// Phase 2 stub: advances in-game time only. All other state is returned unchanged.
// Real simulation arrives in Phase 3+ (vehicles, intersections, gridlock detection).
class SimulationEngineImpl : SimulationEngine {

    override fun tick(current: SessionState, deltaSeconds: Float): SessionState {
        if (current.time.isPaused) return current
        val effectiveDelta = deltaSeconds * current.time.speedMultiplier
        val totalHour = current.time.hourOfDay + effectiveDelta / SECONDS_PER_HOUR
        val daysAdded = (totalHour / HOURS_PER_DAY).toInt()
        val wrappedHour = totalHour - daysAdded * HOURS_PER_DAY
        val newTime = current.time.copy(
            day = current.time.day + daysAdded,
            hourOfDay = wrappedHour,
            phase = DayPhase.of(wrappedHour),
        )
        return current.copy(time = newTime)
    }

    override fun computeMetrics(state: SessionState): PerformanceSnapshot =
        PerformanceSnapshot(
            time = state.time,
            controlDelaySeconds = 0f,
            avgQueueLength = 0f,
            throughputPerHour = 0f,
            avgVolumeCapacityRatio = 0f,
        )

    override fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean = false

    private companion object {
        const val SECONDS_PER_HOUR = 3600f
        const val HOURS_PER_DAY = 24f
    }
}
