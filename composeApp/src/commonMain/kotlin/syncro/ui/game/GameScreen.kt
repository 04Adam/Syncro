package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import syncro.app.game.GameViewModel
import syncro.domain.city.City
import syncro.domain.city.TilePos
import syncro.domain.city.TileType

@Composable
fun GameScreen(viewModel: GameViewModel) {
    val gameState by viewModel.gameState.collectAsState()
    val city = gameState.city

    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }

    val buildingRects = remember(city) {
        city.buildings.values.associate { b ->
            b.id to b.occupiedTiles.boundingRect(tileSizePx)
        }
    }

    var canvasSize by remember { mutableStateOf(Size.Zero) }

    val cityTileBounds = remember(city) { city.tileBounds(tileSizePx) }

    val viewport = remember(city, canvasSize) {
        ViewportTransform.fitCity(cityTileBounds, canvasSize)
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        canvasSize = size

        drawRect(color = CityPalette.Background)

        withTransform({
            translate(viewport.offsetX, viewport.offsetY)
            scale(viewport.scale, viewport.scale, pivot = Offset.Zero)
        }) {
            for ((pos, type) in city.tiles) {
                if (type == TileType.BuildingPart || type == TileType.Empty) continue
                val topLeft = Offset(pos.col * tileSizePx, pos.row * tileSizePx)
                drawTile(type, topLeft, tileSizePx, alpha = 1f)
            }

            for (building in city.buildings.values) {
                val rect = buildingRects[building.id] ?: continue
                drawBuilding(rect, building.type, alpha = 1f)
            }
        }
    }
}

private fun Set<TilePos>.boundingRect(tileSizePx: Float): Rect {
    val minCol = minOf { it.col }
    val minRow = minOf { it.row }
    val maxCol = maxOf { it.col }
    val maxRow = maxOf { it.row }
    return Rect(
        left = minCol * tileSizePx,
        top = minRow * tileSizePx,
        right = (maxCol + 1) * tileSizePx,
        bottom = (maxRow + 1) * tileSizePx,
    )
}

private fun City.tileBounds(tileSizePx: Float): Rect {
    if (tiles.isEmpty()) return Rect(0f, 0f, 0f, 0f)
    val cols = tiles.keys.map { it.col }
    val rows = tiles.keys.map { it.row }
    return Rect(
        left = cols.min() * tileSizePx,
        top = rows.min() * tileSizePx,
        right = (cols.max() + 1) * tileSizePx,
        bottom = (rows.max() + 1) * tileSizePx,
    )
}
