package syncro.domain.traffic

sealed interface SignalTier {
    data class ManualControl(val activePhaseIndex: Int = 0) : SignalTier
    data class FixedTime(val playerSplit: List<Float> = emptyList()) : SignalTier
    data object InductiveLoop : SignalTier
    data object TrafficCamera : SignalTier
}

enum class SignalTierType { MANUAL, FIXED_TIME, INDUCTIVE_LOOP, CAMERA }
