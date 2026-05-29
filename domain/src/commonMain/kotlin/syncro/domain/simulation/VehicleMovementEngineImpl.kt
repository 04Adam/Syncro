package syncro.domain.simulation

import kotlin.random.Random
import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId
import syncro.domain.city.IntersectionId
import syncro.domain.city.TopologyGraph
import syncro.domain.city.VehicleId
import syncro.domain.persistence.SessionState
import syncro.domain.traffic.IntersectionPhaseState
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState

class VehicleMovementEngineImpl(
    private val config: BalanceConfig,
    private val logger: GameLogger,
) : VehicleMovementEngine {

    private val vMaxInt: Int = config.vMax.toInt()

    override fun tick(state: SessionState, topology: TopologyGraph, random: Random): SessionState {
        // FR-012 (pre-pass): park any Moving vehicle whose current position is its destination
        // entrance cell. One tick visible as Moving at the entrance before removal from occupancy.
        val stateAfterArrivals = parkArrivals(state, topology)

        // Advance signal phase counters for all intersections and persist in state.
        val stateWithPhases = advanceIntersectionPhases(stateAfterArrivals, topology)

        val movingVehicles = stateWithPhases.vehicles.filter { it.state is VehicleState.Moving }
        if (movingVehicles.isEmpty()) return stateWithPhases

        // FR-007: cell occupancy snapshot from tick N-1; every NS decision reads only this map.
        val occupancy = HashSet<CellPos>(movingVehicles.size * 2)
        for (v in movingVehicles) occupancy += (v.state as VehicleState.Moving).position

        // Collision matrix: set of intersection-path EdgeIds that currently have a vehicle on them.
        val occupiedPaths = buildOccupiedIntersectionPaths(occupancy, topology)

        // Compute each vehicle's intended outcome (gap → NS rules → tentative new position).
        val intents = HashMap<VehicleId, MoveIntent>(movingVehicles.size * 2)
        for (v in movingVehicles) {
            intents[v.id] = computeIntent(v, occupancy, occupiedPaths, stateWithPhases.intersectionPhaseStates, topology, random)
        }

        // FR-006: output-node conflict resolution — when ≥ 2 vehicles target the same new CellPos,
        // the lowest VehicleId.value proceeds; the rest stay put with velocity = 0.
        val winners = resolveConflicts(intents)

        val updated = stateWithPhases.vehicles.map { v ->
            val intent = intents[v.id] ?: return@map v
            val moving = v.state as VehicleState.Moving
            if (v.id in winners) applyMove(v, moving, intent) else loseConflict(v, moving)
        }
        return stateWithPhases.copy(vehicles = updated)
    }

    /** Advance phase counters for every intersection in the topology by one tick. */
    private fun advanceIntersectionPhases(
        state: SessionState,
        topology: TopologyGraph,
    ): SessionState {
        if (topology.intersections.isEmpty()) return state
        val current = state.intersectionPhaseStates
        val updated = buildMap<IntersectionId, IntersectionPhaseState> {
            for ((id, intersection) in topology.intersections) {
                val phases = intersection.phases
                if (phases.isEmpty()) continue
                val cs = current[id] ?: IntersectionPhaseState()
                val newElapsed = cs.phaseElapsedTicks + 1
                val phaseDuration = phases[cs.currentPhaseIndex].greenDurationTicks
                if (newElapsed >= phaseDuration) {
                    put(id, IntersectionPhaseState(
                        currentPhaseIndex = (cs.currentPhaseIndex + 1) % phases.size,
                        phaseElapsedTicks = 0,
                    ))
                } else {
                    put(id, IntersectionPhaseState(cs.currentPhaseIndex, newElapsed))
                }
            }
        }
        return state.copy(intersectionPhaseStates = updated)
    }

    /** Returns the set of internal-path EdgeIds that currently have a vehicle on them. */
    private fun buildOccupiedIntersectionPaths(
        occupancy: Set<CellPos>,
        topology: TopologyGraph,
    ): Set<EdgeId> {
        val result = HashSet<EdgeId>()
        for (pos in occupancy) {
            if (topology.edges[pos.edgeId]?.isIntersectionPath == true) result.add(pos.edgeId)
        }
        return result
    }

    /** Park any Moving vehicle already sitting on its destination entrance cell. */
    private fun parkArrivals(state: SessionState, topology: TopologyGraph): SessionState {
        var changed = false
        val updated = state.vehicles.map { v ->
            val moving = v.state as? VehicleState.Moving ?: return@map v
            if (moving.position != v.currentDestination) return@map v
            val buildingId = topology.entranceMap[moving.position] ?: return@map v
            changed = true
            logger.log(GameLogEvent.DestinationReached(v.id, buildingId))
            v.copy(state = VehicleState.Parked(buildingId, dwellRemainingTicks = 0))
        }
        return if (changed) state.copy(vehicles = updated) else state
    }

    /** Apply the four NS steps from FR-002 and pick the vehicle's tentative destination cell. */
    private fun computeIntent(
        vehicle: Vehicle,
        occupancy: Set<CellPos>,
        occupiedPaths: Set<EdgeId>,
        phaseStates: Map<IntersectionId, IntersectionPhaseState>,
        topology: TopologyGraph,
        random: Random,
    ): MoveIntent {
        val moving = vehicle.state as VehicleState.Moving

        val gap = computeGap(moving, vehicle.currentDestination, occupancy, occupiedPaths, phaseStates, topology)

        var v = moving.velocity
        if (v < vMaxInt && gap > v) v++                                       // 1. Acceleration
        if (gap <= v) v = gap                                                 // 2. Braking
        // 3. Dawdling — skip when step 2 forced v = gap (braking regime): a further -1 would
        // stop the vehicle one cell short of the car ahead, creating the one-cell queue gap
        // (Bug 2). Only dawdle when gap > v, i.e., the car has slack it can safely give up.
        if (v > 0 && v < gap && random.nextFloat() < config.dawdlingProbability) v -= 1
        val target = advancePosition(moving.position, moving.remainingRoute, v, topology)  // 4. Movement
        return MoveIntent(target, v)
    }

    private fun resolveConflicts(intents: Map<VehicleId, MoveIntent>): Set<VehicleId> {
        val byCell = HashMap<CellPos, MutableList<VehicleId>>(intents.size)
        for ((id, intent) in intents) {
            byCell.getOrPut(intent.targetPos) { mutableListOf() }.add(id)
        }
        val winners = HashSet<VehicleId>(intents.size)
        for ((_, ids) in byCell) {
            winners += if (ids.size == 1) ids[0] else ids.minBy { it.value }
        }
        return winners
    }

    private fun applyMove(
        vehicle: Vehicle,
        moving: VehicleState.Moving,
        intent: MoveIntent,
    ): Vehicle {
        val advanced = intent.targetPos != moving.position

        // FR-001a: drop consumed edges from the head as topology nodes are crossed.
        val newRoute = if (intent.targetPos.edgeId == moving.remainingRoute.first()) {
            moving.remainingRoute
        } else {
            moving.remainingRoute.dropWhile { it != intent.targetPos.edgeId }
        }
        return vehicle.copy(
            state = VehicleState.Moving(
                position = intent.targetPos,
                velocity = intent.velocity,
                stationaryTicks = if (advanced) 0 else moving.stationaryTicks + 1,
                remainingRoute = newRoute,
                wholeRoute = moving.wholeRoute,
            ),
        )
    }

    private fun loseConflict(vehicle: Vehicle, moving: VehicleState.Moving): Vehicle =
        vehicle.copy(
            state = moving.copy(
                velocity = 0,
                stationaryTicks = moving.stationaryTicks + 1,
            ),
        )

    /**
     * Walk forward along [remainingRoute] counting unoccupied cells (T019: uses full topology
     * so intersection path edges are identified via [TopologyEdge.isIntersectionPath]).
     */
    private fun computeGap(
        moving: VehicleState.Moving,
        destination: CellPos,
        occupancy: Set<CellPos>,
        occupiedPaths: Set<EdgeId>,
        phaseStates: Map<IntersectionId, IntersectionPhaseState>,
        topology: TopologyGraph,
    ): Int {
        val route = moving.remainingRoute
        val horizon = vMaxInt + 1  // beyond vMax+1 the gap value no longer affects NS decisions
        var gap = 0
        var edgeIdx = 0
        var cell = moving.position.cell + 1

        while (gap < horizon) {
            // Cross to next edge if we've stepped off the current one.
            while (true) {
                val edgeId = route.getOrNull(edgeIdx) ?: return gap
                val edge = topology.edges[edgeId] ?: return gap
                if (cell < edge.cellCount) break
                edgeIdx++
                cell = 0
            }
            val edgeId = route[edgeIdx]
            val edge = topology.edges[edgeId]!!
            val pos = CellPos(edgeId, cell)
            // FR-004: intersection admission at cell 0 of each internal path.
            // Block entry if the signal phase is red or a conflicting path is occupied.
            if (edge.isIntersectionPath && cell == 0 && !isPathAdmitted(edgeId, occupiedPaths, phaseStates, topology)) {
                return gap
            }
            // Occupancy check must precede the destination check: a Moving vehicle already at
            // this cell blocks approach like any other obstacle. Checking destination first would
            // grant gap+1 past an occupied cell, producing a phantom two-car collision that the
            // conflict resolver resolves by freezing the approaching car (v>0 → v=0, same
            // position), causing the Hermite renderer to overshoot past the blocking vehicle.
            if (pos in occupancy) return gap
            // FR-003: destination entrance cell caps gap on the final route edge.
            if (edgeIdx == route.size - 1 && pos == destination) return gap + 1
            gap++
            cell++
        }
        return gap
    }

    /**
     * Returns true if a vehicle may enter the given intersection-path edge at cell 0.
     * Checks two conditions:
     *   1. Signal phase: the path must be in the active (green) phase.
     *   2. Collision matrix: no conflicting path may currently have a vehicle on it.
     */
    private fun isPathAdmitted(
        edgeId: EdgeId,
        occupiedPaths: Set<EdgeId>,
        phaseStates: Map<IntersectionId, IntersectionPhaseState>,
        topology: TopologyGraph,
    ): Boolean {
        val intersectionId = topology.internalPathToIntersection[edgeId]
            ?: topology.intersections.entries.firstOrNull { edgeId in it.value.internalPaths }?.key
            ?: return true
        val intersection = topology.intersections[intersectionId] ?: return true
        val phases = intersection.phases
        if (phases.isEmpty()) return true

        val phaseState = phaseStates[intersectionId] ?: IntersectionPhaseState()
        val activePhase = phases.getOrNull(phaseState.currentPhaseIndex) ?: return true
        if (edgeId !in activePhase.greenPaths) return false

        for ((a, b) in intersection.conflicts) {
            val other = if (a == edgeId) b else if (b == edgeId) a else continue
            if (other in occupiedPaths) return false
        }
        return true
    }

    /** Advance [distance] cells forward from [start] along [route], crossing edges as needed. */
    private fun advancePosition(
        start: CellPos,
        route: List<EdgeId>,
        distance: Int,
        topology: TopologyGraph,
    ): CellPos {
        if (distance == 0) return start
        var edgeIdx = 0
        var cell = start.cell + distance
        while (true) {
            val edgeId = route[edgeIdx]
            val edge = topology.edges[edgeId]
                ?: error("VehicleMovementEngine: route references missing edge $edgeId")
            if (cell < edge.cellCount) return CellPos(edgeId, cell)
            cell -= edge.cellCount
            edgeIdx++
            check(edgeIdx < route.size) {
                "VehicleMovementEngine: vehicle ran off end of route at edge ${edge.id}"
            }
        }
    }

    private data class MoveIntent(val targetPos: CellPos, val velocity: Int)
}
