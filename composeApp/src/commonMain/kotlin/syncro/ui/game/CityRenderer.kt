package syncro.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Density
import syncro.domain.city.Building
import syncro.domain.city.BuildingType
import syncro.domain.city.CardinalDir
import syncro.domain.city.TilePos
import syncro.domain.city.TileType

const val TILE_SIZE_DP = 64f

fun DrawScope.drawTile(type: TileType, topLeft: Offset, tilePx: Float, alpha: Float) {
    when (type) {
        TileType.StraightH -> drawStraightH(topLeft, tilePx, alpha)
        TileType.StraightV -> drawStraightV(topLeft, tilePx, alpha)
        TileType.TurnNE -> drawTurnNE(topLeft, tilePx, alpha)
        TileType.TurnNW -> drawTurnNW(topLeft, tilePx, alpha)
        TileType.TurnSE -> drawTurnSE(topLeft, tilePx, alpha)
        TileType.TurnSW -> drawTurnSW(topLeft, tilePx, alpha)
        TileType.IntersectionX -> drawIntersectionX(topLeft, tilePx, alpha)
        is TileType.IntersectionT -> drawIntersectionT(topLeft, tilePx, type.missingArm, alpha)
        TileType.Roundabout -> drawRoundabout(topLeft, tilePx, alpha)
        is TileType.DeadEnd -> drawDeadEnd(topLeft, tilePx, type.closedSide, alpha)
        TileType.BuildingPart, TileType.Empty -> Unit
    }
}

fun DrawScope.drawStraightH(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandY = topLeft.y + (tilePx - bandW) / 2f
    // +1f overlap in X eliminates sub-pixel seam between adjacent tiles at non-integer zoom levels
    drawRect(
        color = CityPalette.RoadSurface,
        topLeft = Offset(topLeft.x, bandY),
        size = Size(tilePx + 1f, bandW),
        alpha = alpha,
    )
}

fun DrawScope.drawStraightV(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandX = topLeft.x + (tilePx - bandW) / 2f
    // +1f overlap in Y eliminates sub-pixel seam between adjacent tiles at non-integer zoom levels
    drawRect(
        color = CityPalette.RoadSurface,
        topLeft = Offset(bandX, topLeft.y),
        size = Size(bandW, tilePx + 1f),
        alpha = alpha,
    )
}

fun DrawScope.drawDeadEnd(topLeft: Offset, tilePx: Float, closedSide: CardinalDir, alpha: Float) {
    val cr = 14f   // corner radius on the closed edge only
    val bandW = tilePx * 0.55f
    val path = Path()
    when (closedSide) {
        CardinalDir.E -> {
            // Horizontal band; right two corners rounded, left two sharp.
            val left  = topLeft.x
            val right = topLeft.x + tilePx
            val top   = topLeft.y + (tilePx - bandW) / 2f
            val bot   = top + bandW
            path.moveTo(left, top)
            path.lineTo(right - cr, top)
            path.quadraticTo(right, top, right, top + cr)
            path.lineTo(right, bot - cr)
            path.quadraticTo(right, bot, right - cr, bot)
            path.lineTo(left, bot)
            path.close()
        }
        CardinalDir.W -> {
            // Horizontal band; left two corners rounded, right two sharp.
            val left  = topLeft.x
            val right = topLeft.x + tilePx
            val top   = topLeft.y + (tilePx - bandW) / 2f
            val bot   = top + bandW
            path.moveTo(left + cr, top)
            path.lineTo(right, top)
            path.lineTo(right, bot)
            path.lineTo(left + cr, bot)
            path.quadraticTo(left, bot, left, bot - cr)
            path.lineTo(left, top + cr)
            path.quadraticTo(left, top, left + cr, top)
            path.close()
        }
        CardinalDir.S -> {
            // Vertical band; bottom two corners rounded, top two sharp.
            val left  = topLeft.x + (tilePx - bandW) / 2f
            val right = left + bandW
            val top   = topLeft.y
            val bot   = topLeft.y + tilePx
            path.moveTo(left, top)
            path.lineTo(right, top)
            path.lineTo(right, bot - cr)
            path.quadraticTo(right, bot, right - cr, bot)
            path.lineTo(left + cr, bot)
            path.quadraticTo(left, bot, left, bot - cr)
            path.lineTo(left, top)
            path.close()
        }
        CardinalDir.N -> {
            // Vertical band; top two corners rounded, bottom two sharp.
            val left  = topLeft.x + (tilePx - bandW) / 2f
            val right = left + bandW
            val top   = topLeft.y
            val bot   = topLeft.y + tilePx
            path.moveTo(left, bot)
            path.lineTo(left, top + cr)
            path.quadraticTo(left, top, left + cr, top)
            path.lineTo(right - cr, top)
            path.quadraticTo(right, top, right, top + cr)
            path.lineTo(right, bot)
            path.close()
        }
    }
    drawPath(path, CityPalette.RoadSurface, alpha = alpha)
}

