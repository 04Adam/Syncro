package syncro.domain.traffic

sealed interface SignalTier {
    data object ManualControl : SignalTier
    data class FixedTime(val phaseDurationOverrides: Map<String, Int> = emptyMap()) : SignalTier
    data class InductiveLoop(val phaseDurationOverrides: Map<String, Int> = emptyMap()) : SignalTier
    data class TrafficCamera(val phaseDurationOverrides: Map<String, Int> = emptyMap()) : SignalTier
}

enum class SignalTierType { MANUAL, FIXED_TIME, INDUCTIVE_LOOP, CAMERA }
