package syncro.domain.simulation

enum class DayPhase {
    MORNING_RUSH,
    MIDDAY,
    EVENING_RUSH,
    NIGHT;

    companion object {
        // Boundaries per data-model.md: morning rush 07-09, evening rush 17-20,
        // night 20-07. All other daytime hours collapse into MIDDAY.
        fun of(hourOfDay: Float): DayPhase = when {
            hourOfDay < 7f -> NIGHT
            hourOfDay < 9f -> MORNING_RUSH
            hourOfDay < 17f -> MIDDAY
            hourOfDay < 20f -> EVENING_RUSH
            else -> NIGHT
        }
    }
}
