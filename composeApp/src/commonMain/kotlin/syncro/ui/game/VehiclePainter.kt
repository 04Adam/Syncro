package syncro.ui.game

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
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
) {
    val halfTurn = (PI / 2.0).toFloat()
    when {
        prevState != null && nextState != null -> {
            val frame = interpolateVehicle(prevState, nextState, t, topology, geometry) ?: return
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

internal fun interpolateVehicle(
    prev: VehicleState.Moving,
    next: VehicleState.Moving,
    t: Float,
    topology: TopologyGraph,
    geometry: GeometryCache,
): InterpolatedFrame? {
    val tc = t.coerceIn(0f, 1f)
    if (prev.position.edgeId == next.position.edgeId) {
        val edge = topology.edges[prev.position.edgeId] ?: return null
        val geom = geometry.laneByEdge[edge.id] ?: return null
        return sameEdgeHermite(
            geom = geom,
            prevCell = prev.position.cell,
            nextCell = next.position.cell,
            cellCount = edge.cellCount,
            prevVelocity = prev.velocity,
            nextVelocity = next.velocity,
            t = tc,
        )
    }
    val edgeFrom = topology.edges[prev.position.edgeId] ?: return null
    val edgeTo = topology.edges[next.position.edgeId] ?: return null
    val geomFrom = geometry.laneByEdge[edgeFrom.id] ?: return null
    val geomTo = geometry.laneByEdge[edgeTo.id] ?: return null
    return crossEdgeHermite(
        geomFrom = geomFrom,
        geomTo = geomTo,
        prevCell = prev.position.cell,
        nextCell = next.position.cell,
        cellCountFrom = edgeFrom.cellCount,
        cellCountTo = edgeTo.cellCount,
        prevVelocity = prev.velocity,
        nextVelocity = next.velocity,
        t = tc,
    )
}

internal fun sameEdgeHermite(
    geom: LaneGeometry,
    prevCell: Int,
    nextCell: Int,
    cellCount: Int,
    prevVelocity: Int,
    nextVelocity: Int,
    t: Float,
): InterpolatedFrame {
    val progPrev = (prevCell + 0.5f) / cellCount
    val progNext = (nextCell + 0.5f) / cellCount
    val p0 = geom.interpolate(progPrev)
    val p1 = geom.interpolate(progNext)
    // Scale: velocity (cells/tick) → tile-units/tick so the tangent magnitude matches
    // the actual arc displacement. VELOCITY_TO_TANGENT_SCALE remains a fine-tuning knob.
    val tilePerCell = geom.tileLength / cellCount
    val scale = VehicleRenderConfig.VELOCITY_TO_TANGENT_SCALE
    return hermitePoint(
        x0 = p0.x, y0 = p0.y, h0 = p0.heading, m0 = prevVelocity * tilePerCell * scale,
        x1 = p1.x, y1 = p1.y, h1 = p1.heading, m1 = nextVelocity * tilePerCell * scale,
        t = t,
    )
}

internal fun crossEdgeHermite(
    geomFrom: LaneGeometry,
    geomTo: LaneGeometry,
    prevCell: Int,
    nextCell: Int,
    cellCountFrom: Int,
    cellCountTo: Int,
    prevVelocity: Int,
    nextVelocity: Int,
    t: Float,
): InterpolatedFrame {
    // remainingCellsOnE1 counts cells from `prevCell` (inclusive) to the end of E1.
    // tickVelocity equals the NS cells moved this tick, derivable from cell positions.
    val remainingCellsOnE1 = cellCountFrom - prevCell
    val tickVelocity = remainingCellsOnE1 + nextCell
    if (tickVelocity <= 0) {
        val p = geomFrom.interpolate((prevCell + 0.5f) / cellCountFrom)
        return InterpolatedFrame(p.x, p.y, p.heading)
    }
    val tCross = remainingCellsOnE1.toFloat() / tickVelocity.toFloat()
    val scale = VehicleRenderConfig.VELOCITY_TO_TANGENT_SCALE
    val tilePerCellFrom = geomFrom.tileLength / cellCountFrom
    val tilePerCellTo = geomTo.tileLength / cellCountTo
    return if (t <= tCross) {
        val tLocal = if (tCross <= 0f) 0f else t / tCross
        val progPrev = (prevCell + 0.5f) / cellCountFrom
        val p0 = geomFrom.interpolate(progPrev)
        val pEnd = geomFrom.interpolate(1f)
        hermitePoint(
            x0 = p0.x, y0 = p0.y, h0 = p0.heading, m0 = prevVelocity * tilePerCellFrom * scale,
            x1 = pEnd.x, y1 = pEnd.y, h1 = pEnd.heading, m1 = tickVelocity * tilePerCellFrom * scale,
            t = tLocal,
        )
    } else {
        val tLocal = if (tCross >= 1f) 1f else (t - tCross) / (1f - tCross)
        val pStart = geomTo.interpolate(0f)
        val progNext = (nextCell + 0.5f) / cellCountTo
        val p1 = geomTo.interpolate(progNext)
        hermitePoint(
            x0 = pStart.x, y0 = pStart.y, h0 = pStart.heading, m0 = tickVelocity * tilePerCellTo * scale,
            x1 = p1.x, y1 = p1.y, h1 = p1.heading, m1 = nextVelocity * tilePerCellTo * scale,
            t = tLocal,
        )
    }
}

private fun hermitePoint(
    x0: Float, y0: Float, h0: Float, m0: Float,
    x1: Float, y1: Float, h1: Float, m1: Float,
    t: Float,
): InterpolatedFrame {
    val t0x = m0 * cos(h0)
    val t0y = m0 * sin(h0)
    val t1x = m1 * cos(h1)
    val t1y = m1 * sin(h1)

    val t2 = t * t
    val t3 = t2 * t
    val h00 = 2f * t3 - 3f * t2 + 1f
    val h10 = t3 - 2f * t2 + t
    val h01 = -2f * t3 + 3f * t2
    val h11 = t3 - t2
    val x = h00 * x0 + h10 * t0x + h01 * x1 + h11 * t1x
    val y = h00 * y0 + h10 * t0y + h01 * y1 + h11 * t1y

    val dh00 = 6f * t2 - 6f * t
    val dh10 = 3f * t2 - 4f * t + 1f
    val dh01 = -6f * t2 + 6f * t
    val dh11 = 3f * t2 - 2f * t
    val dx = dh00 * x0 + dh10 * t0x + dh01 * x1 + dh11 * t1x
    val dy = dh00 * y0 + dh10 * t0y + dh01 * y1 + dh11 * t1y

    val heading = if (dx * dx + dy * dy < 1e-8f) lerpAngle(h0, h1, t) else atan2(dy, dx)
    return InterpolatedFrame(x, y, heading)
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
