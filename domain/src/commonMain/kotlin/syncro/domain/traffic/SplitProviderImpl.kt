package syncro.domain.traffic

import syncro.domain.city.EdgeId
import syncro.domain.city.IntersectionId
import syncro.domain.city.NodeId
import syncro.domain.city.TopologyGraph
import syncro.domain.city.TopologyIntersection
import syncro.domain.persistence.SessionState

class SplitProviderImpl : SplitProvider {

    override fun compute(
        state: SessionState,
        topology: TopologyGraph,
        approachQueues: Map<NodeId, List<QueueEntry>>,
    ): Map<IntersectionId, SplitOutput> {
        return buildMap {
            for ((iid, control) in state.intersectionControl) {
                val intersection = topology.intersections[iid] ?: continue
                val schedulerState = state.phaseSchedulerState[iid] ?: continue
                put(iid, computeForIntersection(intersection, control, schedulerState, state, approachQueues))
            }
        }
    }

    private fun computeForIntersection(
        intersection: TopologyIntersection,
        control: IntersectionControl,
        schedulerState: PhaseSchedulerState,
        state: SessionState,
        approachQueues: Map<NodeId, List<QueueEntry>>,
    ): SplitOutput {
        val phases = intersection.phases
        val n = phases.size
        return when (val tier = control.signalTier) {
            is SignalTier.ManualControl -> {
                val split = List(n) { i -> if (i == tier.activePhaseIndex) 1f else 0f }
                SplitOutput(Int.MAX_VALUE / 2, split, schedulerState.cameraState, schedulerState.inductiveLoopState)
            }
            is SignalTier.FixedTime -> {
                val split = if (tier.playerSplit.isNotEmpty()) tier.playerSplit else equalSplit(n)
                SplitOutput(control.cycleLength, split, schedulerState.cameraState, schedulerState.inductiveLoopState)
            }
            SignalTier.InductiveLoop -> {
                val rawSplit = fairShareSplit(
                    phases,
                    pathDemand(intersection, approachQueues) { cnt -> if (cnt > 0) 1f else 0f },
                )
                val history = schedulerState.inductiveLoopState.splitHistory
                val newHistory = (history + listOf(rawSplit)).takeLast(state.config.inductiveLoopHistorySize)
                val smoothedSplit = normalizeSplit(averageSplits(newHistory, n), n)
                SplitOutput(
                    control.cycleLength,
                    smoothedSplit,
                    schedulerState.cameraState,
                    InductiveLoopCacheState(splitHistory = newHistory),
                )
            }
            SignalTier.TrafficCamera -> {
                val (phaseDemand, newCameraState) = cameraUpdate(
                    intersection, approachQueues,
                    schedulerState.cameraState, state.config.trafficCameraUpdateIntervalTicks,
                )
                SplitOutput(control.cycleLength, normalizeSplit(phaseDemand, n), newCameraState, schedulerState.inductiveLoopState)
            }
        }
    }

    private fun pathDemand(
        intersection: TopologyIntersection,
        approachQueues: Map<NodeId, List<QueueEntry>>,
        demandFn: (Int) -> Float,
    ): Map<EdgeId, Float> {
        val queuedByPath = intersection.inputs.values
            .flatMap { nodeId -> approachQueues[nodeId].orEmpty() }
            .groupingBy { it.intendedInternalPath }
            .eachCount()
        return intersection.internalPaths.associateWith { p -> demandFn(queuedByPath[p] ?: 0) }
    }

    private fun fairShareSplit(phases: List<SignalPhase>, pathDemand: Map<EdgeId, Float>): List<Float> {
        val pathPhaseCount = mutableMapOf<EdgeId, Int>()
        for (phase in phases) for (p in phase.greenPaths) pathPhaseCount[p] = (pathPhaseCount[p] ?: 0) + 1

        val phaseDemand = phases.map { phase ->
            phase.greenPaths.sumOf { p ->
                ((pathDemand[p] ?: 0f) / (pathPhaseCount[p] ?: 1).toFloat()).toDouble()
            }.toFloat()
        }
        return normalizeSplit(phaseDemand, phases.size)
    }

    private fun averageSplits(history: List<List<Float>>, n: Int): List<Float> {
        if (history.isEmpty()) return equalSplit(n)
        val sum = FloatArray(n)
        for (split in history) for (i in 0 until n) sum[i] += split[i]
        return sum.map { it / history.size }
    }

    private fun cameraUpdate(
        intersection: TopologyIntersection,
        approachQueues: Map<NodeId, List<QueueEntry>>,
        cameraState: CameraObservationState,
        updateInterval: Int,
    ): Pair<List<Float>, CameraObservationState> {
        val needsRefresh = cameraState.cachedPhaseDemand.isEmpty() ||
            cameraState.ticksSinceUpdate >= updateInterval - 1

        return if (needsRefresh) {
            val pathDemand = pathDemand(intersection, approachQueues) { cnt -> cnt.toFloat() }
            val pathPhaseCount = mutableMapOf<EdgeId, Int>()
            for (phase in intersection.phases) for (p in phase.greenPaths) pathPhaseCount[p] = (pathPhaseCount[p] ?: 0) + 1
            val freshPhaseDemand = intersection.phases.map { phase ->
                phase.greenPaths.sumOf { p ->
                    ((pathDemand[p] ?: 0f) / (pathPhaseCount[p] ?: 1).toFloat()).toDouble()
                }.toFloat()
            }
            freshPhaseDemand to CameraObservationState(
                cachedPhaseDemand = freshPhaseDemand,
                ticksSinceUpdate = 0,
            )
        } else {
            cameraState.cachedPhaseDemand to cameraState.copy(
                ticksSinceUpdate = cameraState.ticksSinceUpdate + 1,
            )
        }
    }

    private fun normalizeSplit(phaseDemand: List<Float>, n: Int): List<Float> {
        val total = phaseDemand.sum()
        return if (total == 0f) equalSplit(n) else phaseDemand.map { it / total }
    }

    private fun equalSplit(n: Int): List<Float> = List(n) { 1f / n }
}
