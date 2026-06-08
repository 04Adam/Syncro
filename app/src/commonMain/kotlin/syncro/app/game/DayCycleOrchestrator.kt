package syncro.app.game

import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import syncro.domain.city.BuildingType
import syncro.domain.city.CellPos
import syncro.domain.city.City
import syncro.domain.city.CityEvolution
import syncro.domain.city.CityGenerator
import syncro.domain.city.EdgeId
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GameTime
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState

class DayCycleOrchestrator(
    private val cityGenerator: CityGenerator,
    private val logger: GameLogger,
    @Suppress("UnusedPrivateProperty") private val scope: CoroutineScope,
    private val config: BalanceConfig,
    private val cityGenRandom: Random,
    private val orchestratorRandom: Random,
    initialCity: City,
) {
    internal var currentPhase: DayPhase = DayPhase.EARLY_MORNING
        private set
    private var vehicleCounter: Int = 0
    private var currentCity: City = initialCity
    private var currentDay: Int = 1
    private var _pendingEvolution: CityEvolution? = null
    private var _pendingCityForResult: City? = null
    private var pendingMorningVehicles: List<Vehicle> =
        createVehicles(config.vehicleCountBase.roundToInt(), currentCity)

    init {
        logger.log(GameLogEvent.VehiclesCreated(pendingMorningVehicles.size, currentDay))
    }

    // ── Public API ────────────────────────────────────────────────────────────

    fun onTick(time: GameTime, vehicles: List<Vehicle>): OrchestratorResult {
        val newPhase = time.phase

        // Drain any pending morning vehicles accumulated since last tick.
        val morningVehicles = pendingMorningVehicles
        pendingMorningVehicles = emptyList()
        val evolvedCity = _pendingCityForResult
        _pendingCityForResult = null

        return when {
            // Case 1: midnight crossing — enter NIGHT, force-park, generate evolution
            newPhase == DayPhase.NIGHT && currentPhase != DayPhase.NIGHT -> {
                val vehiclesToPark = vehicles.filter { it.state is VehicleState.Moving }.map { it.id }
                _pendingEvolution = cityGenerator.generateEvolution(currentCity, cityGenRandom)
                currentPhase = DayPhase.NIGHT
                OrchestratorResult(vehiclesToPark, emptyList())
            }
            // Case 2: dawn crossing — auto-endNight, emit morning vehicles
            newPhase == DayPhase.EARLY_MORNING && currentPhase == DayPhase.NIGHT -> {
                endNight()
                val created = pendingMorningVehicles
                pendingMorningVehicles = emptyList()
                OrchestratorResult(emptyList(), created)
            }
            // Case 3: daytime phase change
            newPhase != currentPhase -> {
                logger.log(GameLogEvent.DayPhaseChange(currentPhase, newPhase))
                currentPhase = newPhase
                OrchestratorResult(emptyList(), morningVehicles, newCity = evolvedCity)
            }
            // Case 4: no change (includes mid-NIGHT ticks while player manages upgrades)
            else -> {
                OrchestratorResult(emptyList(), morningVehicles, newCity = evolvedCity)
            }
        }
    }

    fun endNight(): Boolean {
        if (currentPhase != DayPhase.NIGHT) return false

        val evolution = _pendingEvolution ?: CityEvolution.empty()
        currentCity = currentCity.applyEvolution(evolution, config)
        _pendingCityForResult = currentCity
        currentDay++

        val rngFactor = 1f - config.vehicleCountRngVariance +
            orchestratorRandom.nextFloat() * 2f * config.vehicleCountRngVariance
        val count = ((config.vehicleCountBase + config.vehicleCountGrowthPerDay * currentDay) * rngFactor)
            .roundToInt()
        pendingMorningVehicles = createVehicles(count, currentCity)
        logger.log(GameLogEvent.VehiclesCreated(pendingMorningVehicles.size, currentDay))

        currentPhase = DayPhase.EARLY_MORNING
        return true
    }

    fun pendingEvolution(): CityEvolution? = _pendingEvolution

    // ── Vehicle creation ──────────────────────────────────────────────────────

    private fun createVehicles(count: Int, city: City): List<Vehicle> {
        val dealerships = city.buildings.values.filter { it.type == BuildingType.CarDealership }
        val residentials = city.buildings.values.filter { it.type == BuildingType.Residential }

        if (dealerships.isEmpty()) {
            logger.log(GameLogEvent.NoDealershipBuildingsWarning)
            return emptyList()
        }
        if (residentials.isEmpty()) {
            logger.log(GameLogEvent.NoResidentialBuildingsWarning)
            return emptyList()
        }

        val basePerBuilding = count / dealerships.size
        val remainder       = count % dealerships.size
        val result = mutableListOf<Vehicle>()

        dealerships.forEachIndexed { index, dealership ->
            val vehicleCount = basePerBuilding + if (index < remainder) 1 else 0
            repeat(vehicleCount) {
                val home     = residentials[orchestratorRandom.nextInt(residentials.size)]
                val homeCellPos = city.topology.buildingEntrancesMap[home.id]?.firstOrNull()
                    ?: DUMMY_CELL
                result += Vehicle(
                    id                 = VehicleId("v${++vehicleCounter}"),
                    homeBuilding       = home.id,
                    currentDestination = homeCellPos,
                    state              = VehicleState.Parked(dealership.id, 0),
                )
            }
        }
        return result
    }

    private companion object {
        val DUMMY_CELL = CellPos(EdgeId(""), 0)
    }
}

data class OrchestratorResult(
    val vehiclesToPark: List<VehicleId>,
    val vehiclesToCreate: List<Vehicle>,
    val newCity: City? = null,
)
