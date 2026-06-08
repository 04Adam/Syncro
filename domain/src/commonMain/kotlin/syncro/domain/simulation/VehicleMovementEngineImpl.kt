package syncro.domain.simulation

import kotlin.random.Random
import syncro.domain.city.CellPos
import syncro.domain.city.IntersectionId
import syncro.domain.city.TopologyGraph
import syncro.domain.city.VehicleId
import syncro.domain.persistence.SessionState
import syncro.domain.traffic.SignalOutput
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

        val movingVehicles = stateAfterArrivals.vehicles.filter { it.state is VehicleState.Moving }
        if (movingVehicles.isEmpty()) return stateAfterArrivals

        // FR-007: cell occupancy snapshot from tick N-1; every NS decision reads only this map.
        val occupancy = HashSet<CellPos>(movingVehicles.size * 2)
        for (v in movingVehicles) occupancy += (v.state as VehicleState.Moving).position

        // Compute each vehicle's intended outcome (gap → NS rules → tentative new position).
        val intents = HashMap<VehicleId, MoveIntent>(movingVehicles.size * 2)
        for (v in movingVehicles) {
            intents[v.id] = computeIntent(v, occupancy, topology, random, stateAfterArrivals.signalOutput)
        }

        // FR-006: output-node conflict resolution — when ≥ 2 vehicles target the same new CellPos,
        // the lowest VehicleId.value proceeds; the rest stay put with velocity = 0.
        val winners = resolveConflicts(intents)

        val updated = stateAfterArrivals.vehicles.map { v ->
            val intent = intents[v.id] ?: return@map v
            val moving = v.state as VehicleState.Moving
            if (v.id in winners) applyMove(v, moving, intent) else loseConflict(v, moving)
        }
        return stateAfterArrivals.copy(vehicles = updated)
    }

    /**
     * Park any Moving vehicle already sitting on its destination entrance cell, awarding the
     * travel-time-ratio reward (§5). The wallet update happens in the same pass as the state
     * change so [SessionState] stays internally consistent.
     */
    private fun parkArrivals(state: SessionState, topology: TopologyGraph): SessionState {
        var changed = false
        var currency = state.inventory.currency
        val updated = state.vehicles.map { v ->
            val moving = v.state as? VehicleState.Moving ?: return@map v
            if (moving.position != v.currentDestination) return@map v
            val buildingId = topology.entranceMap[moving.position] ?: return@map v
            changed = true

            val perfectTicks = moving.scheduledPerfectTravelTicks
            val elapsed = moving.elapsedTicks
            // efficiency ∈ (0, 1]. perfectTicks == 0 (vehicle spawned on its destination cell) → 1.0.
            // min(…, 1.0) guards the theoretically impossible elapsed < perfect case.
            val efficiency = if (perfectTicks == 0) {
                1.0f
            } else {
                minOf(perfectTicks.toFloat() / elapsed.toFloat(), 1.0f)
            }
            val reward = config.baseTripReward * efficiency
            currency += reward

            logger.log(GameLogEvent.DestinationReached(v.id, buildingId, perfectTicks, elapsed))
            logger.log(GameLogEvent.CurrencyEarned(v.id, reward, currency))

            v.copy(state = VehicleState.Parked(buildingId, dwellRemainingTicks = 0))
        }
        return if (changed) {
            state.copy(vehicles = updated, inventory = state.inventory.copy(currency = currency))
        } else {
            state
        }
    }

    /** Apply the four NS steps from FR-002 and pick the vehicle's tentative destination cell. */
    private fun computeIntent(
        vehicle: Vehicle,
        occupancy: Set<CellPos>,
        topology: TopologyGraph,
        random: Random,
        signalOutput: Map<IntersectionId, SignalOutput>,
    ): MoveIntent {
        val moving = vehicle.state as VehicleState.Moving

        // Per-edge velocity cap: computed before the gap so the gap function can use it to
        // inject a "virtual brake point" when the route ahead enters a lower-vMax edge.
        val edgeVMax = topology.edges[moving.position.edgeId]?.maxVelocity ?: Int.MAX_VALUE
        val effectiveVMax = minOf(vMaxInt, edgeVMax)

        val gap = computeGap(moving, vehicle.currentDestination, occupancy, topology, effectiveVMax, signalOutput)

        var v = minOf(moving.velocity, effectiveVMax)                         // cap on edge entry
        if (v < effectiveVMax && gap > v) v++                                 // 1. Acceleration
        if (gap <= v) v = gap                                                 // 2. Braking
        // 3. Dawdling — skip when step 2 forced v = gap (braking regime): a further -1 would
        // stop the vehicle one cell short of the car ahead, creating the one-cell queue gap
        // (Bug 2). Only dawdle when gap > v, i.e., the car has slack it can safely give up.
        if (v > 0 && v < gap && random.nextFloat() < config.dawdlingProbability) v -= 1
        val target = advancePosition(moving.position, moving.remainingRoute, v, topology)  // 4. Movement (shared with perfectTravelTime)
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
                scheduledPerfectTravelTicks = moving.scheduledPerfectTravelTicks,
                elapsedTicks = moving.elapsedTicks + 1,
            ),
        )
    }

    private fun loseConflict(vehicle: Vehicle, moving: VehicleState.Moving): Vehicle =
        vehicle.copy(
            state = moving.copy(
                velocity = 0,
                stationaryTicks = moving.stationaryTicks + 1,
                // Conflict-losers stay Moving this tick; elapsed time counts (T-ECO-04).
                elapsedTicks = moving.elapsedTicks + 1,
            ),
        )

    /**
     * Walk forward along [remainingRoute] counting unoccupied cells (T019: uses full topology
     * so intersection path edges are identified via [TopologyEdge.isIntersectionPath]).
     *
     * [effectiveVMax] is the velocity limit on the vehicle's current edge.  When the route
     * ahead crosses into an edge with a lower [TopologyEdge.maxVelocity], the gap is capped at
     * `gap + newEdge.maxVelocity` and counting stops.  This gives the NS braking step enough
     * distance to decelerate to the new limit before entry — preventing vehicles from arriving
     * at roundabout internal paths (maxVelocity = vMaxRoundabout = 1) with high velocity and
     * skipping cells deep into the ring.
     */
    private fun computeGap(
        moving: VehicleState.Moving,
        destination: CellPos,
        occupancy: Set<CellPos>,
        topology: TopologyGraph,
        effectiveVMax: Int,
        signalOutput: Map<IntersectionId, SignalOutput>,
    ): Int {
        val route = moving.remainingRoute
        val horizon = vMaxInt + 1  // beyond vMax+1 the gap value no longer affects NS decisions
        var gap = 0
        var edgeIdx = 0
        var cell = moving.position.cell + 1
        var prevEdgeIdx = 0  // detects boundary crossings inside the loop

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

            // FR-004: intersection conflict check — applies to every cell of every internal path,
            // not just cell 0, so that stuck vehicles at mid-ring or exit positions also block
            // vehicles that would reach the same physical ring position.
            // Must precede the speed-limit boundary return so conflict detection is never bypassed.
            if (edge.isIntersectionPath) {
                val iid = topology.nodes[edge.from]?.intersectionId
                if (cell == 0) {
                    val output = iid?.let { signalOutput[it] }
                    if (output != null && edgeId !in output.currentPhase.greenPaths) {
                        // Red light. Apply go-on-red exception if vehicle is committed.
                        if (moving.velocity - gap < config.goOnRedVelocityThreshold) {
                            return gap  // stop before stop line
                        }
                        // else: committed — enters on red
                    }
                    // TODO: greenway conflict-matrix check (greenway branch)
                }
                val conflicts = iid?.let { topology.intersections[it]?.cellConflicts?.get(pos) }
                if (conflicts != null && conflicts.any { it != moving.position && it in occupancy }) {
                    return gap
                }
            }

            // Speed-limit boundary: when entering a new edge with a lower maxVelocity, allow
            // the vehicle to see only that many more cells ahead.  The NS braking step will
            // then decelerate the vehicle to the new limit before it crosses the boundary.
            if (cell == 0 && edgeIdx > prevEdgeIdx && edge.maxVelocity < effectiveVMax) {
                return minOf(gap + edge.maxVelocity, horizon)
            }
            prevEdgeIdx = edgeIdx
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

    private data class MoveIntent(val targetPos: CellPos, val velocity: Int)
}
