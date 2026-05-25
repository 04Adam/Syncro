package syncro.app.game

import kotlin.random.Random
import syncro.domain.city.TopologyGraph
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.GameClock
import syncro.domain.simulation.SimulationEngine
import syncro.domain.simulation.VehicleMovementEngine
import syncro.domain.vehicle.VehicleState

class SimulationEngineImpl(
    private val clock: GameClock,
    private val orchestrator: DayCycleOrchestrator,
    private val movementEngine: VehicleMovementEngine,
    private val topology: TopologyGraph,
    private val random: Random,
) : SimulationEngine {

    override fun tick(current: SessionState): SessionState {
        val newTime = clock.tick()
        var state = current.copy(time = newTime)

        // FR-035: orchestrator runs before movement engine
        val result = orchestrator.onTick(state.time, state.vehicles)
        state = applyOrchestratorResult(state, result)

        // NS pass — newly created vehicles participate with velocity = 1 (FR-013)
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
}
