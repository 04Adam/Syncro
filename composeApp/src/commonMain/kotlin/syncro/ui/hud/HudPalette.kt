package syncro.ui.hud

import androidx.compose.ui.graphics.Color

object HudPalette {
    val DefaultFg = Color(0xFF4A443B)
    val DiminishedFg = Color(0xFF8B8478)
    val AccentFg = Color(0xFFC2410C)

    // Positive-money green, shared by the wallet balance and the "+§reward" trip popups.
    val MoneyGreen = Color(0xFF2E9E44)

    // Clock dial surfaces and ink.
    val ClockFace = Color(0xFFE9EDF0)
    val ClockRim  = Color(0xFF2A2F36)
    val ClockInk  = Color(0xFF14181C) // notches, hour hand, centre hub

    // Rush-hour arc: the window in progress is brighter than the idle ones.
    val RushActive = Color(0xFFF26A21)
    val RushIdle   = Color(0xFFE08A3C)

    // Dark, soft halo behind HUD text so it stays legible over the city.
    val TextHalo = Color(red = 40, green = 40, blue = 40, alpha = 50)

    // Rush-hour flame gradient, bright hot root -> cooler red tip (index 0 is the
    // base circle, the last is the tip). Brightest at the base reads as fire.
    val Fire = listOf(
        Color(0xFFFFE49A), // (root)
        Color(0xFFFFB132),
        Color(0xFFFF6E16),
        Color(0xFFE5380C),
        Color(0xFFA81600), // (tip)
    )

    // Statistics graph.
    // White, slightly translucent panel so the city shows faintly through.
    val StatGraphBackground = Color(0xD9FFFFFF)
    // Statistics toggle button — same light shade, a touch more transparent than the panel.
    val StatToggleBackground = Color(0xC2FFFFFF)
    // Legend / label ink on the light panel.
    val StatGraphText = DefaultFg
    val StatGraphTextDim = DiminishedFg
    // Multi-line series palette, assigned by registry order (index 2 reuses the rush
    // accent so the queue line matches the rush-hour orange).
    val StatLines = listOf(
        Color(0xFF3B82F6), // blue
        Color(0xFF22C55E), // green
        RushActive,        // orange
        Color(0xFFA855F7), // violet
        Color(0xFFEAB308), // amber
    )
}
