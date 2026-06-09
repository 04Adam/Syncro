package syncro.domain.simulation

import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState

interface SimulationEngine {

    // Advance the simulation by one discrete Nagel–Schreckenberg tick.
    // Pure function — must complete in ≤ 8 ms on reference hardware.
    // Returns a TickResult: the new state plus the trip arrivals to surface as UI feedback.
    fun tick(current: SessionState): TickResult

    fun computeMetrics(state: SessionState): PerformanceSnapshot

    fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean
}
