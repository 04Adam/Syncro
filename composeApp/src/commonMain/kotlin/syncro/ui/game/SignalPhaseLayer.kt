package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin
import syncro.app.game.GameViewModel

// Fraction of tile width used for path stroke and gash thickness (scales with zoom).
private const val PATH_STROKE_FRACTION    = 0.025f
private const val GASH_STROKE_FRACTION    = 0.048f
// Half-length of the stop-line gash in tile units (spans the lane width on each side).
private const val GASH_HALF_LENGTH_TILES  = 0.10f

// Draws a green overlay for every internal path that belongs to the current signal phase,
// using the exact LaneGeometry the vehicles follow. Sits between the city tile layer and
// the vehicle layer so vehicles always render on top.
@Composable
fun SignalPhaseLayer(
    viewModel: GameViewModel,
    viewport: ViewportTransform,
    geometry: GeometryCache,
    modifier: Modifier = Modifier,
) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val snapshot = renderFrame.nextSnapshot
    val topology = snapshot.city.topology
    val signalOutput = snapshot.signalOutput
    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }

    Canvas(modifier = modifier.fillMaxSize()) {
        if (viewport.scale <= 0f) return@Canvas
        withTransform({
            translate(viewport.offsetX, viewport.offsetY)
            scale(viewport.scale, viewport.scale, pivot = Offset.Zero)
        }) {
            val pathStroke = Stroke(width = PATH_STROKE_FRACTION * tileSizePx)
            val gashStrokeWidth = GASH_STROKE_FRACTION * tileSizePx
            val gashHalfLen = GASH_HALF_LENGTH_TILES * tileSizePx
            val reusedPath = Path()

            for ((intersectionId, output) in signalOutput) {
                if (topology.intersections[intersectionId] == null) continue
                for (edgeId in output.currentPhase.greenPaths) {
                    val laneGeom = geometry.laneByEdge[edgeId] ?: continue
                    drawSignalPath(laneGeom, tileSizePx, pathStroke, reusedPath)
                    drawStopLineGash(laneGeom, tileSizePx, gashHalfLen, gashStrokeWidth)
                }
            }
        }
    }
}

private fun DrawScope.drawSignalPath(
    laneGeom: LaneGeometry,
    tileSizePx: Float,
    stroke: Stroke,
    path: Path,
) {
    val pts = laneGeom.points
    path.reset()
    path.moveTo(pts[0].x * tileSizePx, pts[0].y * tileSizePx)
    for (i in 1 until pts.size) {
        path.lineTo(pts[i].x * tileSizePx, pts[i].y * tileSizePx)
    }
    drawPath(path, CityPalette.SignalGreen, style = stroke)
}

// Stop-line gash: short perpendicular stroke at progression=0 (the VME gate point, cell 0).
private fun DrawScope.drawStopLineGash(
    laneGeom: LaneGeometry,
    tileSizePx: Float,
    halfLen: Float,
    strokeWidth: Float,
) {
    val entry = laneGeom.points.first()
    val px = entry.x * tileSizePx
    val py = entry.y * tileSizePx
    val perpX = -sin(entry.heading)
    val perpY =  cos(entry.heading)
    drawLine(
        color = CityPalette.SignalGreen,
        start = Offset(px - perpX * halfLen, py - perpY * halfLen),
        end   = Offset(px + perpX * halfLen, py + perpY * halfLen),
        strokeWidth = strokeWidth,
    )
}
