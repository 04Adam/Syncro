package syncro.ui.game

import androidx.compose.ui.graphics.Color

object CityPalette {
    val Background       = Color(0xFFF5F2EB)
    val RoadSurface      = Color(0xFFDDD8CF)
    val RoadStroke       = Color(0xFFC4BFB6)
    val RoundaboutIsland = Color(0xFFB8CABA)
    val Residential      = Color(0xFFE8A090)
    val Office           = Color(0xFF8FAFC4)
    val ShoppingMall     = Color(0xFFE8C07A)
    val Garage           = Color(0xFFC4B8A8)
    val CarDealership    = Color(0xFFB8A8C8)
    // Signal-phase overlay: muted sage green matching the warm palette, 80% alpha.
    val SignalGreen      = Color(0xCC84B096)
    // Signal-tier evolution marker (hold-to-upgrade disc showing the next tier's icon).
    val TierIconBg        = Color(0xF22A2F36)  // dark rim disc (ClockRim)
    val TierIconFg        = Color(0xFFF5F2EB)  // cream glyph strokes
    val TierIconFill      = Color(0xFF84B096)  // sage "filling" sweep during a hold
    val TierIconDisabled  = Color(0xCC8B8478)  // greyed disc when the next tier is unaffordable
    val TierIconDisabledFg = Color(0xFFC4BFB6) // muted glyph on a disabled disc
    // Cycle-length clock affordance beside a FixedTime intersection marker.
    val CycleClockBg      = Color(0xF23A6B5C)  // teal disc, distinct from the dark tier badge
    val CycleClockBgActive = Color(0xFF84B096) // brighter sage while its slider editor is open
    val CycleClockFg      = Color(0xFFF5F2EB)  // cream clock glyph
    // Building entrance marker: a small white notch recessed into the building edge facing the road.
    val EntranceNotch     = Color(0xFFFAF8F2)  // soft white
}
