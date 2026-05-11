package syncro.domain.simulation

import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState

interface SimulationEngine {

    fun tick(current: SessionState, deltaSeconds: Float): SessionState

    fun computeMetrics(state: SessionState): PerformanceSnapshot

    fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean
}
