package syncro.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Density
import syncro.domain.city.BuildingType
import syncro.domain.city.CardinalDir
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

fun DrawScope.drawBuilding(rect: Rect, type: BuildingType, alpha: Float) {
    val color = when (type) {
        BuildingType.Residential -> CityPalette.Residential
        BuildingType.Office -> CityPalette.Office
        BuildingType.ShoppingMall -> CityPalette.ShoppingMall
        BuildingType.MultiLevelGarage -> CityPalette.Garage
        BuildingType.CarDealership -> CityPalette.CarDealership
    }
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

fun Density.tileSizePx(): Float = TILE_SIZE_DP * density
