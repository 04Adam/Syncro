package syncro.ui.game

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import syncro.domain.city.TopologyGraph
import syncro.domain.vehicle.VehicleState

// Interpolated rendering frame for a single vehicle: world-space position in tile units
// and screen-convention heading in radians (0 = +X, +π/2 = +Y).
internal data class InterpolatedFrame(val x: Float, val y: Float, val heading: Float)

fun DrawScope.drawVehicle(
    prevState: VehicleState.Moving?,
    nextState: VehicleState.Moving?,
    t: Float,
    topology: TopologyGraph,
    geometry: GeometryCache,
    tileSizePx: Float,
    renderedPath: VehicleRenderedPath? = null,
) {
    val halfTurn = (PI / 2.0).toFloat()
    when {
        prevState != null && nextState != null -> {
            val frame = if (renderedPath != null) {
                val prevIdx = renderedPath.routeSignature.indexOf(prevState.position.edgeId)
                val nextIdx = renderedPath.routeSignature.indexOf(nextState.position.edgeId)
                if (prevIdx != -1 && nextIdx != -1)
                    arcLengthHermite(prevState, nextState, prevIdx, nextIdx, t, renderedPath, geometry)
                else
                    frameForSingleState(nextState, topology, geometry)
            } else {
                frameForSingleState(nextState, topology, geometry)
            } ?: return
            drawVehicleRect(frame, tileSizePx, alpha = 1f)
        }
        prevState != null && nextState == null -> {
            // Arrival (FR-029, FR-031): fade out and rotate 90° toward building side over t ∈ [0,1].
            val frame = frameForSingleState(prevState, topology, geometry) ?: return
            val side = geometry.buildingSideByEntrance[prevState.position]
            val rotSign = if (side == BuildingSideDirection.RIGHT) 1f else -1f
            drawVehicleRect(
                frame = InterpolatedFrame(frame.x, frame.y, frame.heading + rotSign * halfTurn * t),
                tileSizePx = tileSizePx,
                alpha = 1f - t,
            )
        }
        prevState == null && nextState != null -> {
            // Departure (FR-030, FR-031): fade in and rotate 90° away from building side over t ∈ [0,1].
            val frame = frameForSingleState(nextState, topology, geometry) ?: return
            val side = geometry.buildingSideByEntrance[nextState.position]
            val rotSign = if (side == BuildingSideDirection.RIGHT) 1f else -1f
            drawVehicleRect(
                frame = InterpolatedFrame(frame.x, frame.y, frame.heading - rotSign * halfTurn * (1f - t)),
                tileSizePx = tileSizePx,
                alpha = t,
            )
        }
    }
}

private fun frameForSingleState(
    state: VehicleState.Moving,
    topology: TopologyGraph,
    geometry: GeometryCache,
): InterpolatedFrame? {
    val edge = topology.edges[state.position.edgeId] ?: return null
    val geom = geometry.laneByEdge[edge.id] ?: return null
    val p = geom.interpolate((state.position.cell + 0.5f) / edge.cellCount)
    return InterpolatedFrame(p.x, p.y, p.heading)
}

internal fun arcLengthHermite(
    prev: VehicleState.Moving,
    next: VehicleState.Moving,
    prevRouteIdx: Int,
    nextRouteIdx: Int,
    t: Float,
    renderedPath: VehicleRenderedPath,
    geometry: GeometryCache,
): InterpolatedFrame {
    val sN = renderedPath.arcLengthAt(prevRouteIdx, prev.position.cell)
    val sNext = renderedPath.arcLengthAt(nextRouteIdx, next.position.cell)
    if (sNext == sN) return pathLookup(sN, prevRouteIdx, renderedPath, geometry)
    val scale = VehicleRenderConfig.VELOCITY_TO_TANGENT_SCALE
    val mN = prev.velocity * renderedPath.arcLengthPerCell[prevRouteIdx] * scale
    val mNext = next.velocity * renderedPath.arcLengthPerCell[nextRouteIdx] * scale
    val (m0, m1) = fritschCarlsonClamp(mN, mNext, sNext - sN)
    val s = hermite1D(sN, sNext, m0, m1, t.coerceIn(0f, 1f))
    return pathLookup(s, renderedPath.edgeIndexAt(s), renderedPath, geometry)
}

