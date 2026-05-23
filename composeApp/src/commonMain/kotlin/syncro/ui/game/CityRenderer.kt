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
        TileType.BuildingPart, TileType.Empty -> Unit
    }
}

fun DrawScope.drawStraightH(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandY = topLeft.y + (tilePx - bandW) / 2f
    drawRect(
        color = CityPalette.RoadSurface,
        topLeft = Offset(topLeft.x, bandY),
        size = Size(tilePx, bandW),
        alpha = alpha,
    )
}

fun DrawScope.drawStraightV(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandX = topLeft.x + (tilePx - bandW) / 2f
    drawRect(
        color = CityPalette.RoadSurface,
        topLeft = Offset(bandX, topLeft.y),
        size = Size(bandW, tilePx),
        alpha = alpha,
    )
}

fun DrawScope.drawTurnNE(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    // Arc from S side to E side — pivot at SW corner
    val strokeW = tilePx * 0.55f
    val pivot = Offset(topLeft.x, topLeft.y + tilePx)
    clipRect(topLeft.x, topLeft.y, topLeft.x + tilePx, topLeft.y + tilePx) {
        val path = Path().apply {
            arcTo(
                rect = Rect(
                    center = pivot,
                    radius = tilePx * 0.5f + strokeW / 2f,
                ),
                startAngleDegrees = 270f,
                sweepAngleDegrees = -90f,
                forceMoveTo = true,
            )
        }
        drawPath(path, CityPalette.RoadSurface, alpha = alpha, style = Stroke(width = strokeW))
    }
}

fun DrawScope.drawTurnNW(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    // Arc from S side to W side — pivot at SE corner
    val strokeW = tilePx * 0.55f
    val pivot = Offset(topLeft.x + tilePx, topLeft.y + tilePx)
    clipRect(topLeft.x, topLeft.y, topLeft.x + tilePx, topLeft.y + tilePx) {
        val path = Path().apply {
            arcTo(
                rect = Rect(
                    center = pivot,
                    radius = tilePx * 0.5f + strokeW / 2f,
                ),
                startAngleDegrees = 270f,
                sweepAngleDegrees = 90f,
                forceMoveTo = true,
            )
        }
        drawPath(path, CityPalette.RoadSurface, alpha = alpha, style = Stroke(width = strokeW))
    }
}

fun DrawScope.drawTurnSE(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    // Arc from N side to E side — pivot at NW corner
    val strokeW = tilePx * 0.55f
    val pivot = Offset(topLeft.x, topLeft.y)
    clipRect(topLeft.x, topLeft.y, topLeft.x + tilePx, topLeft.y + tilePx) {
        val path = Path().apply {
            arcTo(
                rect = Rect(
                    center = pivot,
                    radius = tilePx * 0.5f + strokeW / 2f,
                ),
                startAngleDegrees = 90f,
                sweepAngleDegrees = -90f,
                forceMoveTo = true,
            )
        }
        drawPath(path, CityPalette.RoadSurface, alpha = alpha, style = Stroke(width = strokeW))
    }
}

fun DrawScope.drawTurnSW(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    // Arc from N side to W side — pivot at NE corner
    val strokeW = tilePx * 0.55f
    val pivot = Offset(topLeft.x + tilePx, topLeft.y)
    clipRect(topLeft.x, topLeft.y, topLeft.x + tilePx, topLeft.y + tilePx) {
        val path = Path().apply {
            arcTo(
                rect = Rect(
                    center = pivot,
                    radius = tilePx * 0.5f + strokeW / 2f,
                ),
                startAngleDegrees = 90f,
                sweepAngleDegrees = 90f,
                forceMoveTo = true,
            )
        }
        drawPath(path, CityPalette.RoadSurface, alpha = alpha, style = Stroke(width = strokeW))
    }
}

fun DrawScope.drawIntersectionX(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    // horizontal band
    drawRect(
        color = CityPalette.RoadSurface,
        topLeft = Offset(topLeft.x, topLeft.y + bandOffset),
        size = Size(tilePx, bandW),
        alpha = alpha,
    )
    // vertical band
    drawRect(
        color = CityPalette.RoadSurface,
        topLeft = Offset(topLeft.x + bandOffset, topLeft.y),
        size = Size(bandW, tilePx),
        alpha = alpha,
    )
}

fun DrawScope.drawIntersectionT(topLeft: Offset, tilePx: Float, missingArm: CardinalDir, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    when (missingArm) {
        CardinalDir.N -> {
            // has S, E, W — horizontal band + bottom half of vertical
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x, topLeft.y + bandOffset), Size(tilePx, bandW), alpha = alpha)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y + tilePx / 2f), Size(bandW, tilePx / 2f), alpha = alpha)
        }
        CardinalDir.S -> {
            // has N, E, W — horizontal band + top half of vertical
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x, topLeft.y + bandOffset), Size(tilePx, bandW), alpha = alpha)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y), Size(bandW, tilePx / 2f), alpha = alpha)
        }
        CardinalDir.E -> {
            // has N, S, W — vertical band + left half of horizontal
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y), Size(bandW, tilePx), alpha = alpha)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x, topLeft.y + bandOffset), Size(tilePx / 2f, bandW), alpha = alpha)
        }
        CardinalDir.W -> {
            // has N, S, E — vertical band + right half of horizontal
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y), Size(bandW, tilePx), alpha = alpha)
            drawRect(CityPalette.RoadSurface, Offset(topLeft.x + tilePx / 2f, topLeft.y + bandOffset), Size(tilePx / 2f, bandW), alpha = alpha)
        }
    }
}

fun DrawScope.drawRoundabout(topLeft: Offset, tilePx: Float, @Suppress("UNUSED_PARAMETER") alpha: Float) {
    val bandW = tilePx * 0.55f
    val bandOffset = (tilePx - bandW) / 2f
    val center = Offset(topLeft.x + tilePx / 2f, topLeft.y + tilePx / 2f)
    val islandRadius = tilePx * 0.2f

    // X-shape road bands
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x, topLeft.y + bandOffset), Size(tilePx, bandW), alpha = alpha)
    drawRect(CityPalette.RoadSurface, Offset(topLeft.x + bandOffset, topLeft.y), Size(bandW, tilePx), alpha = alpha)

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
