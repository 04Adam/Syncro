package syncro.domain.metrics

import syncro.domain.simulation.GameTime

data class PerformanceSnapshot(
    val time: GameTime,
    val controlDelaySeconds: Float,
    val avgQueueLength: Float,
    val throughputPerHour: Float,
    val avgVolumeCapacityRatio: Float,
)
