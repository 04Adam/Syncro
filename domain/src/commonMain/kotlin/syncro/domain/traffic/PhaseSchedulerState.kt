package syncro.domain.traffic

// Internal state of the phase cycle for one intersection.
data class PhaseSchedulerState(
    val cyclePhase: Float,                            // normalised position in [0.0, 1.0)
    val currentPhaseIdx: Int = 0,                     // index of the currently active phase
    val ticksInCurrentPhase: Int = 0,                 // ticks spent in currentPhaseIdx; reset to 0 on switch
    val cameraState: CameraObservationState = CameraObservationState(),
    val inductiveLoopState: InductiveLoopCacheState = InductiveLoopCacheState(),
)

// Only meaningful for TrafficCamera tier intersections; ignored for all others.
data class CameraObservationState(
    val cachedPhaseDemand: List<Float> = emptyList(),
    val ticksSinceUpdate: Int = 0,
)

// Only meaningful for InductiveLoop tier intersections; ignored for all others.
data class InductiveLoopCacheState(
    val splitHistory: List<List<Float>> = emptyList(),  // ring buffer of raw split vectors, newest last
)
