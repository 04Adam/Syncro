package syncro.domain.traffic

import syncro.domain.city.TopologyIntersection

interface PhaseScheduler {
    // Pure: same inputs → same output.
    fun tick(
        intersection: TopologyIntersection,
        cycleLength: Int,
        split: List<Float>,         // split[i] ∈ [0,1]; split.sum() == 1.0; one entry per phase
        state: PhaseSchedulerState,
    ): Pair<PhaseSchedulerState, SignalOutput>
}
