package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import syncro.app.game.GameViewModel
import syncro.domain.city.City
import syncro.domain.city.TilePos
import syncro.domain.city.TileType

private const val SCROLL_ZOOM_SPEED = 0.1f

@OptIn(ExperimentalComposeUiApi::class)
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

    // Viewport state persists across recompositions; scale=0 is the "not yet initialised" sentinel.
    // Holding the MutableState explicitly lets the pointerInput lambda always access the live object
    // even after the enclosing composable recomposes (avoids stale-capture from `by` delegation).
    val viewportState = remember(city) { mutableStateOf(ViewportTransform(0f, 0f, 0f)) }
    var viewport by viewportState

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val pointer = event.changes.firstOrNull() ?: return@onPointerEvent
                val scrollY = pointer.scrollDelta.y
                if (scrollY == 0f) return@onPointerEvent
                val mousePos = pointer.position
                val rawZoom = (1f - scrollY * SCROLL_ZOOM_SPEED).coerceAtLeast(0.1f)
                val old = viewportState.value
                // Clamp scale first, then derive offset from the *effective* zoom so the
                // camera never drifts when scale is already at its minimum or maximum.
                val scaleClamped = ViewportTransform(old.offsetX, old.offsetY, old.scale * rawZoom)
                    .clamp(canvasSize, cityTileBounds, tileSizePx)
                val effectiveZoom = scaleClamped.scale / old.scale
                val newOffsetX = mousePos.x * (1f - effectiveZoom) + old.offsetX * effectiveZoom
                val newOffsetY = mousePos.y * (1f - effectiveZoom) + old.offsetY * effectiveZoom
                viewportState.value = ViewportTransform(newOffsetX, newOffsetY, scaleClamped.scale)
                    .clamp(canvasSize, cityTileBounds, tileSizePx)
            }
            .pointerInput(city) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val old = viewportState.value
                    val scaleClamped = ViewportTransform(old.offsetX, old.offsetY, old.scale * zoom)
                        .clamp(canvasSize, cityTileBounds, tileSizePx)
                    val effectiveZoom = scaleClamped.scale / old.scale
                    val newOffsetX = centroid.x * (1f - effectiveZoom) + old.offsetX * effectiveZoom + pan.x
                    val newOffsetY = centroid.y * (1f - effectiveZoom) + old.offsetY * effectiveZoom + pan.y
                    viewportState.value = ViewportTransform(newOffsetX, newOffsetY, scaleClamped.scale)
                        .clamp(canvasSize, cityTileBounds, tileSizePx)
                }
            },
    ) {
        canvasSize = size

        // Initialise viewport on first valid canvas size (scale=0 sentinel)
        if (viewport.scale == 0f) {
            if (size.width > 0f && size.height > 0f) {
                viewportState.value = ViewportTransform.fitCity(cityTileBounds, size)
            }
            return@Canvas
        }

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
