package syncro.app.game

import kotlin.random.Random
import syncro.domain.city.CellPos
import syncro.domain.city.TopologyGraph
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DepartureParameters
import syncro.domain.simulation.GameClock
import syncro.domain.simulation.GameTourPhase
import syncro.domain.simulation.SimulationEngine
import syncro.domain.simulation.VehicleMovementEngine
import syncro.domain.vehicle.DepartureDecision
import syncro.domain.vehicle.VehicleDepartureScheduler
import syncro.domain.vehicle.VehicleState

class SimulationEngineImpl(
    private val clock: GameClock,
    private val orchestrator: DayCycleOrchestrator,
    private val movementEngine: VehicleMovementEngine,
    private val topology: TopologyGraph,
    private val random: Random,
    private val departureScheduler: VehicleDepartureScheduler,
) : SimulationEngine {

    private var pendingDepartures: List<DepartureDecision> = emptyList()

    override fun tick(current: SessionState): SessionState {
        val newTime = clock.tick()
        var state = current.copy(time = newTime)

        // FR-015: consume departure decisions produced on the previous tick before the scheduler runs.
        state = applyDepartures(state, pendingDepartures)
        pendingDepartures = emptyList()

        // FR-035: orchestrator runs before movement engine
        val result = orchestrator.onTick(state.time, state.vehicles)
        state = applyOrchestratorResult(state, result)

        // FR-012: schedule departures; decisions are applied at the start of the next tick.
        pendingDepartures = scheduleDepartures(state, result)

        // NS pass — newly applied departures participate with velocity = 1 (FR-013)
        state = movementEngine.tick(state, topology, random)

        return state
    }

    override fun computeMetrics(state: SessionState): PerformanceSnapshot = PerformanceSnapshot(
        time = state.time,
        controlDelayTicks = 0f,
        avgQueueLength = 0f,
        throughputPerHour = 0f,
        avgCellOccupancyRatio = 0f,
    )

    override fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean {
        val active = state.vehicles.filter { it.state is VehicleState.Moving }
        if (active.isEmpty()) return false
        val gridlocked = active.count {
            (it.state as VehicleState.Moving).stationaryTicks >= config.gridlockVehicleThresholdTicks
        }
        return gridlocked.toFloat() / active.size >= config.gridlockCityThresholdPercent
    }

    private fun applyOrchestratorResult(state: SessionState, result: OrchestratorResult): SessionState {
        val parkedIds = result.vehiclesToPark.toSet()
        val updatedExisting = if (parkedIds.isEmpty()) {
            state.vehicles
        } else {
            state.vehicles.map { v ->
                if (v.id in parkedIds && v.state is VehicleState.Moving) {
                    v.copy(state = VehicleState.Parked(buildingId = v.homeBuilding, dwellRemainingTicks = 0))
                } else {
                    v
                }
            }
        }
        return state.copy(vehicles = updatedExisting + result.vehiclesToCreate)
    }

    private fun applyDepartures(state: SessionState, decisions: List<DepartureDecision>): SessionState {
        if (decisions.isEmpty()) return state
        val byId = decisions.associateBy { it.vehicleId }
        var changed = false
        val updated = state.vehicles.map { v ->
            val decision = byId[v.id] ?: return@map v
            if (v.state !is VehicleState.Parked) return@map v
            val destEntrance = topology.buildingEntrancesMap[decision.destinationBuildingId]
                ?.firstOrNull() ?: return@map v
            changed = true
            v.copy(
                currentDestination = destEntrance,
                state = VehicleState.Moving(
                    position = decision.exitCellPos,
                    velocity = 1,
                    stationaryTicks = 0,
                    remainingRoute = decision.route,
                ),
            )
        }
        return if (changed) state.copy(vehicles = updated) else state
    }

    private fun scheduleDepartures(state: SessionState, result: OrchestratorResult): List<DepartureDecision> {
        val dayPhase = (result.newTourPhase as? GameTourPhase.DaySimulation)?.dayPhase
            ?: return emptyList()

        val departureParams = state.config.departureParamsByPhase[dayPhase]
            ?: DepartureParameters(0f)
        val typeWeights = state.config.typeWeightsByPhase[dayPhase] ?: emptyMap()

        val parkedByBuilding = state.vehicles
            .filter { it.state is VehicleState.Parked }
            .groupBy { (it.state as VehicleState.Parked).buildingId }

        // Buildings in state.city carry stale parkedVehicleCount (never mutated in place);
        // derive current counts from the live vehicle list so the scheduler's skip-check works.
        val buildingsWithCounts = state.city.buildings.mapValues { (id, b) ->
            val count = parkedByBuilding[id]?.size ?: 0
            if (count == b.parkedVehicleCount) b else b.copy(parkedVehicleCount = count)
        }

        val occupiedCells: Set<CellPos> = state.vehicles
            .filter { it.state is VehicleState.Moving }
            .mapTo(HashSet()) { (it.state as VehicleState.Moving).position }

        return departureScheduler.schedule(
            dayPhase = dayPhase,
            departureParams = departureParams,
            buildings = buildingsWithCounts,
            parkedVehiclesByBuilding = parkedByBuilding,
            topology = topology,
            typeWeights = typeWeights,
            gaussianMap = state.city.gaussianSpatialMap,
            occupiedCells = occupiedCells,
        )
    }
}
