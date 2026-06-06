package syncro.ui.hud

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import syncro.app.game.GameViewModel
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameTime

// Rush-hour windows as [start, end) hours on the 24h day. Used to mark where the
// rush periods sit on the dial and to highlight the one currently in progress.
private val RUSH_WINDOWS: List<ClosedFloatingPointRange<Float>> =
    listOf(7f..9f, 14f..16f, 17f..21f)

// Widest phase label, used as an invisible sizer so the phase row reserves a
// fixed width and does not reflow as the phase name changes length.
private val LONGEST_PHASE_NAME: String =
    DayPhase.entries.maxByOrNull { it.displayName().length }!!.displayName()

// Dark halo behind the glyphs so the text stays legible on top of the city
// (light buildings, roads, grass) without an opaque background box.
private val TEXT_HALO =
    Shadow(color = HudPalette.TextHalo, offset = Offset.Zero, blurRadius = 5f)

/**
 * HUD clock widget. Subscribes to the game state and renders an analog clock face
 * (single hour hand) on the left, with the day number and current phase name beside it.
 *
 * While the game is paused the simulation stops advancing `GameTime`, so this
 * widget naturally freezes on the last value with no extra handling required.
 */
@Composable
fun Clock(viewModel: GameViewModel, modifier: Modifier = Modifier) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    Clock(time = renderFrame.nextSnapshot.time, modifier = modifier)
}

