package syncro.domain.simulation

data class GameTime(
    val day: Int,
    val hourOfDay: Float,
    val phase: DayPhase,
    val isPaused: Boolean,
    val speedMultiplier: Float,
)
