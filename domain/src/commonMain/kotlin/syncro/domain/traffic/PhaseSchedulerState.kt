package syncro.domain.traffic

// Internal state of the phase cycle for one intersection.
data class PhaseSchedulerState(
    val cyclePhase: Float,                            // normalised position in [0.0, 1.0)
    val cameraState: CameraObservationState = CameraObservationState(),
)

// Only meaningful for TrafficCamera tier intersections; ignored for all others.
data class CameraObservationState(
    val cachedPhaseDemand: List<Float> = emptyList(),
    val ticksSinceUpdate: Int = 0,
)
