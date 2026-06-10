package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import syncro.app.game.GameState
import syncro.app.game.GameViewModel
import syncro.domain.city.IntersectionId
import syncro.domain.city.TilePos
import syncro.domain.city.isControllableIntersection
import syncro.domain.simulation.PlayerAction
import syncro.domain.traffic.SignalTier
import syncro.ui.hud.rememberHudTypography

// Visible / hit radii of the cycle-length clock disc, in tile units (scaled with zoom).
private const val CYCLE_MARKER_RADIUS_TILES = 0.22f
internal const val CYCLE_MARKER_HIT_RADIUS_TILES = 0.30f

// World-space centre of the cycle-length clock for an intersection: the top-LEFT corner of its tile,
// mirroring the tier marker's top-right corner so the two affordances never overlap.
internal fun cycleMarkerCenter(tilePos: TilePos, tileSizePx: Float): Offset =
    Offset(x = tilePos.col * tileSizePx, y = tilePos.row * tileSizePx)

// True when an intersection should show the cycle-length clock: a controllable X/T intersection whose
// signal is automatic (FixedTime or higher). ManualControl has no cycle to tune, so it shows nothing.
internal fun showsCycleMarker(id: IntersectionId, snapshot: GameState): Boolean {
    val control = snapshot.intersectionControl[id] ?: return false
    if (control.signalTier is SignalTier.ManualControl) return false
    return snapshot.city.tiles[id.tilePos]?.isControllableIntersection() == true
}

// The cycle-length clock whose disc contains the given world-space point, if any. Shared hit-test so
// GameScreen's gesture handling and this layer's drawing stay in sync.
internal fun cycleMarkerAt(snapshot: GameState, world: Offset, tileSizePx: Float): IntersectionId? {
    val hitR = CYCLE_MARKER_HIT_RADIUS_TILES * tileSizePx
    return snapshot.intersectionControl.keys.firstOrNull { id ->
        if (!showsCycleMarker(id, snapshot)) return@firstOrNull false
        val c = cycleMarkerCenter(id.tilePos, tileSizePx)
        val dx = world.x - c.x
        val dy = world.y - c.y
        dx * dx + dy * dy <= hitR * hitR
    }
}

// Purely visual layer: draws the cycle-length clock beside every automatic intersection. The tap that
// opens the slider lives in GameScreen; this layer only renders. Sits above vehicles so it is never
// hidden.
@Composable
fun CycleLengthLayer(
    viewModel: GameViewModel,
    viewport: ViewportTransform,
    modifier: Modifier = Modifier,
) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val snapshot = renderFrame.nextSnapshot
    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }

    Canvas(modifier = modifier.fillMaxSize()) {
        if (viewport.scale <= 0f) return@Canvas
        withTransform({
            translate(viewport.offsetX, viewport.offsetY)
            scale(viewport.scale, viewport.scale, pivot = Offset.Zero)
        }) {
            val discRadius = CYCLE_MARKER_RADIUS_TILES * tileSizePx
            for (id in snapshot.intersectionControl.keys) {
                if (!showsCycleMarker(id, snapshot)) continue
                drawCycleLengthMarker(
                    center = cycleMarkerCenter(id.tilePos, tileSizePx),
                    discRadius = discRadius,
                )
            }
        }
    }
}

// Floating popup anchored beside the tapped intersection: a slider that drives the intersection's
// cycle length live via PlayerAction.SetCycleLength. A full-screen scrim captures outside taps to
// dismiss; tapping the panel itself is swallowed so it stays open while editing.
@Composable
fun CycleLengthPanel(
    viewModel: GameViewModel,
    intersectionId: IntersectionId,
    viewport: ViewportTransform,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val snapshot = renderFrame.nextSnapshot
    val control = snapshot.intersectionControl[intersectionId]
    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }

    // Intersection became manual/removed (or the viewport is uninitialised) → nothing to edit.
    if (control == null || control.signalTier is SignalTier.ManualControl || viewport.scale <= 0f) {
        onDismiss()
        return
    }

    val config = snapshot.config
    val current = control.cycleLength

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(intersectionId) { detectTapGestures { onDismiss() } },
    ) {
        val markerWorld = cycleMarkerCenter(intersectionId.tilePos, tileSizePx)
        val screenX = markerWorld.x * viewport.scale + viewport.offsetX
        val screenY = markerWorld.y * viewport.scale + viewport.offsetY
        val panelWidthPx = with(density) { 220.dp.toPx() }
        val panelHeightPx = with(density) { 96.dp.toPx() }
        val maxW = constraints.maxWidth.toFloat()
        val maxH = constraints.maxHeight.toFloat()
        // Anchor just below-right of the clock, clamped to stay fully on screen.
        val x = (screenX + with(density) { 8.dp.toPx() })
            .coerceIn(0f, (maxW - panelWidthPx).coerceAtLeast(0f))
        val y = (screenY + with(density) { 8.dp.toPx() })
            .coerceIn(0f, (maxH - panelHeightPx).coerceAtLeast(0f))

        MaterialTheme(typography = rememberHudTypography()) {
            Column(
                modifier = Modifier
                    .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                    .width(220.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CityPalette.TierIconBg)
                    // Swallow taps on the panel so the scrim's dismiss doesn't fire while editing.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(
                    text = "Cycle length",
                    color = CityPalette.TierIconFg,
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = "$current ticks",
                    color = CityPalette.TierIconFg,
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(
                    value = current.toFloat(),
                    onValueChange = {
                        viewModel.dispatch(PlayerAction.SetCycleLength(intersectionId, it.roundToInt()))
                    },
                    valueRange = config.minCycleLengthTicks.toFloat()..config.maxCycleLengthTicks.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = CityPalette.TierIconFg,
                        activeTrackColor = CityPalette.TierIconFg,
                        inactiveTrackColor = CityPalette.TierIconDisabledFg,
                    ),
                )
            }
        }
    }
}
