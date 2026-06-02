package syncro.domain.persistence

import syncro.domain.city.City
import syncro.domain.city.IntersectionId
import syncro.domain.events.TrafficEvent
import syncro.domain.greenway.Greenway
import syncro.domain.metrics.PerformanceSnapshot
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.UpgradeInventory
import syncro.domain.traffic.IntersectionControl
import syncro.domain.traffic.PhaseSchedulerState
import syncro.domain.traffic.SignalOutput
import syncro.domain.vehicle.Vehicle

// @Serializable annotation deferred to T053 (SessionRepository): turning it on here
// would require every referenced type in the city/vehicle/traffic graph to be
// @Serializable as well, which is out of scope for type-definition tasks T006–T008.
data class SessionState(
    val city: City,
    val vehicles: List<Vehicle>,
    val greenways: List<Greenway>,
    val activeEvents: List<TrafficEvent>,
    val time: GameTime,
    val inventory: UpgradeInventory,
    val performanceHistory: List<PerformanceSnapshot>,
    val config: BalanceConfig,
    val isPaused: Boolean,
    val randomSeed: Long,
    val totalPenaltyTicks: Int,
    val savedAt: Long,
    val intersectionControl: Map<IntersectionId, IntersectionControl>,
    val signalOutput: Map<IntersectionId, SignalOutput>,
    val phaseSchedulerState: Map<IntersectionId, PhaseSchedulerState>,
)
