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
    // "+" affordance for placing an automatic signal on a manual intersection.
    val SignalPlusBg     = Color(0xF24A6B57)  // deep sage disc
    val SignalPlusFg     = Color(0xFFF5F2EB)  // cream plus glyph
    // Building entrance marker: a small white notch recessed into the building edge facing the road.
    val EntranceNotch     = Color(0xFFFAF8F2)  // soft white
}
