package syncro.domain.traffic

import syncro.domain.city.TopologyIntersection
import syncro.domain.simulation.BalanceConfig
import kotlin.math.roundToInt

class PhaseSchedulerImpl(private val config: BalanceConfig) : PhaseScheduler {

    override fun tick(
        intersection: TopologyIntersection,
        cycleLength: Int,
        split: List<Float>,
        state: PhaseSchedulerState,
    ): Pair<PhaseSchedulerState, SignalOutput> {
        val phases = intersection.phases
        val newCyclePhase = (state.cyclePhase + 1f / cycleLength) % 1f

        if (phases.size == 1) {
            val newState = state.copy(cyclePhase = newCyclePhase, currentPhaseIdx = 0)
            return newState to SignalOutput(phases[0], phases[0], Int.MAX_VALUE)
        }

        val boundaries = cumulativeBoundaries(split)
        val wantedIdx = indexOfPhaseAt(newCyclePhase, boundaries)

        val minGreenTicks = (config.minGreenFraction * cycleLength).roundToInt()
        val currentSplitIsZero = split[state.currentPhaseIdx] == 0f
        val canSwitch = state.ticksInCurrentPhase >= minGreenTicks || currentSplitIsZero

        val actualIdx = if (canSwitch || wantedIdx == state.currentPhaseIdx) wantedIdx
                        else state.currentPhaseIdx

        val newTicksInPhase = if (actualIdx != state.currentPhaseIdx) 0
                              else state.ticksInCurrentPhase + 1

        val nextIdx = (actualIdx + 1) % phases.size
        val nextBoundary = boundaries[actualIdx + 1]
        val nextPhaseIn = ((nextBoundary - newCyclePhase) * cycleLength).roundToInt().coerceAtLeast(0)

        val newState = state.copy(
            cyclePhase = newCyclePhase,
            currentPhaseIdx = actualIdx,
            ticksInCurrentPhase = newTicksInPhase,
        )
        val output = SignalOutput(
            currentPhase = phases[actualIdx],
            nextPhase    = phases[nextIdx],
            nextPhaseIn  = nextPhaseIn,
        )
        return newState to output
    }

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

    private fun indexOfPhaseAt(cyclePhase: Float, boundaries: List<Float>): Int {
        var idx = 0
        for (i in 1 until boundaries.size - 1) {
            if (boundaries[i] <= cyclePhase) idx = i else break
        }
        return idx
    }
}
