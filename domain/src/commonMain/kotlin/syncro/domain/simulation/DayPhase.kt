package syncro.domain.simulation

enum class DayPhase {
    MORNING_RUSH,  // 07:00–09:00
    MIDDAY,        // 09:00–14:00 and 16:00–17:00
    MIDDAY_RUSH,   // 14:00–16:00
    EVENING_RUSH,  // 17:00–20:00
    NIGHT;         // 20:00–07:00

    companion object {
        fun of(hourOfDay: Float): DayPhase = when {
            hourOfDay < 7f  -> NIGHT
            hourOfDay < 9f  -> MORNING_RUSH
            hourOfDay < 14f -> MIDDAY
            hourOfDay < 16f -> MIDDAY_RUSH
            hourOfDay < 17f -> MIDDAY
            hourOfDay < 20f -> EVENING_RUSH
            else            -> NIGHT
        }
    }
}