private fun pathLookup(
    s: Float,
    edgeIdx: Int,
    renderedPath: VehicleRenderedPath,
    geometry: GeometryCache,
): InterpolatedFrame {
    val edgeId = renderedPath.routeSignature[edgeIdx]
    val edgeStart = renderedPath.edgeStartArcLengths[edgeIdx]
    val edgeArcLen = renderedPath.edgeStartArcLengths[edgeIdx + 1] - edgeStart
    val localProg = if (edgeArcLen <= 0f) 0f else ((s - edgeStart) / edgeArcLen).coerceIn(0f, 1f)
    val geom = geometry.laneByEdge[edgeId] ?: return InterpolatedFrame(0f, 0f, 0f)
    val p = geom.interpolate(localProg)
    return InterpolatedFrame(p.x, p.y, p.heading)
}

internal fun hermite1D(s0: Float, s1: Float, m0: Float, m1: Float, t: Float): Float {
    val t2 = t * t
    val t3 = t2 * t
    val h00 = 2f * t3 - 3f * t2 + 1f
    val h10 = t3 - 2f * t2 + t
    val h01 = -2f * t3 + 3f * t2
    val h11 = t3 - t2
    return h00 * s0 + h10 * m0 + h01 * s1 + h11 * m1
}

// Fritsch–Carlson clamp: scale tangents so the 1D Hermite is monotone in [s0, s1],
// preventing backward movement along the arc-length path.
internal fun fritschCarlsonClamp(m0: Float, m1: Float, secant: Float): Pair<Float, Float> {
    if (secant == 0f) return Pair(0f, 0f)
    val a0 = (m0 / secant).coerceIn(0f, 3f)
    val a1 = (m1 / secant).coerceIn(0f, 3f)
    val sum = a0 + a1
    return if (sum > 3f) {
        val scale = 3f / sum
        Pair(a0 * scale * secant, a1 * scale * secant)
    } else {
        Pair(a0 * secant, a1 * secant)
    }
}

private fun DrawScope.drawVehicleRect(frame: InterpolatedFrame, tileSizePx: Float, alpha: Float = 1f) {
    val length = VehicleRenderConfig.SCALE_TILES * tileSizePx
    val width = length / VehicleRenderConfig.ASPECT_RATIO
    val cornerRadius = CornerRadius(width * VehicleRenderConfig.CORNER_RADIUS_FRACTION)
    val shadowOffset = width * VehicleRenderConfig.SHADOW_OFFSET_FRACTION
    val headlightRadius = width * VehicleRenderConfig.HEADLIGHT_RADIUS_FRACTION
    val xPx = frame.x * tileSizePx
    val yPx = frame.y * tileSizePx
    val degrees = (frame.heading * (180.0 / PI)).toFloat()
    val bodyTopLeft = Offset(xPx - length / 2f, yPx - width / 2f)
    val bodySize = Size(length, width)

    rotate(degrees = degrees, pivot = Offset(xPx, yPx)) {
        drawRoundRect(
            color = Color.Black.copy(alpha = VehicleRenderConfig.SHADOW_OPACITY * alpha),
            topLeft = Offset(bodyTopLeft.x + shadowOffset, bodyTopLeft.y + shadowOffset),
            size = bodySize,
            cornerRadius = cornerRadius,
        )
        drawRoundRect(
            color = VehicleRenderConfig.DEFAULT_COLOR.copy(alpha = alpha),
            topLeft = bodyTopLeft,
            size = bodySize,
            cornerRadius = cornerRadius,
        )
        val headlightX = xPx + length / 2f - headlightRadius * 1.5f
        val headlightSpread = width / 4f
        drawCircle(
            color = Color.White.copy(alpha = 0.9f * alpha),
            radius = headlightRadius,
            center = Offset(headlightX, yPx - headlightSpread),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.9f * alpha),
            radius = headlightRadius,
            center = Offset(headlightX, yPx + headlightSpread),
        )
    }
}
