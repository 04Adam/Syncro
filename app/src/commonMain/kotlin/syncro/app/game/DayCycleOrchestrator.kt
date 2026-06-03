package syncro.app.game

import kotlin.math.roundToInt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import syncro.domain.city.BuildingType
import syncro.domain.city.CellPos
import syncro.domain.city.City
import syncro.domain.city.CityExpansion
import syncro.domain.city.CityGenerator
import syncro.domain.city.EdgeId
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.GameTourPhase
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState

class DayCycleOrchestrator(
    private val cityGenerator: CityGenerator,
    private val logger: GameLogger,
    @Suppress("UnusedPrivateProperty") private val scope: CoroutineScope,
    private val config: BalanceConfig,
    private val random: Random = Random.Default,
) {
    private val _tourPhase = MutableStateFlow<GameTourPhase>(
        GameTourPhase.DaySimulation(DayPhase.EARLY_MORNING)
    )
    val tourPhase: StateFlow<GameTourPhase> = _tourPhase.asStateFlow()

    private var currentPhase: DayPhase = DayPhase.EARLY_MORNING
    private var vehicleCounter: Int = 0
    private var currentCity: City = cityGenerator.generate(random)
    private var currentDay: Int = 1
    private var _pendingExpansion: CityExpansion? = null
    private var pendingMorningVehicles: List<Vehicle> =
        createVehicles(config.vehicleCountBase.roundToInt(), currentCity)

    // ── Public API ────────────────────────────────────────────────────────────

    fun onTick(time: GameTime, vehicles: List<Vehicle>): OrchestratorResult {
        val phase = _tourPhase.value
        if (phase !is GameTourPhase.DaySimulation) {
            return OrchestratorResult(phase, emptyList(), emptyList())
        }

        // Drain pending morning vehicles (Day 1 init or post-endNight) on any DaySimulation tick.
        val morningVehicles = pendingMorningVehicles
        pendingMorningVehicles = emptyList()

        val newPhase = DayPhase.of(time.hourOfDay.toInt())

        return when {
            newPhase == DayPhase.NIGHT && currentPhase != DayPhase.NIGHT -> {
                // Midnight crossing: force-park all in-transit vehicles, generate expansion.
                val vehiclesToPark = vehicles.filter { it.state is VehicleState.Moving }.map { it.id }
                _pendingExpansion = cityGenerator.generateExpansion(currentCity, random)
                currentPhase = DayPhase.NIGHT
                val upgraded = GameTourPhase.NightUpgrade
                _tourPhase.value = upgraded
                OrchestratorResult(upgraded, vehiclesToPark, emptyList())
            }
            newPhase != currentPhase -> {
                logger.log(GameLogEvent.DayPhaseChange(currentPhase, newPhase))
                currentPhase = newPhase
                val updated = GameTourPhase.DaySimulation(newPhase)
                _tourPhase.value = updated
                OrchestratorResult(updated, emptyList(), morningVehicles)
            }
            else -> {
                OrchestratorResult(phase, emptyList(), morningVehicles)
            }
        }
    }

    fun endNight(): Boolean {
        if (_tourPhase.value != GameTourPhase.NightUpgrade) return false

        val expansion = _pendingExpansion ?: CityExpansion.empty()
        currentCity = currentCity.revealExpansion(expansion, config)
        currentDay++

        val rngFactor = 1f - config.vehicleCountRngVariance +
            random.nextFloat() * 2f * config.vehicleCountRngVariance
        val count = ((config.vehicleCountBase + config.vehicleCountGrowthPerDay * currentDay) * rngFactor)
            .roundToInt()
        pendingMorningVehicles = createVehicles(count, currentCity)

        currentPhase = DayPhase.EARLY_MORNING
        _tourPhase.value = GameTourPhase.DaySimulation(DayPhase.EARLY_MORNING)
        return true
    }

    fun pendingExpansion(): CityExpansion? = _pendingExpansion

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
                val home     = residentials[random.nextInt(residentials.size)]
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
    val newTourPhase: GameTourPhase,
    val vehiclesToPark: List<VehicleId>,
    val vehiclesToCreate: List<Vehicle>,
)
