package syncro.ui.game

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.pointer.positionChange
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
import syncro.ui.hud.HUDLayer

private const val SCROLL_ZOOM_SPEED = 0.1f
// How long a signal-tier evolution marker must be held to upgrade to the next tier.
private const val HOLD_TO_UPGRADE_MS = 700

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
    val touchSlop = with(density) { 4.dp.toPx() }

    // Hold-to-upgrade state for signal-tier evolution markers: the held intersection and the fill
    // progress [0,1] driving the animation. SignalPlacementLayer renders these; the gesture below
    // owns them. heldMarker == null means no active hold.
    var heldMarker by remember(city) { mutableStateOf<IntersectionId?>(null) }
    var holdProgress by remember(city) { mutableFloatStateOf(0f) }

    // The intersection whose cycle-length slider editor is open, or null when none is. Tapping a
    // FixedTime intersection's cycle clock opens it; tapping the editor's scrim closes it.
    var cycleEditorTarget by remember(city) { mutableStateOf<IntersectionId?>(null) }
    LaunchedEffect(heldMarker) {
        val id = heldMarker
        if (id == null) {
            holdProgress = 0f
            return@LaunchedEffect
        }
        Animatable(0f).animateTo(1f, tween(HOLD_TO_UPGRADE_MS, easing = LinearEasing)) {
            holdProgress = value
        }
        // Fill completed → evolve to whatever the next tier is right now, then release the hold.
        val current = viewModel.renderFrame.value.nextSnapshot.intersectionControl[id]?.signalTier
        current?.let(::nextSignalTier)?.let { next ->
            viewModel.dispatch(PlayerAction.UpgradeSignalTier(id, next))
        }
        heldMarker = null
    }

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
                .pointerInput(viewportState, city) {
                    // Single decision point for intersection gestures, so hold and tap never compete
                    // for the down: a press on an affordable evolution marker runs the hold-to-upgrade
                    // fill; any other press is a tap that advances a manual intersection's phase. The
                    // down is left unconsumed in the tap path so detectTransformGestures (separate) can
                    // still take over for pan/zoom when the pointer moves.
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val vp = viewportState.value
                        if (vp.scale <= 0f) return@awaitEachGesture
                        val world = Offset(
                            (down.position.x - vp.offsetX) / vp.scale,
                            (down.position.y - vp.offsetY) / vp.scale,
                        )
                        val snapshot = viewModel.renderFrame.value.nextSnapshot
                        val marker = signalMarkerAt(snapshot, world, tileSizePx)
                        if (marker != null) {
                            // Hold-to-upgrade: fill while pressed, cancel on release or drag past slop.
                            down.consume()
                            heldMarker = marker
                            var cancelled = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) break // released
                                if (change.positionChange().getDistance() > touchSlop) {
                                    cancelled = true
                                    break
                                }
                                change.consume()
                            }
                            // If the fill already completed it cleared heldMarker itself.
                            if (cancelled || heldMarker == marker) heldMarker = null
                        } else {
                            // Tap (null = a pan/zoom took over).
                            waitForUpOrCancellation() ?: return@awaitEachGesture
                            // A tap on a FixedTime intersection's cycle clock opens its slider editor.
                            // Checked first via the precise circular hit-test, since the clock sits at a
                            // sub-tile offset that tile-flooring would misattribute.
                            val cycleClock = cycleClockMarkerAt(snapshot, world, tileSizePx)
                            if (cycleClock != null) {
                                cycleEditorTarget = cycleClock
                                return@awaitEachGesture
                            }
                            // Otherwise → advance a manual intersection's phase.
                            val tilePos = TilePos(
                                col = floor(world.x / tileSizePx).toInt(),
                                row = floor(world.y / tileSizePx).toInt(),
                            )
                            val intersectionId = IntersectionId(tilePos)
                            val isControllable = city.tiles[tilePos]?.isControllableIntersection() == true
                            val isManual = snapshot
                                .intersectionControl[intersectionId]?.signalTier is SignalTier.ManualControl
                            if (isControllable && isManual) {
                                viewModel.dispatch(PlayerAction.AdvancePhase(intersectionId))
                            }
                        }
                    }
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
                heldMarker = heldMarker,
                holdProgress = holdProgress,
            )
        }

        // Cycle-length clock affordance beside every automatic-tier intersection.
        if (viewport.scale > 0f) {
            CycleLengthLayer(
                viewModel = viewModel,
                viewport = viewport,
                editorTarget = cycleEditorTarget,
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
            frameNs = frameNs,
            modifier = Modifier.fillMaxSize()
        )

        // Cycle-length slider editor, modal above everything while a cycle clock is selected.
        cycleEditorTarget?.let { target ->
            CycleLengthEditor(
                viewModel = viewModel,
                target = target,
                onDismiss = { cycleEditorTarget = null },
            )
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
