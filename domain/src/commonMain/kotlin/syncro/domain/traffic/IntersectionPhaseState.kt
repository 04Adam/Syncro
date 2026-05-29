package syncro.domain.traffic

data class IntersectionPhaseState(
    val currentPhaseIndex: Int = 0,
    val phaseElapsedTicks: Int = 0,
)