fun DrawScope.drawTurnNE(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    val center = Offset(topLeft.x + tilePx, topLeft.y)
    // Open edges: N (top, -1f) and E (right, +1f)
    clipRect(topLeft.x, topLeft.y - 1f, topLeft.x + tilePx + 1f, topLeft.y + tilePx) {
        drawPath(Path().apply { arcTo(Rect(center, tilePx * 0.5f), 180f, -90f, true) },
            CityPalette.RoadSurface, alpha = alpha, style = Stroke(width = bandW))
    }
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y - 1f), Size(bandW, 2f), alpha = alpha)
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x + tilePx - 1f, topLeft.y + bandOffset), Size(2f, bandW), alpha = alpha)
}

fun DrawScope.drawTurnNW(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    val center = Offset(topLeft.x, topLeft.y)
    // Open edges: N (top, -1f) and W (left, -1f)
    clipRect(topLeft.x - 1f, topLeft.y - 1f, topLeft.x + tilePx, topLeft.y + tilePx) {
        drawPath(Path().apply { arcTo(Rect(center, tilePx * 0.5f), 0f, 90f, true) },
            CityPalette.RoadSurface, alpha = alpha, style = Stroke(width = bandW))
    }
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y - 1f), Size(bandW, 2f), alpha = alpha)
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x - 1f, topLeft.y + bandOffset), Size(2f, bandW), alpha = alpha)
}

fun DrawScope.drawTurnSE(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    val center = Offset(topLeft.x + tilePx, topLeft.y + tilePx)
    // Open edges: S (bottom, +1f) and E (right, +1f)
    clipRect(topLeft.x, topLeft.y, topLeft.x + tilePx + 1f, topLeft.y + tilePx + 1f) {
        drawPath(Path().apply { arcTo(Rect(center, tilePx * 0.5f), 180f, 90f, true) },
            CityPalette.RoadSurface, alpha = alpha, style = Stroke(width = bandW))
    }
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y + tilePx - 1f), Size(bandW, 2f), alpha = alpha)
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x + tilePx - 1f, topLeft.y + bandOffset), Size(2f, bandW), alpha = alpha)
}

fun DrawScope.drawTurnSW(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    val center = Offset(topLeft.x, topLeft.y + tilePx)
    // Open edges: S (bottom, +1f) and W (left, -1f)
    clipRect(topLeft.x - 1f, topLeft.y, topLeft.x + tilePx, topLeft.y + tilePx + 1f) {
        drawPath(Path().apply { arcTo(Rect(center, tilePx * 0.5f), 270f, 90f, true) },
            CityPalette.RoadSurface, alpha = alpha, style = Stroke(width = bandW))
    }
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y + tilePx - 1f), Size(bandW, 2f), alpha = alpha)
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x - 1f, topLeft.y + bandOffset), Size(2f, bandW), alpha = alpha)
}

fun DrawScope.drawIntersectionX(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    // +1f overlaps eliminate sub-pixel seams on E and S edges
    drawRect(
        color = CityPalette.RoadSurface,
        topLeft = Offset(topLeft.x, topLeft.y + bandOffset),
        size = Size(tilePx + 1f, bandW),
        alpha = alpha,
    )
    drawRect(
        color = CityPalette.RoadSurface,
        topLeft = Offset(topLeft.x + bandOffset, topLeft.y),
        size = Size(bandW, tilePx + 1f),
        alpha = alpha,
    )
}

fun DrawScope.drawIntersectionT(topLeft: Offset, tilePx: Float, missingArm: CardinalDir, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    when (missingArm) {
        CardinalDir.N -> {
            // has S, E, W — +1f on E (H band width) and S (V band height)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x, topLeft.y + bandOffset), Size(tilePx + 1f, bandW), alpha = alpha)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y + tilePx / 2f), Size(bandW, tilePx / 2f + 1f), alpha = alpha)
        }
        CardinalDir.S -> {
            // has N, E, W — +1f on E (H band width); top half V stays inside tile, no S seam
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x, topLeft.y + bandOffset), Size(tilePx + 1f, bandW), alpha = alpha)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y), Size(bandW, tilePx / 2f), alpha = alpha)
        }
        CardinalDir.E -> {
            // has N, S, W — +1f on S (V band height); left half H stays inside tile, no E seam
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y), Size(bandW, tilePx + 1f), alpha = alpha)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x, topLeft.y + bandOffset), Size(tilePx / 2f, bandW), alpha = alpha)
        }
        CardinalDir.W -> {
            // has N, S, E — +1f on S (V band height) and E (right half H band width)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y), Size(bandW, tilePx + 1f), alpha = alpha)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + tilePx / 2f, topLeft.y + bandOffset), Size(tilePx / 2f + 1f, bandW), alpha = alpha)
        }
    }
}

