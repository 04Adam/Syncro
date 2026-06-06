package syncro.app.game

import syncro.domain.simulation.GameState

/**
 * Snapshot pair passed to the render layer each frame. Snapshots are [GameState] — the sole
 * simulation-data type crossing the app → ui boundary. `SessionState` MUST NOT appear here.
 *
 * [tickIntervalNs] is the wall-clock duration (nanoseconds) between the two most recent
 * consecutive ticks, measured by [GameLoop] as `currentTickNs − prevTickNs`. It is never
 * a fixed constant — it reflects actual scheduling jitter and speed-multiplier changes.
 *
 * The timing fields measure GameLoop tick cadence, NOT the moment a RenderFrame was published.
 * Only [GameLoop] (via [GameViewModel.onTick]) may write them; optimistic [GameViewModel.dispatch]
 * updates replace [nextSnapshot] only and MUST preserve the existing timing values.
 */
data class RenderFrame(
    val prevSnapshot: GameState,
    val nextSnapshot: GameState,
    /** Monotonic timestamp (ns) at which the most recent tick completed. */
    val lastTickNs: Long,
    /** Wall-clock duration (ns) between the two most recent consecutive ticks. Never 0. */
    val tickIntervalNs: Long,
)
