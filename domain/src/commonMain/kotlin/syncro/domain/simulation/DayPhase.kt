package syncro.domain.simulation

enum class DayPhase {
    EARLY_MORNING,  // 06:00–07:00
    MORNING_RUSH,   // 07:00–09:00
    MIDDAY,         // 09:00–14:00
    MIDDAY_RUSH,    // 14:00–16:00
    AFTERNOON,      // 16:00–17:00
    EVENING_RUSH,   // 17:00–21:00
    LATE_EVENING,   // 21:00–00:00
    NIGHT;          // 00:00–06:00 (upgrade window; clock runs continuously)

    companion object {
        fun of(hourOfDay: Int): DayPhase = when {
            hourOfDay < 6  -> NIGHT
            hourOfDay < 7  -> EARLY_MORNING
            hourOfDay < 9  -> MORNING_RUSH
            hourOfDay < 14 -> MIDDAY
            hourOfDay < 16 -> MIDDAY_RUSH
            hourOfDay < 17 -> AFTERNOON
            hourOfDay < 21 -> EVENING_RUSH
            hourOfDay < 24 -> LATE_EVENING
            else           -> NIGHT
        }
    }
}
