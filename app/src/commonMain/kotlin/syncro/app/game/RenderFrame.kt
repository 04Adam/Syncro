package syncro.app.game

import syncro.domain.persistence.SessionState

/**
 * Snapshot pair passed to the render layer each frame.
 *
 * [tickIntervalNs] is the wall-clock duration (nanoseconds) between the two most recent
 * consecutive ticks, measured by [GameLoop] as `currentTickNs − prevTickNs`. It is never
 * a fixed constant — it reflects actual scheduling jitter and speed-multiplier changes.
 */
data class RenderFrame(
    val prevSnapshot: SessionState,
    val nextSnapshot: SessionState,
    /** Monotonic timestamp (ns) at which the most recent tick completed. */
    val lastTickNs: Long,
    /** Wall-clock duration (ns) between the two most recent consecutive ticks. Never 0. */
    val tickIntervalNs: Long,
)
