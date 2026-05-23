package syncro.domain.simulation

// Domain is speed-agnostic: one tick() = one NS model step.
// The app-layer GameLoop decides how many ticks to fire per real-world second.
interface GameClock {
    val currentTime: GameTime

    // Advance in-game time by one NS tick.
    // Increments tick by 1, wraps day when tick reaches ticksPerInGameDay,
    // and recomputes hourOfDay and phase. Returns the updated GameTime.
    fun tick(): GameTime
}
