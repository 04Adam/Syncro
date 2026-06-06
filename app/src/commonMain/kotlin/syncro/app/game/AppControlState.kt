package syncro.app.game

/**
 * App-layer, GameViewModel-private aggregate for non-domain session-control state.
 *
 * Pause is flow control, not simulation state: it gates whether [GameLoop] issues
 * [syncro.domain.simulation.SimulationEngine.tick] calls and never changes domain state, so it
 * lives here rather than in [syncro.domain.persistence.SessionState]. Not persisted — a loaded
 * session always resumes un-paused.
 */
data class AppControlState(
    val isPaused: Boolean = false,
    // Future additions: speedMultiplier, etc.
)
