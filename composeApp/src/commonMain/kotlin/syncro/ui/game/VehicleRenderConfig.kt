package syncro.ui.game

import androidx.compose.ui.graphics.Color

object VehicleRenderConfig {
    const val ASPECT_RATIO = 2.1f
    const val CORNER_RADIUS_FRACTION = 0.2f
    const val SHADOW_OFFSET_FRACTION = 0.08f
    const val SHADOW_OPACITY = 0.35f
    const val HEADLIGHT_RADIUS_FRACTION = 0.10f
    const val SCALE_TILES = 0.32f
    val DEFAULT_COLOR = Color(0xFF4A90E2.toInt())
    const val VELOCITY_TO_TANGENT_SCALE = 1.0f
    // Radius of the 90° circular arc used for building departure/arrival animation (tile units).
    // Matches the feel of intersection turn tiles (inner radius ≈ 0.4, outer ≈ 0.6).
    const val BUILDING_ARC_RADIUS = 0.5f
    // Fraction of the 90° arc that is visible during the animation (rest is hidden by alpha=0).
    // 0.3 = show only the last 30% of the turn (27°), fading in/out over that range.
    const val BUILDING_ARC_VISIBLE_FRACTION = 0.3f
}
