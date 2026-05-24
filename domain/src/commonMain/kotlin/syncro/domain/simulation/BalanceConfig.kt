package syncro.domain.simulation

import kotlinx.serialization.Serializable
import syncro.domain.city.BuildingType

@Serializable
data class BalanceConfig(
    // Simulation granularity: ticks per in-game day (1260 = 3 ticks/in-game-minute at 21 min/day)
    val ticksPerInGameDay: Int = 1260,

    // NS physics globals (per-edge overrides deferred to a future branch)
    val vMax: Float = 5f,
    val dawdlingProbability: Float = 0.1f,

    // Economy
    val baseTripValue: Float = 10f,
    val metricEfficiencyWeight: Float = 0.5f,
    val dailyIncomeCap: Float = 500f,
    val escalationDampeningFactor: Float = 0.8f,
    val homeReturnBonus: Float = 5.0f,
    val rushHourSpawnMultiplier: Float = 3.0f,

    // Gridlock detection
    val gridlockCityThresholdPercent: Float = 0.6f,
    val gridlockCityThresholdTicks: Int = 100,
    val gridlockVehicleThresholdTicks: Int = 300,

    // Vehicle behaviour
    val vehicleDwellTimeTicks: Int = 300,
    val rerouteThresholdTicks: Int = 150,

    // City & vehicle growth (both unbounded; vehicle density must increase over time)
    val newTilesPerNight: Int = 2,
    val vehicleCountBase: Float = 20f,
    val vehicleCountGrowthPerDay: Float = 5f,
    val vehicleCountRngVariance: Float = 0.15f,

    // Spatial destination probability — Gaussian measured in tile units
    val gaussianBaseSigmaTiles: Float = 20f,
    val referenceRadiusTiles: Float = 50f,
    val gaussianSigmaToRadiusRatio: Float = 0.4f,

    // Per-building-type weights per DayPhase stored as flat map:
    // key = "${DayPhase.name}_${BuildingType simple name}"
    val buildingTypeWeights: Map<String, Float> = defaultBuildingWeights(),

    // Cell counts for road-lane and intersection-path edges (balance tuning without code changes)
    val cellsRoadStraight: Int = 3,
    val cellsRoadTurnOuter: Int = 4,
    val cellsRoadTurnInner: Int = 3,
    val cellsInternalStraight: Int = 3,
    val cellsInternalRight: Int = 3,
    val cellsInternalLeft: Int = 4,

    // Upgrade costs (in currency units)
    val costFixedTimeSignal: Int = 50,
    val costInductiveLoop: Int = 150,
    val costTrafficCamera: Int = 300,
    val costPhaseSkip: Int = 100,
    val costPriorityMode: Int = 200,
    val costPatientDrivers: Int = 500,
    val costAccidentCleaningPerUse: Int = 75,
    val costEdgeUpgrade: Int = 100,
)

fun defaultBuildingWeights(): Map<String, Float> {
    val phases = listOf("MORNING_RUSH", "MIDDAY", "MIDDAY_RUSH", "EVENING_RUSH", "NIGHT")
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
        "MIDDAY_RUSH" to mapOf(
            "Residential" to 0.3f, "Office" to 0.8f, "ShoppingMall" to 2.5f,
            "MultiLevelGarage" to 1.2f, "CarDealership" to 0.5f,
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
