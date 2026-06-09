package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import syncro.app.game.GameViewModel
import syncro.app.util.GameLogger
import syncro.domain.city.City
import syncro.domain.city.IntersectionId
import syncro.domain.city.TilePos
import syncro.domain.city.TileType
import syncro.domain.city.isControllableIntersection
import syncro.domain.simulation.PlayerAction
import syncro.domain.traffic.SignalTier
import syncro.domain.traffic.SignalTierType
import syncro.ui.hud.HUDLayer

private const val SCROLL_ZOOM_SPEED = 0.1f

@Composable
fun GameScreen(viewModel: GameViewModel) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val city = renderFrame.nextSnapshot.city
    val balance = renderFrame.nextSnapshot.config
    val geometry = remember(city, balance) {
        LaneGeometryBuilder.build(city.topology, city.tiles, city.buildings, balance)
    }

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

    // T023: frame-rate loop — drives recomposition at display refresh rate instead of game-tick rate.
    var frameNs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        // T025: log once per tick — count frames rendered during each tick's interpolation window,
        // then report fps when the next tick arrives (renderFrame.lastTickNs advances).
        var frameCount = 0
        var lastLoggedTickNs = 0L
        while (true) {
            withFrameNanos {
                frameNs = viewModel.epochMark.elapsedNow().inWholeNanoseconds
                frameCount++
                val rf = viewModel.renderFrame.value
                if (rf.lastTickNs != lastLoggedTickNs && lastLoggedTickNs > 0L) {
                    val fps = frameCount * 1_000_000_000.0 / rf.tickIntervalNs
                    val logAlpha = ((frameNs - rf.lastTickNs).toDouble() / rf.tickIntervalNs.toDouble())
                        .coerceIn(0.0, 1.0)
                    GameLogger.log("Render", "fps=${"%.1f".format(fps)} α=${"%.4f".format(logAlpha)}")
                    frameCount = 0
                }
                if (rf.lastTickNs != lastLoggedTickNs) lastLoggedTickNs = rf.lastTickNs
            }
        }
    }

    // T024: interpolation factor in [0, 1] — reserved for future vehicle animation (FR-008, FR-009).
    // α is intentionally unused inside draw* calls in this branch; the parameter slot is in place.
    val alpha = ((frameNs - renderFrame.lastTickNs).toDouble() / renderFrame.tickIntervalNs.toDouble())
        .coerceIn(0.0, 1.0).toFloat()

    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .scrollZoom { scrollY, mousePos ->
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
                }
                .pointerInput(viewportState, city) {
                    detectTapGestures { screenPos ->
                        val vp = viewportState.value
                        if (vp.scale <= 0f) return@detectTapGestures
                        val worldX = (screenPos.x - vp.offsetX) / vp.scale
                        val worldY = (screenPos.y - vp.offsetY) / vp.scale
                        val snapshot = viewModel.renderFrame.value.nextSnapshot

                        // 1. "+" placement marker: convert a manual intersection to an automatic
                        //    (FixedTime) signal that cycles phases via cycleLength + split.
                        val hitRadius = SIGNAL_PLUS_HIT_RADIUS_TILES * tileSizePx
                        val plusTarget = snapshot.intersectionControl.keys.firstOrNull { id ->
                            if (!showsSignalPlus(id, snapshot)) return@firstOrNull false
                            val c = signalPlusMarkerCenter(id.tilePos, tileSizePx)
                            val dx = worldX - c.x
                            val dy = worldY - c.y
                            dx * dx + dy * dy <= hitRadius * hitRadius
                        }
                        if (plusTarget != null) {
                            viewModel.dispatch(
                                PlayerAction.UpgradeSignalTier(plusTarget, SignalTierType.FIXED_TIME)
                            )
                            return@detectTapGestures
                        }

                        // 2. Otherwise, manual phase advance on the tapped intersection tile.
                        val tilePos = TilePos(
                            col = floor(worldX / tileSizePx).toInt(),
                            row = floor(worldY / tileSizePx).toInt(),
                        )
                        val intersectionId = IntersectionId(tilePos)
                        val isControllable = city.tiles[tilePos]?.isControllableIntersection() == true
                        val isManual = snapshot
                            .intersectionControl[intersectionId]?.signalTier is SignalTier.ManualControl
                        if (isControllable && isManual) {
                            viewModel.dispatch(PlayerAction.AdvancePhase(intersectionId))
                        }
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
                    drawBuildingEntrances(building, tileSizePx)
                }
            }
        }

        // Signal-phase overlay above city tiles, below vehicles.
        if (viewport.scale > 0f) {
            SignalPhaseLayer(
                viewModel = viewModel,
                viewport = viewport,
                geometry = geometry,
            )
        }

        // Vehicle layer rendered on top of city tiles (T043, FR-016)
        if (viewport.scale > 0f) {
            VehicleLayer(
                viewModel = viewModel,
                viewport = viewport,
                frameNs = frameNs,
                geometry = geometry,
            )
        }

        // "+" affordance for placing automatic signals, above vehicles so it is never hidden.
        if (viewport.scale > 0f) {
            SignalPlacementLayer(
                viewModel = viewModel,
                viewport = viewport,
            )
        }

        // Floating "+§reward" labels over buildings as vehicles complete their trips.
        if (viewport.scale > 0f) {
            MoneyPopupLayer(
                viewModel = viewModel,
                viewport = viewport,
            )
        }

        VignetteLayer()

        // HUD overlay
        HUDLayer(
            viewModel = viewModel,
            modifier = Modifier.fillMaxSize()
        )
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
