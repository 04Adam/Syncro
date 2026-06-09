package syncro.ui.game

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import syncro.app.game.GameViewModel
import syncro.app.game.UserFeedback
import syncro.domain.city.BuildingId
import syncro.domain.city.City
import syncro.ui.hud.HudPalette
import syncro.ui.hud.rememberHudTypography

// How long each popup stays on screen before it is removed.
private const val POPUP_DURATION_MS = 1000L
// Small lead-in before the label appears, so it surfaces a beat after the car settles in.
private const val POPUP_DELAY_MS = 150L
// How far (screen-space dp) the label drifts upward over its lifetime.
private const val POPUP_RISE_DP = 42f
// Positive money green, with a dark halo so it stays legible over any building/road colour.
private val MoneyPositive = Color(0xFF2E9E44)
private val MONEY_HALO = Shadow(color = HudPalette.TextHalo, offset = Offset.Zero, blurRadius = 5f)

// One live floating label. `anchorWorld` is the world-space point (tile units × tileSizePx) the
// label hovers over; it is reprojected through the live viewport each frame so the label stays
// pinned to its building even while the camera pans or zooms.
private class MoneyPopup(
    val id: Long,
    val anchorWorld: Offset,
    val amount: Float,
    val bornMs: Long,
)

/**
 * Transient "+§reward" labels that pop over a building each time a vehicle finishes its trip there.
 * Collects [UserFeedback.TripReward] from the view model, spawns a label at the building's location,
 * and animates it upward while fading out over [POPUP_DURATION_MS], then removes it.
 *
 * Sits above the city/vehicle layers and is purely decorative — it never consumes pointer input, so
 * taps still reach the game canvas below.
 */
@Composable
fun MoneyPopupLayer(
    viewModel: GameViewModel,
    viewport: ViewportTransform,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }
    val risePx = with(density) { POPUP_RISE_DP.dp.toPx() }

    // Single monotonic time origin shared by spawn-time stamping and the per-frame animation clock.
    val epoch = remember { TimeSource.Monotonic.markNow() }
    val popups = remember { SnapshotStateList<MoneyPopup>() }

    // Spawn a popup per arrival, anchored at the building's centre. The city is read fresh from the
    // latest frame so nightly-grown buildings resolve correctly.
    LaunchedEffect(viewModel) {
        var nextId = 0L
        viewModel.feedback.collect { event ->
            if (event !is UserFeedback.TripReward) return@collect
            val city = viewModel.renderFrame.value.nextSnapshot.city
            val anchor = city.buildingCentreWorld(event.buildingId, tileSizePx) ?: return@collect
            popups.add(MoneyPopup(nextId++, anchor, event.amount, epoch.elapsedNow().inWholeMilliseconds))
        }
    }

    // Per-frame clock that drives the rise/fade animation and prunes expired popups. The state is
    // only written while popups are live, so an idle layer does not recompose every frame.
    var frameMs by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { ms -> if (popups.isNotEmpty()) frameMs = epoch.elapsedNow().inWholeMilliseconds }
            if (popups.isNotEmpty()) {
                popups.removeAll { frameMs - it.bornMs >= POPUP_DELAY_MS + POPUP_DURATION_MS }
            }
        }
    }

    if (viewport.scale <= 0f) return

    Box(modifier = modifier.fillMaxSize()) {
        for (popup in popups) {
            key(popup.id) {
                // Animation runs only after the lead-in delay; before that the label is held invisible.
                val animMs = frameMs - popup.bornMs - POPUP_DELAY_MS
                val progress = (animMs.toFloat() / POPUP_DURATION_MS).coerceIn(0f, 1f)
                // Reproject onto the screen through the current viewport, then drift up and fade.
                val screenX = popup.anchorWorld.x * viewport.scale + viewport.offsetX
                val screenY = popup.anchorWorld.y * viewport.scale + viewport.offsetY - risePx * progress
                // Quick fade-in over the first fifth, fade-out over the rest; invisible during the delay.
                val labelAlpha = when {
                    animMs < 0 -> 0f
                    progress < 0.2f -> progress / 0.2f
                    else -> (1f - progress) / 0.8f
                }.coerceIn(0f, 1f)

                // Centre the label horizontally on the anchor and lift it just above the screen point.
                var labelSize by remember { mutableStateOf(IntSize.Zero) }
                MaterialTheme(typography = rememberHudTypography()) {
                    Text(
                        text = "+§${popup.amount.roundToInt().coerceAtLeast(1)}",
                        color = MoneyPositive,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelLarge.copy(shadow = MONEY_HALO),
                        modifier = Modifier
                            .onSizeChanged { labelSize = it }
                            .offset {
                                IntOffset(
                                    x = (screenX - labelSize.width / 2f).roundToInt(),
                                    y = (screenY - labelSize.height / 2f).roundToInt(),
                                )
                            }
                            .alpha(labelAlpha),
                    )
                }
            }
        }
    }
}

// World-space point at the centre of a building's footprint, or null if the building is unknown.
private fun City.buildingCentreWorld(id: BuildingId, tileSizePx: Float): Offset? {
    val tiles = buildings[id]?.occupiedTiles ?: return null
    if (tiles.isEmpty()) return null
    val minCol = tiles.minOf { it.col }
    val maxCol = tiles.maxOf { it.col }
    val minRow = tiles.minOf { it.row }
    val maxRow = tiles.maxOf { it.row }
    return Offset(
        x = (minCol + maxCol + 1) / 2f * tileSizePx,
        y = (minRow + maxRow + 1) / 2f * tileSizePx,
    )
}
