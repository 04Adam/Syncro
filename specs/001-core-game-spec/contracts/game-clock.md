# Contract: GameClock

**Layer boundary**: `domain` (interface) ← `app` (implementation)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

## Purpose

Abstracts in-game time so domain logic never calls `System.currentTimeMillis()` or
`System.nanoTime()`. Tests inject a `FakeGameClock` to control time deterministically.

## Interface

```kotlin
interface GameClock {
    /** Current in-game time. */
    val currentTime: GameTime

    /**
     * Advance in-game time by [realDeltaMs] wall-clock milliseconds.
     * Applies [GameTime.speedMultiplier] to convert to in-game seconds.
     * Returns the updated GameTime.
     */
    fun advance(realDeltaMs: Long): GameTime

    /** Pause in-game time. speedMultiplier is preserved for when play resumes. */
    fun pause(): GameTime

    /** Resume from pause. */
    fun resume(): GameTime

    /** Set speedMultiplier (1.0 = normal, 4.0 = skip-to-morning). */
    fun setSpeed(multiplier: Float): GameTime
}
```

## Production implementation sketch (app layer)

```kotlin
class RealGameClock(startTime: GameTime) : GameClock {
    private var _time = startTime

    override val currentTime get() = _time

    override fun advance(realDeltaMs: Long): GameTime {
        if (_time.isPaused) return _time
        val inGameDelta = (realDeltaMs / 1000f) * _time.speedMultiplier
        val newHour = (_time.hourOfDay + inGameDelta / 3600f).let {
            if (it >= 24f) it - 24f else it   // wrap at midnight
        }
        _time = _time.copy(
            hourOfDay = newHour,
            day = if (newHour < _time.hourOfDay) _time.day + 1 else _time.day,
            phase = DayPhase.of(newHour)
        )
        return _time
    }
    // ... pause/resume/setSpeed omitted for brevity
}
```

## FakeGameClock (test helper, lives in commonTest)

```kotlin
class FakeGameClock(initialTime: GameTime) : GameClock {
    override var currentTime = initialTime
        private set

    fun jumpTo(hourOfDay: Float) {
        currentTime = currentTime.copy(hourOfDay = hourOfDay, phase = DayPhase.of(hourOfDay))
    }

    override fun advance(realDeltaMs: Long): GameTime = currentTime  // no-op by default
    override fun pause() = currentTime
    override fun resume() = currentTime
    override fun setSpeed(multiplier: Float) = currentTime
}
```
