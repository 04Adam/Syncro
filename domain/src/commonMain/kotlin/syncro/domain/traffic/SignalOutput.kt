package syncro.domain.traffic

// The VME-facing signal data for one intersection. Produced by PhaseScheduler each tick.
data class SignalOutput(
    val currentPhase: SignalPhase,  // direct reference to TopologyIntersection.phases[i]; stable for City lifetime
    val nextPhase: SignalPhase?,    // hint only; VME MUST NOT use for admission decisions
    val nextPhaseIn: Int,           // hint only; ticks until current phase ends (approximate)
)
