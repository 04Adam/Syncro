# Contract: SimulationEngine

**Layer boundary**: `domain` (defines interface) ← `app` (implements)
**Module**: `domain/src/commonMain/kotlin/syncro/domain/simulation/`

## Purpose

`SimulationEngine` is the pure-domain interface for advancing simulation state by one tick.
The `app` layer owns the implementation (`SimulationEngineImpl`); the `domain` layer owns
only the interface and the `GameState` types it returns. This inversion keeps domain logic
testable without instantiating app-layer infrastructure.

## Interface

```kotlin
interface SimulationEngine {

    /**
     * Advance the simulation by [deltaSeconds] in-game seconds.
     * Returns the new immutable GameState snapshot.
     * Must complete in ≤ 8 ms wall-clock time on the reference machine.
     * Must be called from Dispatchers.Default only.
     */
    fun tick(current: SessionState, deltaSeconds: Float): SessionState

    /**
     * Compute the PerformanceSnapshot for a given SessionState.
     * Pure function — no side effects.
     */
    fun computeMetrics(state: SessionState): PerformanceSnapshot

    /**
     * Evaluate whether the gridlock game-over condition is met.
     */
    fun isGridlocked(state: SessionState, config: BalanceConfig): Boolean
}
```

## Constraints

- `tick()` MUST be a pure function given the same `SessionState` and `Random` seed.
- `tick()` MUST NOT perform I/O, network calls, or blocking operations.
- All randomness MUST be sourced from the injected `Random` instance stored in `SessionState`.
- `tick()` MUST NOT mutate its input; it returns a new `SessionState`.

## Test contract

```kotlin
// Determinism test (required by Constitution V)
val state0 = initialState(seed = 42L)
val stateA = engine.tick(state0, 1.0f)
val stateB = engine.tick(state0, 1.0f)
assert(stateA == stateB)
```
