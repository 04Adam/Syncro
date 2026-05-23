package syncro.domain.metrics

import syncro.domain.simulation.GameTime

data class PerformanceSnapshot(
    val time: GameTime,
    val controlDelayTicks: Float,       // avg ticks lost per vehicle blocked at intersections
    val avgQueueLength: Float,          // avg vehicles unable to advance across all intersections
    val throughputPerHour: Float,       // trips completed per in-game hour
    val avgCellOccupancyRatio: Float,   // avg (occupied cells / total cells) across all edges
)
