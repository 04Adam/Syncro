package syncro.domain.traffic

import syncro.domain.city.EdgeId
import syncro.domain.city.IntersectionId
import syncro.domain.city.TopologyGraph
import syncro.domain.city.TopologyIntersection
import syncro.domain.persistence.SessionState
import syncro.domain.vehicle.VehicleState

class SplitProviderImpl : SplitProvider {

    override fun compute(
        state: SessionState,
        topology: TopologyGraph,
    ): Map<IntersectionId, Triple<Int, List<Float>, CameraObservationState>> {
        val movingByEdge = vehicleCountByEdge(state)
        return buildMap {
            for ((iid, control) in state.intersectionControl) {
                val intersection = topology.intersections[iid] ?: continue
                val schedulerState = state.phaseSchedulerState[iid] ?: continue
                put(iid, computeForIntersection(intersection, control, schedulerState, state, topology, movingByEdge))
            }
        }
    }

    private fun computeForIntersection(
        intersection: TopologyIntersection,
        control: IntersectionControl,
        schedulerState: PhaseSchedulerState,
        state: SessionState,
        topology: TopologyGraph,
        movingByEdge: Map<EdgeId, Int>,
    ): Triple<Int, List<Float>, CameraObservationState> {
        val phases = intersection.phases
        val n = phases.size
        return when (val tier = control.signalTier) {
            is SignalTier.ManualControl -> {
                val split = List(n) { i -> if (i == tier.activePhaseIndex) 1f else 0f }
                Triple(Int.MAX_VALUE / 2, split, schedulerState.cameraState)
            }
            is SignalTier.FixedTime -> {
                val split = if (tier.playerSplit.isNotEmpty()) tier.playerSplit else equalSplit(n)
                Triple(control.cycleLength, split, schedulerState.cameraState)
            }
            SignalTier.InductiveLoop -> {
                val pathDemand = pathDemand(intersection, topology, movingByEdge) { cnt -> if (cnt > 0) 1f else 0f }
                Triple(control.cycleLength, fairShareSplit(phases, pathDemand), schedulerState.cameraState)
            }
            SignalTier.TrafficCamera -> {
                val (phaseDemand, newCameraState) = cameraUpdate(
                    intersection, topology, movingByEdge,
                    schedulerState.cameraState, state.config.trafficCameraUpdateIntervalTicks,
                )
                Triple(control.cycleLength, normalizeSplit(phaseDemand, n), newCameraState)
            }
        }
    }

    // Counts Moving vehicles per edge id across the whole vehicle list.
    private fun vehicleCountByEdge(state: SessionState): Map<EdgeId, Int> =
        state.vehicles
            .mapNotNull { (it.state as? VehicleState.Moving)?.position?.edgeId }
            .groupingBy { it }
            .eachCount()

    // Computes demand per internal path based on the approach arm's vehicle count.
    private fun pathDemand(
        intersection: TopologyIntersection,
        topology: TopologyGraph,
        movingByEdge: Map<EdgeId, Int>,
        demandFn: (Int) -> Float,
    ): Map<EdgeId, Float> = buildMap {
        val approachCountByArm = intersection.inputs.mapValues { (_, inputNodeId) ->
            topology.edges.values
                .filter { !it.isIntersectionPath && it.to == inputNodeId }
                .sumOf { movingByEdge[it.id] ?: 0 }
        }
        for (pathId in intersection.internalPaths) {
            val pathEdge = topology.edges[pathId] ?: continue
            val fromDir = topology.nodes[pathEdge.from]?.direction ?: continue
            val approachCount = approachCountByArm[fromDir] ?: 0
            put(pathId, demandFn(approachCount))
        }
    }

    // Fair-share attribution: phaseDemand[i] = Σ_{p in phase_i} demand(p) / |phases containing p|.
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

    // TrafficCamera: refresh per-phase demand every updateInterval ticks; cache otherwise.
    // refresh condition: cachedPhaseDemand is empty OR ticksSinceUpdate >= updateInterval - 1
    private fun cameraUpdate(
        intersection: TopologyIntersection,
        topology: TopologyGraph,
        movingByEdge: Map<EdgeId, Int>,
        cameraState: CameraObservationState,
        updateInterval: Int,
    ): Pair<List<Float>, CameraObservationState> {
        val phases = intersection.phases
        val needsRefresh = cameraState.cachedPhaseDemand.isEmpty() ||
            cameraState.ticksSinceUpdate >= updateInterval - 1

        return if (needsRefresh) {
            val pathDemand = pathDemand(intersection, topology, movingByEdge) { cnt -> cnt.toFloat() }
            val pathPhaseCount = mutableMapOf<EdgeId, Int>()
            for (phase in phases) for (p in phase.greenPaths) pathPhaseCount[p] = (pathPhaseCount[p] ?: 0) + 1

            val freshPhaseDemand = phases.map { phase ->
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
