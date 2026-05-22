package syncro.domain.simulation

import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState

interface SimulationEngine {

    // Advance the simulation by one discrete Nagel–Schreckenberg tick.
    // Pure function — must complete in ≤ 8 ms on reference hardware.
    fun tick(current: SessionState): SessionState

    fun computeMetrics(state: SessionState): PerformanceSnapshot

    fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean
}
