package syncro.ui.game

// Tunable rendering constants for vehicles. Phase 7 extends this object with the
// full visual-style set (shadow, headlights, colour) per FR-028 — for Phase 6 only
// the Hermite tangent scale and a placeholder draw scale are needed.
object VehicleRenderConfig {
    // Scales NS velocity (cells/tick) into Hermite tangent magnitude (tile units / tick).
    // Default 1.0 = neutral starting point per Decision 6 in research.md.
    const val VELOCITY_TO_TANGENT_SCALE: Float = 1.0f

    // Vehicle visual length expressed as a fraction of tile size.
    const val SCALE_TILES: Float = 0.40f
}
