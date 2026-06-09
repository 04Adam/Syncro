package syncro.app.game

import kotlin.random.Random
import syncro.domain.city.City
import syncro.domain.city.TopologyGraph
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.DepartureParameters
import syncro.domain.simulation.GameClock
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.SimulationEngine
import syncro.domain.simulation.TickResult
import syncro.domain.simulation.VehicleMovementEngine
import syncro.domain.traffic.IntersectionControl
import syncro.domain.traffic.PhaseScheduler
import syncro.domain.traffic.PhaseSchedulerState
import syncro.domain.traffic.SignalOutput
import syncro.domain.traffic.SignalTier
import syncro.domain.traffic.SplitProvider
import syncro.domain.traffic.computeApproachQueues
import syncro.domain.vehicle.DepartureDecision
import syncro.domain.vehicle.VehicleDepartureScheduler
import syncro.domain.vehicle.VehicleState

class SimulationEngineImpl(
    private val clock: GameClock,
    private val orchestrator: DayCycleOrchestrator,
    private val movementEngine: VehicleMovementEngine,
    topology: TopologyGraph,
    private val random: Random,
    private val departureScheduler: VehicleDepartureScheduler,
    private val splitProvider: SplitProvider,
    private val phaseScheduler: PhaseScheduler,
    private val logger: GameLogger,
) : SimulationEngine {

    private var topology: TopologyGraph = topology
    private var pendingDepartures: List<DepartureDecision> = emptyList()

    override fun tick(current: SessionState): TickResult {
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

        // Advance signal phases: SplitProvider → PhaseScheduler → updated SignalOutput
        state = advanceSignals(state)

        // NS pass — reads updated SignalOutput; newly applied departures participate with velocity = 1 (FR-013)
        val currencyBeforeMovement = state.inventory.currency
        val movementResult = movementEngine.tick(state, topology, random)
        state = movementResult.state

        // Diagnostic logging of trip arrivals lives here (not in the side-effect-free movement
        // engine). The running wallet total for CurrencyEarned is reconstructed by accumulating
        // each arrival's reward onto the pre-movement balance, in arrival order.
        var runningTotal = currencyBeforeMovement
        for (arrival in movementResult.arrivals) {
            logger.log(
                GameLogEvent.DestinationReached(
                    arrival.vehicleId,
                    arrival.buildingId,
                    arrival.perfectTravelTicks,
                    arrival.elapsedTicks,
                ),
            )
            runningTotal += arrival.reward
            logger.log(GameLogEvent.CurrencyEarned(arrival.vehicleId, arrival.reward, runningTotal))
        }

        // Record a bounded performance-history sample for this tick. Rolling window keeps the
        // serialised save and RenderFrame snapshots memory-safe over a long session.
        val sample = computeMetrics(state)
        val history = (state.performanceHistory + sample).takeLast(state.config.performanceHistorySize)
        state = state.copy(performanceHistory = history)

        return TickResult(state, movementResult.arrivals)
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

        // §6: deduct end-of-day force-park penalty. Inert at the default forceParkPenalty = 0f,
        // and emits ForceParkPenaltyApplied only once balance tuning raises the value above 0.
        val penalty = state.config.forceParkPenalty * result.vehiclesToPark.size
        val inventory = if (penalty > 0f) {
            val actualDeducted = minOf(penalty, state.inventory.currency)  // wallet floor 0
            val newTotal = state.inventory.currency - actualDeducted
            logger.log(
                GameLogEvent.ForceParkPenaltyApplied(
                    vehicleCount = result.vehiclesToPark.size,
                    totalPenalty = penalty,
                    actualDeducted = actualDeducted,
                    newTotal = newTotal,
                ),
            )
            state.inventory.copy(currency = newTotal)
        } else {
            state.inventory
        }

        var updated = state.copy(vehicles = updatedExisting + result.vehiclesToCreate, inventory = inventory)
        if (result.newCity != null) updated = applyEvolvedCity(updated, result.newCity)
        return updated
    }

    private fun applyEvolvedCity(state: SessionState, newCity: City): SessionState {
        topology = newCity.topology

        val oldIds = state.city.topology.intersections.keys
        val newControl = state.intersectionControl.toMutableMap()
        val newSignalOutput = state.signalOutput.toMutableMap()
        val newSchedulerState = state.phaseSchedulerState.toMutableMap()

        for ((id, intersection) in newCity.topology.intersections) {
            if (id in oldIds || intersection.phases.isEmpty()) continue
            newControl[id] = IntersectionControl(
                signalTier = SignalTier.ManualControl(),
                automations = emptySet(),
                cycleLength = state.config.defaultCycleLengthTicks,
            )
            newSignalOutput[id] = SignalOutput(
                currentPhase = intersection.phases[0],
                nextPhase = intersection.phases.getOrNull(1),
                nextPhaseIn = Int.MAX_VALUE,
            )
            newSchedulerState[id] = PhaseSchedulerState(cyclePhase = 0f)
        }

        return state.copy(
            city = newCity,
            intersectionControl = newControl,
            signalOutput = newSignalOutput,
            phaseSchedulerState = newSchedulerState,
        )
    }

    private fun applyDepartures(state: SessionState, decisions: List<DepartureDecision>): SessionState {
        if (decisions.isEmpty()) return state
        val byId = decisions.associateBy { it.vehicleId }
        var changed = false
        val updated = state.vehicles.map { v ->
            val decision = byId[v.id] ?: return@map v
            if (v.state !is VehicleState.Parked) return@map v
            changed = true
            v.copy(
                currentDestination = decision.destinationCellPos,
                state = VehicleState.Moving(
                    position = decision.exitCellPos,
                    velocity = 1,
                    stationaryTicks = 0,
                    remainingRoute = decision.route,
                    wholeRoute = decision.route,
                    scheduledPerfectTravelTicks = decision.scheduledPerfectTravelTicks,
                    elapsedTicks = 0,
                ),
            )
        }
        return if (changed) state.copy(vehicles = updated) else state
    }

    private fun advanceSignals(state: SessionState): SessionState {
        val approachQueues = computeApproachQueues(topology, state.vehicles)
        val splitResults = splitProvider.compute(state, topology, approachQueues)
        val intersections = state.city.topology.intersections

        val newSignalOutputs = HashMap(state.signalOutput)
        val newSchedulerStates = HashMap(state.phaseSchedulerState)

        for ((id, intersection) in intersections) {
            val splitOut = splitResults[id] ?: continue
            val schedulerState = state.phaseSchedulerState[id] ?: PhaseSchedulerState(cyclePhase = 0f)
            val (newSchedulerState, signalOutput) = phaseScheduler.tick(
                intersection,
                splitOut.cycleLength,
                splitOut.split,
                schedulerState.copy(
                    cameraState = splitOut.cameraState,
                    inductiveLoopState = splitOut.inductiveLoopState,
                ),
            )
            newSignalOutputs[id] = signalOutput
            newSchedulerStates[id] = newSchedulerState
        }

        return state.copy(signalOutput = newSignalOutputs, phaseSchedulerState = newSchedulerStates)
    }

    private fun scheduleDepartures(state: SessionState, result: OrchestratorResult): List<DepartureDecision> {
        if (state.time.phase == DayPhase.NIGHT) return emptyList()
        val dayPhase = state.time.phase

        val departureParams = state.config.departureParamsByPhase[dayPhase]
            ?: DepartureParameters(0f)
        val typeWeights = state.config.typeWeightsByPhase[dayPhase] ?: emptyMap()

        val parkedByBuilding = state.vehicles
            .filter { it.state is VehicleState.Parked }
            .groupBy { (it.state as VehicleState.Parked).buildingId }

        val occupiedCells = state.vehicles
            .filter { it.state is VehicleState.Moving }
            .mapTo(HashSet()) { (it.state as VehicleState.Moving).position }

        return departureScheduler.schedule(
            dayPhase = dayPhase,
            departureParams = departureParams,
            buildings = state.city.buildings,
            parkedVehiclesByBuilding = parkedByBuilding,
            topology = topology,
            typeWeights = typeWeights,
            gaussianMap = state.city.gaussianSpatialMap,
            occupiedCells = occupiedCells,
        )
    }
}
