package syncro.app.game

import syncro.domain.city.City
import syncro.domain.city.IntersectionId
import syncro.domain.events.TrafficEvent
import syncro.domain.greenway.Greenway
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.UpgradeInventory
import syncro.domain.traffic.IntersectionControl
import syncro.domain.traffic.SignalOutput
import syncro.domain.vehicle.Vehicle

enum class Grade { S, A, B, C, D, F }

data class ScoreSummary(
    val survivedHours: Float,
    val metricGrades: Map<String, Grade>,
)

sealed interface GamePhase {
    data object Playing : GamePhase
    data object Paused : GamePhase
    data object SkippingToMorning : GamePhase
    data class GameOver(val score: ScoreSummary) : GamePhase
}

data class GameState(
    val city: City,
    val vehicles: List<Vehicle>,
    val greenways: List<Greenway>,
    val activeEvents: List<TrafficEvent>,
    val time: GameTime,
    val inventory: UpgradeInventory,
    val latestMetrics: PerformanceSnapshot,
    val metricsHistory: List<PerformanceSnapshot>,
    val score: ScoreSummary,
    val phase: GamePhase,
    val intersectionControl: Map<IntersectionId, IntersectionControl>,
    val signalOutput: Map<IntersectionId, SignalOutput>,
    val config: BalanceConfig,
)
