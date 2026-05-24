package syncro.app.game

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import syncro.domain.city.CityGenerator
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.GameTourPhase
import syncro.domain.vehicle.Vehicle

class DayCycleOrchestrator(
    private val cityGenerator: CityGenerator,
    private val logger: GameLogger,
    private val scope: CoroutineScope,
    private val config: BalanceConfig,
) {
    private val _tourPhase = MutableStateFlow<GameTourPhase>(
        GameTourPhase.DaySimulation(DayPhase.EARLY_MORNING)
    )
    val tourPhase: StateFlow<GameTourPhase> = _tourPhase.asStateFlow()

    private var currentPhase: DayPhase = DayPhase.EARLY_MORNING

    fun onTick(time: GameTime, @Suppress("UNUSED_PARAMETER") vehicles: List<Vehicle>): OrchestratorResult {
        val phase = _tourPhase.value
        if (phase is GameTourPhase.DaySimulation) {
            val newPhase = DayPhase.of(time.hourOfDay.toInt())
            if (newPhase != currentPhase) {
                currentPhase = newPhase
                val updated = GameTourPhase.DaySimulation(newPhase)
                _tourPhase.value = updated
                return OrchestratorResult(updated, emptyList(), emptyList())
            }
        }
        return OrchestratorResult(phase, emptyList(), emptyList())
    }
}

data class OrchestratorResult(
    val newTourPhase: GameTourPhase,
    val vehiclesToPark: List<VehicleId>,
    val vehiclesToCreate: List<Vehicle>,
)
