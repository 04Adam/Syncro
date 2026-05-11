package syncro.domain.traffic

sealed interface SignalTier {
    data object Uncontrolled : SignalTier
    data class FixedTime(val phases: List<SignalPhase>) : SignalTier
    data class InductiveLoop(val phases: List<SignalPhase>) : SignalTier
    data class TrafficCamera(val phases: List<SignalPhase>) : SignalTier
}

enum class SignalTierType { FIXED_TIME, INDUCTIVE_LOOP, CAMERA }
