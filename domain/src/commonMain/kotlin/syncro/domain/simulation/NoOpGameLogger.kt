package syncro.domain.simulation

object NoOpGameLogger : GameLogger {
    override fun log(event: GameLogEvent) = Unit
}
