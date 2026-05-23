package syncro.domain.simulation

data class GameTime(
    val day: Int,
    val tick: Int,        // ticks elapsed within the current day [0, ticksPerInGameDay)
    val hourOfDay: Float, // derived from tick; 0.0..24.0
    val phase: DayPhase,  // derived from hourOfDay
)
