package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import syncro.app.game.GameState
import syncro.app.game.GameViewModel
import syncro.domain.city.IntersectionId
import syncro.domain.city.TilePos
import syncro.domain.city.isControllableIntersection
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.PlayerAction
import syncro.domain.traffic.SignalTier

// Visible radius of the cycle-length clock affordance, in tile units (scaled by the canvas zoom).
private const val CYCLE_CLOCK_RADIUS_TILES = 0.16f
// Press hit radius — a little larger than the visible disc for easier targeting.
private const val CYCLE_CLOCK_HIT_RADIUS_TILES = 0.24f

// Same position as signalPlusMarkerCenter: top-right corner of the intersection tile. The two markers
// are never on screen simultaneously (clock = day, plus = night), so they share the slot without overlap.
internal fun cycleClockMarkerCenter(tilePos: TilePos, tileSizePx: Float): Offset =
    Offset(x = (tilePos.col + 1f) * tileSizePx, y = tilePos.row * tileSizePx)

// True when an intersection should show the cycle-length clock: during the day, at a controllable X/T
// intersection whose tier is automatic (FixedTime or higher). Not shown at night — SignalPlacementLayer
// owns that slot then.
internal fun showsCycleClock(id: IntersectionId, snapshot: GameState): Boolean {
    if (snapshot.time.phase == DayPhase.NIGHT) return false
    val tier = snapshot.intersectionControl[id]?.signalTier ?: return false
    if (tier is SignalTier.ManualControl) return false
    return snapshot.city.tiles[id.tilePos]?.isControllableIntersection() == true
}

// The cycle-length clock whose disc contains the given world-space point, if any. Shared hit-test so
// GameScreen's gesture handling and this layer's drawing stay in sync.
internal fun cycleClockMarkerAt(snapshot: GameState, world: Offset, tileSizePx: Float): IntersectionId? {
    val hitR = CYCLE_CLOCK_HIT_RADIUS_TILES * tileSizePx
    return snapshot.intersectionControl.keys.firstOrNull { id ->
        if (!showsCycleClock(id, snapshot)) return@firstOrNull false
        val c = cycleClockMarkerCenter(id.tilePos, tileSizePx)
        val dx = world.x - c.x
        val dy = world.y - c.y
        dx * dx + dy * dy <= hitR * hitR
    }
}

// Purely visual layer: draws the small cycle-length clock beside every automatic-tier intersection.
// The clock for the intersection whose editor is currently open is highlighted. All input (the tap to
// open the editor) lives in GameScreen; this layer only reads the selection it is given.
@Composable
fun CycleLengthLayer(
    viewModel: GameViewModel,
    viewport: ViewportTransform,
    editorTarget: IntersectionId?,
    modifier: Modifier = Modifier,
) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val snapshot = renderFrame.nextSnapshot
    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }

    Canvas(modifier = modifier.fillMaxSize()) {
        if (viewport.scale <= 0f) return@Canvas
        withTransform({
            translate(viewport.offsetX, viewport.offsetY)
            scale(viewport.scale, viewport.scale, pivot = Offset.Zero)
        }) {
            val discRadius = CYCLE_CLOCK_RADIUS_TILES * tileSizePx
            for (id in snapshot.intersectionControl.keys) {
                if (!showsCycleClock(id, snapshot)) continue
                drawCycleClockMarker(
                    center = cycleClockMarkerCenter(id.tilePos, tileSizePx),
                    discRadius = discRadius,
                    active = id == editorTarget,
                )
            }
        }
    }
}

// Slider overlay for adjusting one intersection's cycle length, shown while a cycle-length clock is
// selected. Reads the live cycle length from the snapshot and dispatches SetCycleLength as the player
// drags; tapping the surrounding scrim dismisses it. Mirrors the manual-intersection model where a tap
// directly drives a PlayerAction with no confirmation step.
@Composable
fun CycleLengthEditor(
    viewModel: GameViewModel,
    target: IntersectionId,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val snapshot = renderFrame.nextSnapshot
    val control = snapshot.intersectionControl[target] ?: run {
        onDismiss()
        return
    }
    val config = snapshot.config
    val cycleLength = control.cycleLength

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        // Scrim: a tap anywhere outside the card dismisses the editor.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(target) { detectTapGestures { onDismiss() } },
        )
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(),
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                // Swallow taps on the card so they never reach the dismissing scrim behind it.
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Cycle length")
                    Text("$cycleLength ticks")
                }
                Slider(
                    value = cycleLength.toFloat(),
                    onValueChange = { v ->
                        viewModel.dispatch(PlayerAction.SetCycleLength(target, v.roundToInt()))
                    },
                    valueRange = config.minCycleLengthTicks.toFloat()..config.maxCycleLengthTicks.toFloat(),
                    steps = (config.maxCycleLengthTicks - config.minCycleLengthTicks - 1).coerceAtLeast(0),
                )
            }
        }
    }
}