/** Stateless rendering of the clock for a given [GameTime]. */
@Composable
fun Clock(time: GameTime, modifier: Modifier = Modifier) {
    val clockSize = 38.dp
    MaterialTheme(typography = rememberHudTypography()) {
        Row(
            modifier = modifier
                .alpha(0.75f)
                .background(Color.Transparent, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            AnalogClock(
                hourOfDay = time.hourOfDay,
                phase = time.phase,
                modifier = Modifier.size(clockSize),
            )
            // Match the clock's height and centre the text within it, so the Phase
            // + Day block is vertically centred against the clock regardless of how
            // tall the two text lines are (the top padding is derived, not hardcoded).
            Box(
                modifier = Modifier
                    .height(clockSize)
                    .padding(start = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Column {
                    Box {
                        // Invisible sizer: reserves the width of the widest phase name.
                        Text(
                            text = LONGEST_PHASE_NAME,
                            color = Color.Transparent,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = time.phase.displayName(),
                            color = if (time.phase.isRushPhase()) {
                                HudPalette.AccentFg
                            } else {
                                HudPalette.DefaultFg
                            },
                            style = MaterialTheme.typography.labelLarge.copy(shadow = TEXT_HALO),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Text(
                        text = "Day ${time.day}",
                        color = HudPalette.DiminishedFg,
                        fontWeight = FontWeight.Normal,
                        style = MaterialTheme.typography.labelSmall.copy(shadow = TEXT_HALO),
                    )
                }
            }
        }
    }
}

/**
 * Analog clock face with a single hour hand. The rim carries 12 black notches
 * (longer/thicker at 12, 3, 6, 9; shorter in between) and small coloured stripes
 * over the arcs where the rush hours fall — the active rush window is highlighted.
 */
@Composable
private fun AnalogClock(
    hourOfDay: Float,
    phase: DayPhase,
    modifier: Modifier = Modifier,
) {
    val activeWindow = RUSH_WINDOWS.firstOrNull { hourOfDay in it }

    // Looping 0..1 clock that animates the flames while a rush window is active.
    val transition = rememberInfiniteTransition(label = "rush-fire")
    val flicker by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "flicker",
    )

    Canvas(modifier = modifier) {
        val radius = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)

        // Light face so the black notches and hand read clearly on the dark HUD.
        drawCircle(color = HudPalette.ClockFace, radius = radius, center = center)
        drawCircle(
            color = HudPalette.ClockRim,
            radius = radius,
            center = center,
            style = Stroke(width = radius * 0.08f),
        )

        // Rush-hour arcs: a continuous orange line along the rim connecting the
        // notches that span each rush window; the active window is brighter.
        // On a 12h dial the AM and PM windows land on the same positions, so we
        // only draw the half matching the current AM/PM — the stripes swap at noon.
        val isPm = hourOfDay >= 12f
        val arcRadius = radius * 0.86f
        for (window in RUSH_WINDOWS) {
            if ((window.start >= 12f) != isPm) continue
            val arcColor =
                if (window == activeWindow) HudPalette.RushActive else HudPalette.RushIdle
            val startDeg = (-90.0 + (window.start % 12f) / 12f * 360.0).toFloat()
            val sweepDeg = (window.endInclusive - window.start) / 12f * 360f
            drawArc(
                color = arcColor,
                startAngle = startDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                size = Size(arcRadius * 2f, arcRadius * 2f),
                style = Stroke(width = radius * 0.09f),
            )
        }

        // Hour notches: 12, 3, 6, 9 are major; the rest minor.
        for (i in 0 until 12) {
            //val major = i % 3 == 0
            val major = true
            val a = hourAngle(i.toFloat())
            val outer = radius * 0.86f
            val inner = if (major) radius * 0.70f else radius * 0.78f
            drawLine(
                color = HudPalette.ClockInk,
                start = center + polar(a, inner),
                end = center + polar(a, outer),
                strokeWidth = if (major) radius * 0.07f else radius * 0.03f,
                cap = StrokeCap.Round,
            )
        }

        // Single hour hand.
        val handAngle = hourAngle(hourOfDay)
        drawLine(
            color = HudPalette.ClockInk,
            start = center,
            end = center + polar(handAngle, radius * 0.55f),
            strokeWidth = radius * 0.08f,
            cap = StrokeCap.Round,
        )
        drawCircle(color = HudPalette.ClockInk, radius = radius * 0.09f, center = center)

        // Flickering flames over the active rush window.
        if (activeWindow != null) {
            drawRushFireSubtle(center, radius, activeWindow, flicker)
        }
    }
}

/**
 * Draws animated flames hugging the rim along [window]. Each emitter is a short
 * column of overlapping circles that shrink and brighten toward the tip; [t]
 * (a looping 0..1 value) drives per-emitter height and sideways sway so the fire
 * flickers.
 */
private fun DrawScope.drawRushFire(
    center: Offset,
    radius: Float,
    window: ClosedFloatingPointRange<Float>,
    t: Float,
) {
    val span = window.endInclusive - window.start
    val emitters = (span * 9f).toInt().coerceAtLeast(10)
    // Plant the roots out near the rim so the flames hide the rim while the
    // notches (which end at 0.86) stay visible below the fire.
    val baseR = radius * 0.76f
    val twoPi = (2.0 * PI).toFloat()

    val layers = HudPalette.Fire.size
    for (i in 0..emitters) {
        val hour = window.start + span * (i / emitters.toFloat())
        val a = hourAngle(hour)
        val outward = Offset(cos(a), sin(a))
        val tangent = Offset(-outward.y, outward.x)
        val phaseOff = i * 1.3f
        val wob = sin(t * twoPi + phaseOff)
        val sway = sin(t * twoPi * 1.6f + phaseOff)
        // Long flames so they reach well past the rim and hide it.
        val flameH = radius * (0.34f + 0.22f * (0.5f + 0.5f * wob))
        val base = center + outward * baseR

        // Soft warm glow behind each flame, pushed slightly outward so it does
        // not bleed down onto the notches.
        drawCircle(
            color = HudPalette.Fire[1].copy(alpha = 0.16f),
            radius = radius * 0.16f,
            center = base + outward * (radius * 0.06f),
        )

        // Many overlapping segments (more than colour stops) keep the longer
        // flame a continuous column instead of spaced-out dots. Colour is
        // interpolated along the gradient and fades out toward the tip.
        val segments = 12
        for (s in 0..segments) {
            val f = s / segments.toFloat()
            val pos = base + outward * (flameH * f) + tangent * (sway * radius * 0.06f * f)
            val gradient = f * (layers - 1)
            val lo = gradient.toInt().coerceIn(0, layers - 1)
            val hi = (lo + 1).coerceAtMost(layers - 1)
            val color = lerp(HudPalette.Fire[lo], HudPalette.Fire[hi], gradient - lo)
            drawCircle(
                color = color.copy(alpha = 1f - 0.45f * f),
                radius = radius * (0.095f - 0.07f * f),
                center = pos,
            )
        }
    }
}


private fun DrawScope.drawRushFireSubtle(
    center: Offset,
    radius: Float,
    window: ClosedFloatingPointRange<Float>,
    t: Float,
) {
    val span = window.endInclusive - window.start
    val emitters = (span * 3f).toInt().coerceAtLeast(4)
    val baseR = radius * 0.84f
    val twoPi = (2.0 * PI).toFloat()
    val layers = HudPalette.Fire.size
    for (i in 0..emitters) {
        val hour = window.start + span * (i / emitters.toFloat())
        val a = hourAngle(hour)
        val outward = Offset(cos(a), sin(a))
        val tangent = Offset(-outward.y, outward.x)
        val phaseOff = i * 1.3f
        val wob = sin(t * twoPi + phaseOff)
        val sway = sin(t * twoPi * 1.6f + phaseOff)
        val flameH = radius * (0.16f + 0.12f * (0.5f + 0.5f * wob))
        val base = center + outward * baseR
        for (j in 0 until layers) {
            val f = j / (layers - 1f)
            val pos = base + outward * (flameH * f) + tangent * (sway * radius * 0.05f * f)
            drawCircle(
                color = HudPalette.Fire[j].copy(alpha = 1f - 0.1f * f),
                radius = radius * (0.095f - 0.06f * f),
                center = pos,
            )
        }
    }
}

/** Angle (radians) for an hour position, 0 = 12 o'clock (top), increasing clockwise. */
private fun hourAngle(hour: Float): Float {
    val frac = (hour % 12f) / 12f
    return (-PI / 2.0 + frac * 2.0 * PI).toFloat()
}

/** A vector of length [r] pointing at [angle] (radians), in canvas coordinates. */
private fun polar(angle: Float, r: Float): Offset = Offset(cos(angle) * r, sin(angle) * r)

private fun DayPhase.displayName(): String = when (this) {
    DayPhase.EARLY_MORNING -> "Early Morning"
    DayPhase.MORNING_RUSH -> "● Morning Rush"
    DayPhase.MIDDAY -> "Midday"
    DayPhase.MIDDAY_RUSH -> "● Midday Rush"
    DayPhase.AFTERNOON -> "Afternoon"
    DayPhase.EVENING_RUSH -> "● Evening Rush"
    DayPhase.LATE_EVENING -> "Late Evening"
    DayPhase.NIGHT -> "Night"
}

private fun DayPhase.isRushPhase(): Boolean =
    this == DayPhase.MORNING_RUSH ||
    this == DayPhase.MIDDAY_RUSH ||
    this == DayPhase.EVENING_RUSH
