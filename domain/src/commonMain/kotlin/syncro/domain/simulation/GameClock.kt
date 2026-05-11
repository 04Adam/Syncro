package syncro.domain.simulation

interface GameClock {
    val currentTime: GameTime

    fun advance(realDeltaMs: Long): GameTime

    fun pause(): GameTime

    fun resume(): GameTime

    fun setSpeed(multiplier: Float): GameTime
}
