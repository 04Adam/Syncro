package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import syncro.app.game.GameState
import syncro.app.game.GameViewModel
import syncro.domain.city.IntersectionId
import syncro.domain.city.TilePos
import syncro.domain.city.isControllableIntersection
import syncro.domain.traffic.SignalTier

// Visible radius of the "+" disc, in tile units (scaled with zoom by the canvas transform).
private const val SIGNAL_PLUS_RADIUS_TILES = 0.18f
// Tap hit radius in tile units — a little larger than the visible disc for easier targeting.
internal const val SIGNAL_PLUS_HIT_RADIUS_TILES = 0.26f

// World-space centre (tile units × tileSizePx) of the "+" affordance for an intersection: the
// top-right corner of its tile. Shared by the drawing layer and the GameScreen tap hit-test so
// both agree on where the marker is.
internal fun signalPlusMarkerCenter(tilePos: TilePos, tileSizePx: Float): Offset =
    Offset(x = (tilePos.col + 1f) * tileSizePx, y = tilePos.row * tileSizePx)

// True when an intersection should show the "place automatic signal" affordance: a controllable
// X/T intersection still under manual control (roundabouts and dead-ends are never controllable).
internal fun showsSignalPlus(id: IntersectionId, snapshot: GameState): Boolean {
    val tier = snapshot.intersectionControl[id]?.signalTier ?: return false
    if (tier !is SignalTier.ManualControl) return false
    return snapshot.city.tiles[id.tilePos]?.isControllableIntersection() == true
}

// Draws a "+" disc beside every manual, controllable intersection. Tapping it (handled in
// GameScreen) places an automatic signal that cycles phases via cycleLength + split. Sits above
// the vehicle layer so the affordance is never hidden.
@Composable
fun SignalPlacementLayer(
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
            for ((id, _) in snapshot.intersectionControl) {
                if (!showsSignalPlus(id, snapshot)) continue
                drawPlusMarker(signalPlusMarkerCenter(id.tilePos, tileSizePx), tileSizePx)
            }
        }
    }
}

private fun DrawScope.drawPlusMarker(center: Offset, tileSizePx: Float) {
    val radius = SIGNAL_PLUS_RADIUS_TILES * tileSizePx
    val arm = radius * 0.55f
    val stroke = radius * 0.24f
    drawCircle(color = CityPalette.SignalPlusBg, radius = radius, center = center)
    drawLine(
        color = CityPalette.SignalPlusFg,
        start = Offset(center.x - arm, center.y),
        end = Offset(center.x + arm, center.y),
        strokeWidth = stroke,
    )
    drawLine(
        color = CityPalette.SignalPlusFg,
        start = Offset(center.x, center.y - arm),
        end = Offset(center.x, center.y + arm),
        strokeWidth = stroke,
    )
}
