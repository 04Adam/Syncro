package syncro.domain.simulation

class RealGameClock(
    startTime: GameTime,
    private val config: BalanceConfig,
) : GameClock {
    private var _time = startTime

    override val currentTime: GameTime get() = _time

    override fun tick(): GameTime {
        val newTick = _time.tick + 1
        val (nextDay, wrappedTick) = if (newTick >= config.ticksPerInGameDay) {
            _time.day + 1 to 0
        } else {
            _time.day to newTick
        }
        val newHour = wrappedTick.toFloat() / config.ticksPerInGameDay * 24f
        _time = _time.copy(
            day = nextDay,
            tick = wrappedTick,
            hourOfDay = newHour,
            phase = DayPhase.of(newHour.toInt()),
        )
        return _time
    }
}
