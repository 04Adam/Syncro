package syncro.ui.game

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import syncro.domain.traffic.SignalTierType

// Signal-tier glyphs translated from the SignalTiers SVG icon set (64×64 viewBox). Each icon is the
// dark "ClockRim" disc plus cream strokes; we render the disc as the affordance marker and draw the
// glyph on top, scaled so the SVG's r=32 background circle maps exactly onto the disc radius.

// Maps a point in the icon's 64-space onto world space and draws the cream glyph strokes. `s` is the
// per-unit scale (discRadius / 32) so a stroke-width of w in the SVG renders as w * s.
private class TierGlyph(
    val ds: DrawScope,
    val center: Offset,
    val s: Float,
    val color: Color,
) {
    private val dash = PathEffect.dashPathEffect(floatArrayOf(4f * s, 4f * s))

    private fun p(x: Float, y: Float) = Offset(center.x + (x - 32f) * s, center.y + (y - 32f) * s)

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, w: Float, dashed: Boolean = false) {
        ds.drawLine(
            color = color,
            start = p(x1, y1),
            end = p(x2, y2),
            strokeWidth = w * s,
            cap = StrokeCap.Round,
            pathEffect = if (dashed) dash else null,
        )
    }

    fun ring(cx: Float, cy: Float, r: Float, w: Float) =
        ds.drawCircle(color, r * s, p(cx, cy), style = Stroke(w * s))

    fun dot(cx: Float, cy: Float, r: Float) = ds.drawCircle(color, r * s, p(cx, cy))

    fun roundRect(x: Float, y: Float, w: Float, h: Float, radius: Float, stroke: Float) =
        ds.drawRoundRect(
            color = color,
            topLeft = p(x, y),
            size = Size(w * s, h * s),
            cornerRadius = CornerRadius(radius * s),
            style = Stroke(stroke * s),
        )

    // Quadratic Bézier arc (one control point), e.g. the loop sensor's EM detection arcs.
    fun arc(x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float, w: Float) {
        val a = p(x0, y0)
        val c = p(cx, cy)
        val b = p(x1, y1)
        val path = Path().apply {
            moveTo(a.x, a.y)
            quadraticTo(c.x, c.y, b.x, b.y)
        }
        ds.drawPath(path, color, style = Stroke(w * s, cap = StrokeCap.Round))
    }

    // The closed fingertip-capsule outline of the ManualControl "tap" glyph (rounded top, straight
    // sides, rounded bottom), traced in icon space from the SVG path.
    fun fingerOutline(w: Float) {
        val path = Path().apply {
            val start = p(25f, 14f)
            moveTo(start.x, start.y)
            quad(25f, 7f, 32f, 7f)    // rounded top-left → tip
            quad(39f, 7f, 39f, 14f)   // tip → top-right
            p(39f, 37f).let { lineTo(it.x, it.y) } // straight right side
            quad(39f, 44f, 32f, 44f)  // rounded bottom-right → base
            quad(25f, 44f, 25f, 37f)  // base → bottom-left
            close()                   // straight left side back to start
        }
        ds.drawPath(path, color, style = Stroke(w * s, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    private fun Path.quad(cx: Float, cy: Float, x: Float, y: Float) {
        val c = p(cx, cy)
        val e = p(x, y)
        quadraticTo(c.x, c.y, e.x, e.y)
    }
}

// Draws a signal-tier marker: the dark disc, an optional bottom-up "filling" sweep that tracks a
// hold gesture's progress, and the glyph of the intersection's *current* tier on top. `enabled` greys
// the disc when it cannot be upgraded right now.
internal fun DrawScope.drawTierMarker(
    center: Offset,
    discRadius: Float,
    tier: SignalTierType,
    progress: Float,
    enabled: Boolean,
) {
    val bg = if (enabled) CityPalette.TierIconBg else CityPalette.TierIconDisabled
    val fg = if (enabled) CityPalette.TierIconFg else CityPalette.TierIconDisabledFg

    drawCircle(bg, discRadius, center)

    if (enabled && progress > 0f) {
        // Liquid fill rising from the bottom of the disc as the hold progresses.
        val fillTop = center.y + discRadius - progress * 2f * discRadius
        clipRect(
            left = center.x - discRadius,
            top = fillTop,
            right = center.x + discRadius,
            bottom = center.y + discRadius,
        ) {
            drawCircle(CityPalette.TierIconFill, discRadius, center)
        }
    }

    val g = TierGlyph(this, center, discRadius / 32f, fg)
    when (tier) {
        SignalTierType.MANUAL -> g.drawTap()
        SignalTierType.FIXED_TIME -> g.drawClock()
        SignalTierType.INDUCTIVE_LOOP -> g.drawLoop()
        SignalTierType.CAMERA -> g.drawCamera()
    }
}

// Draws the standalone cycle-length affordance: the same dark disc as the tier marker with a clock
// glyph, used beside automatic intersections. Tapping it opens the cycle-length slider (gesture lives
// in GameScreen). `enabled` is reserved for parity with drawTierMarker; the cycle control is always
// usable, so callers pass true.
internal fun DrawScope.drawCycleLengthMarker(
    center: Offset,
    discRadius: Float,
    enabled: Boolean = true,
) {
    val bg = if (enabled) CityPalette.TierIconBg else CityPalette.TierIconDisabled
    val fg = if (enabled) CityPalette.TierIconFg else CityPalette.TierIconDisabledFg
    drawCircle(bg, discRadius, center)
    TierGlyph(this, center, discRadius / 32f, fg).drawClock()
}

private fun TierGlyph.drawTap() {
    fingerOutline(2.5f)                      // tapping fingertip
    line(26f, 27f, 38f, 27f, 1.5f)           // knuckle crease
    dot(32f, 52f, 2.5f)                      // contact point
    arc(24f, 52f, 32f, 58f, 40f, 52f, 2f)    // tap ripple
    arc(18f, 50f, 32f, 61f, 46f, 50f, 1.5f)  // tap ripple
}

private fun TierGlyph.drawClock() {
    ring(32f, 32f, 20f, 2.5f)               // clock face
    line(32f, 14f, 32f, 19f, 2.5f)          // tick 12
    line(50f, 32f, 45f, 32f, 2.5f)          // tick 3
    line(32f, 50f, 32f, 45f, 2.5f)          // tick 6
    line(14f, 32f, 19f, 32f, 2.5f)          // tick 9
    line(32f, 32f, 44f, 32f, 3.2f)          // hour hand → 3
    line(32f, 32f, 32f, 19f, 2.5f)          // minute hand → 12
    dot(32f, 32f, 2.8f)                      // hub
}

private fun TierGlyph.drawLoop() {
    line(18f, 8f, 18f, 56f, 2.5f)           // road edge
    line(46f, 8f, 46f, 56f, 2.5f)           // road edge
    line(32f, 10f, 32f, 22f, 1.5f, dashed = true)
    line(32f, 42f, 32f, 54f, 1.5f, dashed = true)
    roundRect(20f, 25f, 24f, 18f, 1.5f, 2.2f) // pavement cut
    roundRect(25f, 29f, 14f, 10f, 1f, 1.5f)   // inner coil
    arc(23f, 24f, 32f, 16f, 41f, 24f, 2f)     // EM arc
    arc(19f, 21f, 32f, 11f, 45f, 21f, 1.5f)   // EM arc
}

private fun TierGlyph.drawCamera() {
    line(27f, 8f, 37f, 8f, 2f)              // mount bracket
    line(32f, 8f, 32f, 12f, 2f)
    roundRect(14f, 12f, 36f, 22f, 3.5f, 2.5f) // body
    ring(32f, 23f, 7f, 2.5f)                // lens
    ring(32f, 23f, 3.5f, 1.5f)              // aperture
    line(14f, 34f, 10f, 53f, 1.5f)          // FOV
    line(50f, 34f, 54f, 53f, 1.5f)          // FOV
    dot(19f, 46f, 3f)                       // counted car
    dot(32f, 49f, 3f)
    dot(45f, 46f, 3f)
}
