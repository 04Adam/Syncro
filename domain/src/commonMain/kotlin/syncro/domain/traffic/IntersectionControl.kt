package syncro.domain.traffic

data class IntersectionControl(
    val signalTier: SignalTier,
    val automations: Set<IntersectionAutomation>,
    val cycleLength: Int,
)