fun DrawScope.drawRoundabout(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    val center = Offset(topLeft.x + tilePx / 2f, topLeft.y + tilePx / 2f)
    val islandRadius = tilePx * 0.2f

    // +1f overlaps on E and S edges eliminate sub-pixel seams
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x, topLeft.y + bandOffset), Size(tilePx + 1f, bandW), alpha = alpha)
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y), Size(bandW, tilePx + 1f), alpha = alpha)

    // central island
    drawCircle(
        color = CityPalette.RoundaboutIsland,
        radius = islandRadius,
        center = center,
        alpha = alpha,
    )
}

fun buildingColor(type: BuildingType): Color = when (type) {
    BuildingType.Residential -> CityPalette.Residential
    BuildingType.Office -> CityPalette.Office
    BuildingType.ShoppingMall -> CityPalette.ShoppingMall
    BuildingType.MultiLevelGarage -> CityPalette.Garage
    BuildingType.CarDealership -> CityPalette.CarDealership
}

fun DrawScope.drawBuilding(rect: Rect, type: BuildingType, alpha: Float) {
    val color = buildingColor(type)
    val cornerRadius = 8f
    val shadowOffset = 4f

    // diagonal drop shadow
    drawRoundRect(
        color = Color(0x33000000),
        topLeft = Offset(rect.left + shadowOffset, rect.top + shadowOffset),
        size = rect.size,
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerRadius),
        alpha = alpha,
    )

    // building fill
    drawRoundRect(
        color = color,
        topLeft = rect.topLeft,
        size = rect.size,
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerRadius),
        alpha = alpha,
    )
}

/**
 * Marks every entrance of [building] on the map: a small white notch recessed into the building edge
 * that faces the entrance road tile the cars drive in through. Drawn after the building fill so it
 * reads as a carved-out opening. World-space coordinates (tile units × [tilePx]); scales with zoom.
 */
fun DrawScope.drawBuildingEntrances(building: Building, tilePx: Float) {
    val occupied = building.occupiedTiles
    val depth = tilePx * 0.12f     // how far the notch cuts into the building
    val width = tilePx * 0.26f     // how wide the opening is along the edge
    val overlap = tilePx * 0.04f   // nudge across the road boundary so no building strip shows
    for (e in building.entrances) {
        // The building sits on whichever side of the entrance tile holds an occupied tile; the notch
        // is carved into that side, sitting right on the road boundary. `openSide` is the side facing
        // the road, which is left without a frame.
        val (rect, openSide) = when {
            TilePos(e.col + 1, e.row) in occupied -> {  // building to the east
                val x = (e.col + 1) * tilePx; val cy = (e.row + 0.5f) * tilePx
                Rect(x - overlap, cy - width / 2f, x - overlap + depth, cy + width / 2f) to Side.LEFT
            }
            TilePos(e.col - 1, e.row) in occupied -> {  // building to the west
                val x = e.col * tilePx; val cy = (e.row + 0.5f) * tilePx
                Rect(x + overlap - depth, cy - width / 2f, x + overlap, cy + width / 2f) to Side.RIGHT
            }
            TilePos(e.col, e.row + 1) in occupied -> {  // building to the south
                val y = (e.row + 1) * tilePx; val cx = (e.col + 0.5f) * tilePx
                Rect(cx - width / 2f, y - overlap, cx + width / 2f, y - overlap + depth) to Side.TOP
            }
            TilePos(e.col, e.row - 1) in occupied -> {  // building to the north
                val y = e.row * tilePx; val cx = (e.col + 0.5f) * tilePx
                Rect(cx - width / 2f, y + overlap - depth, cx + width / 2f, y + overlap) to Side.BOTTOM
            }
            else -> continue
        }
        drawRoundRect(
            color = CityPalette.EntranceNotch,
            topLeft = rect.topLeft,
            size = rect.size,
            cornerRadius = CornerRadius(tilePx * 0.03f),
        )
        drawNotchFrame(rect, openSide, color = buildingColor(building.type), stroke = tilePx * 0.015f)
    }
}

// Which edge of a notch faces the road — the side left without a black frame.
private enum class Side { LEFT, RIGHT, TOP, BOTTOM }

// Draws the thin [color] frame on the three building-facing edges of [rect], skipping [openSide].
private fun DrawScope.drawNotchFrame(rect: Rect, openSide: Side, color: Color, stroke: Float) {
    val tl = Offset(rect.left, rect.top)
    val tr = Offset(rect.right, rect.top)
    val bl = Offset(rect.left, rect.bottom)
    val br = Offset(rect.right, rect.bottom)
    if (openSide != Side.TOP) drawLine(color, tl, tr, stroke)
    if (openSide != Side.BOTTOM) drawLine(color, bl, br, stroke)
    if (openSide != Side.LEFT) drawLine(color, tl, bl, stroke)
    if (openSide != Side.RIGHT) drawLine(color, tr, br, stroke)
}

fun Density.tileSizePx(): Float = TILE_SIZE_DP * density
