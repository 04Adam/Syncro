package syncro.app.game

import syncro.domain.city.City
import syncro.domain.city.Vec2
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.persistence.SessionState
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GamePhase
import syncro.domain.simulation.GameState
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.Grade
import syncro.domain.simulation.ScoreSummary
import syncro.domain.simulation.UpgradeInventory

// Phase 2 scaffolding: empty city + zeroed metrics. Real seed city lands in T015.
fun initialSessionState(
    config: BalanceConfig = BalanceConfig(),
    seed: Long = DEFAULT_SEED,
): SessionState {
    val time = GameTime(
        day = 1,
        hourOfDay = 7f,
        phase = DayPhase.MORNING_RUSH,
        isPaused = false,
        speedMultiplier = 1f,
    )
    val emptyCity = City(
        intersections = emptyMap(),
        segments = emptyMap(),
        buildings = emptyMap(),
        center = Vec2(0f, 0f),
        radius = 0f,
        day = 1,
    )
    val inventory = UpgradeInventory(
        currency = 0f,
        ownedGlobalUpgrades = emptySet(),
        intersectionUpgrades = emptyMap(),
        roadUpgrades = emptySet(),
    )
    return SessionState(
        city = emptyCity,
        vehicles = emptyList(),
        greenways = emptyList(),
        activeEvents = emptyList(),
        time = time,
        inventory = inventory,
        performanceHistory = emptyList(),
        config = config,
        randomSeed = seed,
        totalPenaltySeconds = 0,
        savedAt = 0L,
    )
}

fun initialGameState(session: SessionState = initialSessionState()): GameState {
    val snapshot = PerformanceSnapshot(
        time = session.time,
        controlDelaySeconds = 0f,
        avgQueueLength = 0f,
        throughputPerHour = 0f,
        avgVolumeCapacityRatio = 0f,
    )
    return GameState(
        city = session.city,
        vehicles = session.vehicles,
        greenways = session.greenways,
        activeEvents = session.activeEvents,
        time = session.time,
        inventory = session.inventory,
        latestMetrics = snapshot,
        metricsHistory = emptyList(),
        score = ScoreSummary(survivedHours = 0f, metricGrades = emptyMap<String, Grade>()),
        phase = GamePhase.Playing,
    )
}

private const val DEFAULT_SEED = 42L
