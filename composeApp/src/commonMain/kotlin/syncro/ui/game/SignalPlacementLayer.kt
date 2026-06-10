package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import syncro.app.game.GameState
import syncro.app.game.GameViewModel
import syncro.domain.city.IntersectionId
import syncro.domain.city.TilePos
import syncro.domain.city.isControllableIntersection
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.traffic.SignalTier
import syncro.domain.traffic.SignalTierType

// Visible radius of the marker disc, in tile units (scaled with zoom by the canvas transform).
private const val SIGNAL_PLUS_RADIUS_TILES = 0.22f
// Press hit radius in tile units — a little larger than the visible disc for easier targeting.
internal const val SIGNAL_PLUS_HIT_RADIUS_TILES = 0.30f

// World-space centre (tile units × tileSizePx) of the evolution marker for an intersection: the
// top-right corner of its tile. Shared by the drawing layer and GameScreen's hold hit-test so both
// agree on where the marker is.
internal fun signalPlusMarkerCenter(tilePos: TilePos, tileSizePx: Float): Offset =
    Offset(x = (tilePos.col + 1f) * tileSizePx, y = tilePos.row * tileSizePx)

// The next tier up the ladder (ManualControl → FIXED_TIME → INDUCTIVE_LOOP → CAMERA); null at the
// top tier. Mirrors PlayerActionReducer's private ladder so the UI knows what holding will build.
internal fun nextSignalTier(tier: SignalTier): SignalTierType? = when (tier) {
    is SignalTier.ManualControl -> SignalTierType.FIXED_TIME
    is SignalTier.FixedTime -> SignalTierType.INDUCTIVE_LOOP
    SignalTier.InductiveLoop -> SignalTierType.CAMERA
    SignalTier.TrafficCamera -> null
}

internal fun signalTierCost(target: SignalTierType, config: BalanceConfig): Int = when (target) {
    SignalTierType.MANUAL -> 0
    SignalTierType.FIXED_TIME -> config.costFixedTimeSignal
    SignalTierType.INDUCTIVE_LOOP -> config.costInductiveLoop
    SignalTierType.CAMERA -> config.costTrafficCamera
}

// The tier an intersection currently is — what its marker glyph depicts.
internal fun currentTierType(tier: SignalTier): SignalTierType = when (tier) {
    is SignalTier.ManualControl -> SignalTierType.MANUAL
    is SignalTier.FixedTime -> SignalTierType.FIXED_TIME
    SignalTier.InductiveLoop -> SignalTierType.INDUCTIVE_LOOP
    SignalTier.TrafficCamera -> SignalTierType.CAMERA
}

// True when an intersection should show its tier marker: any controllable X/T intersection
// (roundabouts and dead-ends are never controllable). The marker depicts the current tier, so it
// shows at every tier including the top one — it just stops being holdable there.
internal fun showsSignalPlus(id: IntersectionId, snapshot: GameState): Boolean {
    if (snapshot.intersectionControl[id] == null) return false
    return snapshot.city.tiles[id.tilePos]?.isControllableIntersection() == true
}

// True when an intersection can actually be upgraded right now: signals are only placed during the
// night upgrade window, and only when the next tier is affordable. Otherwise the marker is drawn
// greyed and ignores presses (greyed all through the day, and at night until the player can pay).
internal fun signalPlusEnabled(id: IntersectionId, snapshot: GameState): Boolean {
    if (snapshot.time.phase != DayPhase.NIGHT) return false
    val tier = snapshot.intersectionControl[id]?.signalTier ?: return false
    val next = nextSignalTier(tier) ?: return false
    return snapshot.inventory.currency >= signalTierCost(next, snapshot.config)
}

// The affordable, holdable marker whose disc contains the given world-space point, if any. Shared
// hit-test so GameScreen's gesture handling and this layer's drawing stay in sync.
internal fun signalMarkerAt(snapshot: GameState, world: Offset, tileSizePx: Float): IntersectionId? {
    val hitR = SIGNAL_PLUS_HIT_RADIUS_TILES * tileSizePx
    return snapshot.intersectionControl.keys.firstOrNull { id ->
        if (!showsSignalPlus(id, snapshot) || !signalPlusEnabled(id, snapshot)) return@firstOrNull false
        val c = signalPlusMarkerCenter(id.tilePos, tileSizePx)
        val dx = world.x - c.x
        val dy = world.y - c.y
        dx * dx + dy * dy <= hitR * hitR
    }
}

// Purely visual layer: draws a tier marker beside every controllable intersection. The disc shows the
// glyph of the intersection's current tier (manual / clock / loop / camera), greyed when it cannot be
// upgraded now, and fills as it is held. All input (the hold-to-upgrade gesture) lives in GameScreen;
// this layer only reads the press state it is given. Sits above the vehicle layer so it is never
// hidden.
@Composable
fun SignalPlacementLayer(
    viewModel: GameViewModel,
    viewport: ViewportTransform,
    heldMarker: IntersectionId?,
    holdProgress: Float,
    modifier: Modifier = Modifier,
) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val snapshot = renderFrame.nextSnapshot
    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }

    Canvas(modifier = modifier.fillMaxSize()) {
        if (viewport.scale <= 0f) return@Canvas
        if (snapshot.time.phase != DayPhase.NIGHT) return@Canvas
        withTransform({
            translate(viewport.offsetX, viewport.offsetY)
            scale(viewport.scale, viewport.scale, pivot = Offset.Zero)
        }) {
            val discRadius = SIGNAL_PLUS_RADIUS_TILES * tileSizePx
            for ((id, control) in snapshot.intersectionControl) {
                if (!showsSignalPlus(id, snapshot)) continue
                drawTierMarker(
                    center = signalPlusMarkerCenter(id.tilePos, tileSizePx),
                    discRadius = discRadius,
                    tier = currentTierType(control.signalTier),
                    progress = if (id == heldMarker) holdProgress else 0f,
                    enabled = signalPlusEnabled(id, snapshot),
                )
            }
        }
    }
}
