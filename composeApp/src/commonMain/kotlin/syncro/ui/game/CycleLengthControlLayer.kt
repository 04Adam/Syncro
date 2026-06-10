package syncro.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import syncro.app.game.GameViewModel
import syncro.domain.city.IntersectionId
import syncro.domain.simulation.PlayerAction
import syncro.domain.traffic.SignalTier
import syncro.ui.hud.rememberHudTypography

// Clock affordance geometry, in tile units. Sits in the lower half of the intersection tile so the
// junction graphic (the intersection *type*) stays fully visible above it.
private const val CLOCK_CENTER_Y_TILES = 0.78f
private const val CLOCK_RADIUS_TILES = 0.15f

// Muted ink matching the warm city palette for the clock glyph and face.
private val ClockFace = Color(0xF2F5F2EB)
private val ClockInk = Color(0xFF5A554C)

// Draws the clock affordance for one FixedTime intersection, in world space (call inside the same
// withTransform used for the city tiles). The clock marks that the intersection's cycle length is
// editable; tapping the tile (handled in GameScreen, like manual phase-advance) opens the slider.
fun DrawScope.drawCycleClock(tileCol: Int, tileRow: Int, tileSizePx: Float) {
    val center = Offset(
        (tileCol + 0.5f) * tileSizePx,
        (tileRow + CLOCK_CENTER_Y_TILES) * tileSizePx,
    )
    val r = CLOCK_RADIUS_TILES * tileSizePx
    drawCircle(color = ClockFace, radius = r, center = center)
    drawCircle(color = ClockInk, radius = r * 0.92f, center = center, style = Stroke(width = r * 0.16f))
    // Hour hand → 12 o'clock; minute hand → 3 o'clock. Reads unambiguously as a clock.
    val handWidth = r * 0.16f
    drawLine(ClockInk, center, Offset(center.x, center.y - r * 0.55f), strokeWidth = handWidth)
    drawLine(ClockInk, center, Offset(center.x + r * 0.45f, center.y), strokeWidth = handWidth)
}

// Floating slider bubble for one intersection's cycle length. Opened by GameScreen's tap handler
// (same architecture as PlayerAction.AdvancePhase for manual intersections) and anchored beside the
// clock affordance. Dispatches PlayerAction.SetCycleLength on change.
@Composable
fun CycleLengthBubble(
    viewModel: GameViewModel,
    viewport: ViewportTransform,
    intersectionId: IntersectionId,
) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val snapshot = renderFrame.nextSnapshot
    val control = snapshot.intersectionControl[intersectionId] ?: return
    if (control.signalTier !is SignalTier.FixedTime) return
    val config = snapshot.config

    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }
    val tile = intersectionId.tilePos
    val clockX = (tile.col + 0.5f) * tileSizePx * viewport.scale + viewport.offsetX
    val clockY = (tile.row + CLOCK_CENTER_Y_TILES) * tileSizePx * viewport.scale + viewport.offsetY

    // Anchor the bubble just right of the clock so it never covers the intersection itself.
    val anchorX = with(density) { clockX + (CLOCK_RADIUS_TILES * tileSizePx * viewport.scale) + 8.dp.toPx() }
    val anchorY = with(density) { clockY - 28.dp.toPx() }

    // Local drag state seeded from the authoritative value; keeps the thumb smooth while the
    // optimistic snapshot catches up. Re-seeds whenever the underlying value changes externally.
    var sliderTicks by remember(control.cycleLength) { mutableStateOf(control.cycleLength.toFloat()) }
    val seconds = sliderTicks / viewModel.normalTicksPerSecond

    MaterialTheme(typography = rememberHudTypography()) {
        Column(
            modifier = Modifier
                .offset { IntOffset(anchorX.roundToInt(), anchorY.roundToInt()) }
                .clip(RoundedCornerShape(12.dp))
                .background(ClockFace)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .width(180.dp),
        ) {
            Text(
                text = "Cycle: ${"%.1f".format(seconds)} s",
                color = ClockInk,
                style = MaterialTheme.typography.labelLarge,
            )
            Slider(
                value = sliderTicks,
                onValueChange = {
                    sliderTicks = it
                    viewModel.dispatch(PlayerAction.SetCycleLength(intersectionId, it.roundToInt()))
                },
                valueRange = config.minCycleLengthTicks.toFloat()..config.maxCycleLengthTicks.toFloat(),
            )
        }
    }
}
