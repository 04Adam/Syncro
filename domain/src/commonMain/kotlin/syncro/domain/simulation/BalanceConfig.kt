package syncro.domain.simulation

import kotlinx.serialization.Serializable
import syncro.domain.city.BuildingType

@Serializable
data class BalanceConfig(
    val baseTripValue: Float = 10f,
    val metricEfficiencyWeight: Float = 0.5f,
    val dailyIncomeCap: Float = 500f,
    val escalationDampeningFactor: Float = 0.8f,
    val homeReturnBonus: Float = 5.0f,
    val rushHourSpawnMultiplier: Float = 3.0f,
    val gridlockCityThresholdPercent: Float = 0.6f,
    val gridlockCityThresholdSeconds: Int = 10,
    val gridlockVehicleThresholdSecs: Int = 30,
    val vehicleDwellTimeSeconds: Int = 30,
    val newVehiclesPerNight: Int = 5,
    val rerouteThresholdSeconds: Int = 15,
    val gaussianBaseSigma: Float = 200f,
    val referenceRadius: Float = 500f,
    val gaussianSigmaToRadiusRatio: Float = 0.4f,
    val buildingTypeWeights: Map<String, Float> = defaultBuildingWeights(),
    val costFixedTimeSignal: Int = 50,
    val costInductiveLoop: Int = 150,
    val costTrafficCamera: Int = 300,
    val costPhaseSkip: Int = 100,
    val costPriorityMode: Int = 200,
    val costPatientDrivers: Int = 500,
    val costAccidentCleaningPerUse: Int = 75,
    val costSpeedLimitUpgrade: Int = 100,
)

// Keys are "${DayPhase.name}_${BuildingType simple name}". Values are first-pass
// guesses; tuned later via play-testing and balancing tasks.
fun defaultBuildingWeights(): Map<String, Float> {
    val phases = listOf("MORNING_RUSH", "MIDDAY", "EVENING_RUSH", "NIGHT")
    val types = listOf(
        BuildingType.Residential::class.simpleName!!,
        BuildingType.Office::class.simpleName!!,
        BuildingType.ShoppingMall::class.simpleName!!,
        BuildingType.MultiLevelGarage::class.simpleName!!,
        BuildingType.CarDealership::class.simpleName!!,
    )
    val weights = mapOf(
        "MORNING_RUSH" to mapOf(
            "Residential" to 0.1f, "Office" to 3.0f, "ShoppingMall" to 0.5f,
            "MultiLevelGarage" to 1.0f, "CarDealership" to 0.1f,
        ),
        "MIDDAY" to mapOf(
            "Residential" to 0.5f, "Office" to 1.0f, "ShoppingMall" to 2.0f,
            "MultiLevelGarage" to 1.0f, "CarDealership" to 0.3f,
        ),
        "EVENING_RUSH" to mapOf(
            "Residential" to 3.0f, "Office" to 0.2f, "ShoppingMall" to 1.0f,
            "MultiLevelGarage" to 1.0f, "CarDealership" to 0.1f,
        ),
        "NIGHT" to mapOf(
            "Residential" to 1.5f, "Office" to 0.05f, "ShoppingMall" to 0.1f,
            "MultiLevelGarage" to 0.5f, "CarDealership" to 0.05f,
        ),
    )
    return buildMap {
        for (phase in phases) for (type in types) {
            put("${phase}_$type", weights.getValue(phase).getValue(type))
        }
    }
}
