package syncro.domain.traffic

import syncro.domain.city.TopologyIntersection
import kotlin.math.roundToInt

class PhaseSchedulerImpl : PhaseScheduler {

    override fun tick(
        intersection: TopologyIntersection,
        cycleLength: Int,
        split: List<Float>,
        state: PhaseSchedulerState,
    ): Pair<PhaseSchedulerState, SignalOutput> {
        val phases = intersection.phases
        val newCyclePhase = (state.cyclePhase + 1f / cycleLength) % 1f
        val newState = state.copy(cyclePhase = newCyclePhase)

        if (phases.size == 1) {
            return newState to SignalOutput(phases[0], phases[0], Int.MAX_VALUE)
        }

        val boundaries = cumulativeBoundaries(split)
        val currentIdx = indexOfPhaseAt(newCyclePhase, boundaries)
        val nextIdx = (currentIdx + 1) % phases.size

        val nextBoundary = boundaries[currentIdx + 1]
        val nextPhaseIn = ((nextBoundary - newCyclePhase) * cycleLength).roundToInt().coerceAtLeast(0)

        val output = SignalOutput(
            currentPhase = phases[currentIdx],
            nextPhase    = phases[nextIdx],
            nextPhaseIn  = nextPhaseIn,
        )
        return newState to output
    }

    // Builds [0.0, split[0], split[0]+split[1], ..., 1.0] — size phases.size+1.
    private fun cumulativeBoundaries(split: List<Float>): List<Float> {
        val result = ArrayList<Float>(split.size + 1)
        result.add(0f)
        var sum = 0f
        for (s in split) {
            sum += s
            result.add(sum)
        }
        return result
    }

    // Returns the largest i in 0..phases.size-1 such that boundaries[i] <= cyclePhase.
    // Zero-width boundary windows (split[i]=0) are skipped naturally because their
    // boundaries[i] == boundaries[i+1], so the next i still satisfies <= cyclePhase.
    private fun indexOfPhaseAt(cyclePhase: Float, boundaries: List<Float>): Int {
        var idx = 0
        for (i in 1 until boundaries.size - 1) {
            if (boundaries[i] <= cyclePhase) idx = i else break
        }
        return idx
    }
}
