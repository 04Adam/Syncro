package syncro.domain.simulation

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import syncro.domain.city.BuildingType

@Serializable
data class BalanceConfig(

    // ── Simulation ───────────────────────────────────────────────────────────

    // 480 = 2 ticks/sec × 240 sec = 4 real minutes per game day
    val ticksPerInGameDay: Int = 480,
    // Rolling-window cap on SessionState.performanceHistory. One in-game day of samples;
    // bounds memory and serialised-save size over a long session.
    val performanceHistorySize: Int = 480,

    // ── Traffic physics ──────────────────────────────────────────────────────

    // NS physics globals; per-edge overrides applied at cell-transition time.
    val vMax: Float = 5f,
    val dawdlingProbability: Float = 0.1f,
    // Speed cap on roundabout internal paths; 1 cell/tick gives exact arc-length proportionality
    // (2/4/6/8-cell paths take 2/4/6/8 ticks) and prevents artificial speed-up on long arcs.
    val vMaxRoundabout: Int = 1,

    // ── Road geometry ────────────────────────────────────────────────────────

    // Cell counts for road-lane and intersection-path edges (balance tuning without code changes)
    val cellsRoadStraight: Int = 3,
    val cellsRoadTurnOuter: Int = 3,
    val cellsRoadTurnInner: Int = 2,
    val cellsInternalStraight: Int = 3,
    val cellsInternalRight: Int = 3,
    val cellsInternalLeft: Int = 4,

    // ── Signal timing ────────────────────────────────────────────────────────

    val defaultCycleLengthTicks: Int = 60,
    // Player-editable bounds for an intersection's cycle length (PlayerAction.SetCycleLength /
    // the cycle-length slider). The reducer clamps any requested value into this inclusive range.
    val minCycleLengthTicks: Int = 20,
    val maxCycleLengthTicks: Int = 180,
    val goOnRedVelocityThreshold: Int = 7,  // TODO: bring it down to 2 when we implement vehicle lookahead slowdown
    val trafficCameraUpdateIntervalTicks: Int = 5,
    val minGreenFraction: Float = 0.10f,
    val inductiveLoopHistorySize: Int = 5,

    // ── Vehicle behaviour ────────────────────────────────────────────────────

    val vehicleDwellTimeTicks: Int = 300,
    val rerouteThresholdTicks: Int = 150,
    // Vehicle count grows unboundedly; density must increase over time.
    val vehicleCountBase: Float = 15f,
    val vehicleCountGrowthPerDay: Float = 5f,
    val vehicleCountRngVariance: Float = 0.15f,

    // ── Spatial / departure ──────────────────────────────────────────────────

    // Gaussian destination probability measured in tile units
    val gaussianBaseSigmaTiles: Float = 20f,
    val referenceRadiusTiles: Float = 50f,
    val gaussianSigmaToRadiusRatio: Float = 0.4f,

    // Per-phase departure probability (Bernoulli trial per building per tick)
    // Rush phases ≥ 3× non-rush; LATE_EVENING and NIGHT = 0.0 (FR-005, FR-006)
    val departureParamsByPhase: Map<DayPhase, DepartureParameters> = defaultDepartureParams(),

    // Per-phase building-type weights for destination selection
    // EVENING_RUSH: Residential + MultiLevelGarage combined > Office + ShoppingMall + CarDealership (FR-009)
    // @Transient: BuildingType sealed interface cannot be used as a JSON map key
    @Transient
    val typeWeightsByPhase: Map<DayPhase, Map<BuildingType, Float>> = defaultTypeWeights(),

    // ── City generation ──────────────────────────────────────────────────────

    // Initial city minimums
    val initialMinIntersections: Int = 10,
    val initialMinXIntersections: Int = 2,
    val initialMinResidential: Int = 5,
    val initialMinDealerships: Int = 1,
    val initialMinFunctional: Int = 5,

    // Max distance (in tiles) from the nearest road tile that a building tile may occupy.
    // Controls how deep building strips extend from road edges on open skeletons.
    val buildingBlockDepth: Int = 3,

    // Nightly additive growth (Int = added every night; Float = Bernoulli trial probability)
    val newIntersectionsPerNight: Int = 1,
    val newResidentialPerNight: Int = 1,
    val newOfficeProbabilityPerNight: Float = 0.5f,        // ≈ every 2 nights
    val newShoppingMallProbabilityPerNight: Float = 0.33f, // ≈ every 3 nights
    val newGarageProbabilityPerNight: Float = 0.25f,       // ≈ every 4 nights

    // Reconstruction
    val reconstructionProbabilityPerNight: Float = 0.1f,

    // ── Economy ──────────────────────────────────────────────────────────────

    val baseTripReward: Float = 10f,      // base currency earned per successful vehicle arrival
    val forceParkPenalty: Float = 0f,     // currency deducted per vehicle force-parked at end of day

    // ── Upgrade costs ────────────────────────────────────────────────────────

    val costFixedTimeSignal: Int = 50,
    val costInductiveLoop: Int = 150,
    val costTrafficCamera: Int = 300,
    val costPhaseSkip: Int = 100,
    val costPriorityMode: Int = 200,
    val costPatientDrivers: Int = 500,
    val costAccidentCleaningPerUse: Int = 75,
    val costEdgeUpgrade: Int = 100,

    // ── Gridlock detection ───────────────────────────────────────────────────

    val gridlockCityThresholdPercent: Float = 0.6f,
    val gridlockCityThresholdTicks: Int = 100,
    val gridlockVehicleThresholdTicks: Int = 300,
)

