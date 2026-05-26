# Contract: GameClock

**Layer boundary**: `domain` (interface) ← `app` (implementation)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

## Purpose

Abstracts in-game time so domain logic never calls `System.currentTimeMillis()` or
`System.nanoTime()`. Tests inject a `FakeGameClock` to control time deterministically.

The domain is speed-agnostic: one `tick()` call equals exactly one Nagel–Schreckenberg
model progression. The app-layer `GameLoop` decides how many ticks to fire per real-world
second — that is where speed multipliers, pause state, and real-world timing live.

## Interface

```kotlin
interface GameClock {
    /** Current in-game time. */
    val currentTime: GameTime

    /**
     * Advance in-game time by exactly one NS model progression.
     * Increments [GameTime.tick] by 1 and recomputes [GameTime.hourOfDay] and [GameTime.phase].
     * Wraps to the next day when tick reaches [BalanceConfig.ticksPerInGameDay].
     * Returns the updated GameTime.
     */
    fun tick(): GameTime
}
```

## Production implementation sketch (app layer)

```kotlin
class RealGameClock(
    startTime: GameTime,
    private val config: BalanceConfig,
) : GameClock {
    private var _time = startTime

    override val currentTime get() = _time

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
            phase = DayPhase.of(newHour),
        )
        return _time
    }
}
```

**GameLoop responsibilities** (app layer, NOT in GameClock or domain):
- Deciding real-world tick cadence (e.g. 7 ticks/sec at normal speed)
- Applying a speed multiplier (e.g. 4× ticks/sec for Skip to Morning)
- Pausing (stop calling `tick()`)

## FakeGameClock (test helper, lives in commonTest)

```kotlin
class FakeGameClock(
    initialTime: GameTime,
    private val config: BalanceConfig = BalanceConfig(),
) : GameClock {
    override var currentTime = initialTime
        private set

    override fun tick(): GameTime {
        val newTick = currentTime.tick + 1
        val (nextDay, wrappedTick) = if (newTick >= config.ticksPerInGameDay) {
            currentTime.day + 1 to 0
        } else {
            currentTime.day to newTick
        }
        val newHour = wrappedTick.toFloat() / config.ticksPerInGameDay * 24f
        currentTime = currentTime.copy(
            day = nextDay,
            tick = wrappedTick,
            hourOfDay = newHour,
            phase = DayPhase.of(newHour),
        )
        return currentTime
    }

    /** Jump directly to a specific tick without going through intermediate steps. */
    fun jumpToTick(tick: Int) {
        val hour = tick.toFloat() / config.ticksPerInGameDay * 24f
        currentTime = currentTime.copy(
            tick = tick,
            hourOfDay = hour,
            phase = DayPhase.of(hour),
        )
    }
}
```
