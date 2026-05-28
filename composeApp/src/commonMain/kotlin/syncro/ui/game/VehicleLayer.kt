package syncro.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import syncro.app.game.GameViewModel
import syncro.domain.city.VehicleId
import syncro.domain.vehicle.VehicleState

// Vehicle render layer (FR-016). Reads RenderFrame from the GameViewModel StateFlow,
// computes the in-tick interpolation parameter t ∈ [0, 1], and iterates the union
// of vehicle IDs present in either snapshot, calling drawVehicle for each.
//
// Wiring into GameScreen is performed in Phase 7 / T043; this composable is the unit
// of integration produced by Phase 6 / T036.
@Composable
fun VehicleLayer(
    viewModel: GameViewModel,
    viewport: ViewportTransform,
    frameNs: Long,
    modifier: Modifier = Modifier,
) {
    val renderFrame by viewModel.renderFrame.collectAsState()
    val density = LocalDensity.current
    val tileSizePx = with(density) { TILE_SIZE_DP.dp.toPx() }
    val city = renderFrame.nextSnapshot.city
    val balance = renderFrame.nextSnapshot.config

    val geometry = remember(city, balance) {
        LaneGeometryBuilder.build(city.topology, city.tiles, city.buildings, balance)
    }

    val pathCache = remember { VehiclePathCache() }
    val nextSnapshot = renderFrame.nextSnapshot
    LaunchedEffect(nextSnapshot) {
        withContext(Dispatchers.Default) {
            pathCache.update(nextSnapshot.vehicles, nextSnapshot.city.topology, geometry)
        }
    }

    val t = ((frameNs - renderFrame.lastTickNs).toDouble() / renderFrame.tickIntervalNs.toDouble())
        .coerceIn(0.0, 1.0)
        .toFloat()

    Canvas(modifier = modifier.fillMaxSize()) {
        if (viewport.scale <= 0f) return@Canvas
        withTransform({
            translate(viewport.offsetX, viewport.offsetY)
            scale(viewport.scale, viewport.scale, pivot = Offset.Zero)
        }) {
            val prevById = renderFrame.prevSnapshot.vehicles.associateBy { it.id }
            val nextById = renderFrame.nextSnapshot.vehicles.associateBy { it.id }
            val allIds: Set<VehicleId> = prevById.keys + nextById.keys
            for (id in allIds) {
                val prev = prevById[id]?.state as? VehicleState.Moving
                val next = nextById[id]?.state as? VehicleState.Moving
                drawVehicle(
                    prevState = prev,
                    nextState = next,
                    t = t,
                    topology = city.topology,
                    geometry = geometry,
                    tileSizePx = tileSizePx,
                    renderedPath = pathCache.paths[id],
                )
            }
        }
    }
}