fun defaultDepartureParams(): Map<DayPhase, DepartureParameters> = mapOf(
    DayPhase.EARLY_MORNING to DepartureParameters(0.15f),
    DayPhase.MORNING_RUSH  to DepartureParameters(0.85f),
    DayPhase.MIDDAY        to DepartureParameters(0.18f),
    DayPhase.MIDDAY_RUSH   to DepartureParameters(0.74f),
    DayPhase.AFTERNOON     to DepartureParameters(0.48f),
    DayPhase.EVENING_RUSH  to DepartureParameters(0.95f),
    DayPhase.LATE_EVENING  to DepartureParameters(0.00f),
    DayPhase.NIGHT         to DepartureParameters(0.00f),
)

fun defaultTypeWeights(): Map<DayPhase, Map<BuildingType, Float>> = mapOf(
    DayPhase.EARLY_MORNING to mapOf(
        BuildingType.Residential    to 0.2f,
        BuildingType.Office         to 2.0f,
        BuildingType.ShoppingMall   to 0.3f,
        BuildingType.MultiLevelGarage to 0.8f,
        BuildingType.CarDealership  to 0.1f,
    ),
    DayPhase.MORNING_RUSH to mapOf(
        BuildingType.Residential    to 0.1f,
        BuildingType.Office         to 3.0f,
        BuildingType.ShoppingMall   to 0.5f,
        BuildingType.MultiLevelGarage to 1.0f,
        BuildingType.CarDealership  to 0.1f,
    ),
    DayPhase.MIDDAY to mapOf(
        BuildingType.Residential    to 0.5f,
        BuildingType.Office         to 1.0f,
        BuildingType.ShoppingMall   to 2.0f,
        BuildingType.MultiLevelGarage to 1.0f,
        BuildingType.CarDealership  to 0.3f,
    ),
    DayPhase.MIDDAY_RUSH to mapOf(
        BuildingType.Residential    to 0.3f,
        BuildingType.Office         to 0.8f,
        BuildingType.ShoppingMall   to 2.5f,
        BuildingType.MultiLevelGarage to 1.2f,
        BuildingType.CarDealership  to 0.5f,
    ),
    DayPhase.AFTERNOON to mapOf(
        BuildingType.Residential    to 0.8f,
        BuildingType.Office         to 0.5f,
        BuildingType.ShoppingMall   to 1.5f,
        BuildingType.MultiLevelGarage to 1.0f,
        BuildingType.CarDealership  to 0.3f,
    ),
    // FR-009: Residential (3.0) + MultiLevelGarage (1.0) = 4.0 > Office (0.2) + ShoppingMall (1.0) + CarDealership (0.1) = 1.3
    DayPhase.EVENING_RUSH to mapOf(
        BuildingType.Residential    to 3.0f,
        BuildingType.Office         to 0.2f,
        BuildingType.ShoppingMall   to 1.0f,
        BuildingType.MultiLevelGarage to 1.0f,
        BuildingType.CarDealership  to 0.1f,
    ),
    DayPhase.LATE_EVENING to mapOf(
        BuildingType.Residential    to 2.0f,
        BuildingType.Office         to 0.05f,
        BuildingType.ShoppingMall   to 0.2f,
        BuildingType.MultiLevelGarage to 0.5f,
        BuildingType.CarDealership  to 0.05f,
    ),
    DayPhase.NIGHT to mapOf(
        BuildingType.Residential    to 1.5f,
        BuildingType.Office         to 0.05f,
        BuildingType.ShoppingMall   to 0.1f,
        BuildingType.MultiLevelGarage to 0.5f,
        BuildingType.CarDealership  to 0.05f,
    ),
)
