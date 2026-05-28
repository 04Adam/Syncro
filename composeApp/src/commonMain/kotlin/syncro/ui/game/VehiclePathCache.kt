package syncro.ui.game

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import syncro.domain.city.EdgeId
import syncro.domain.city.TopologyGraph
import syncro.domain.city.VehicleId
import syncro.domain.vehicle.Vehicle
import syncro.domain.vehicle.VehicleState

class VehiclePathCache {
    // Snapshot visible to the rendering thread. Replaced atomically after each update.
    @Volatile var paths: Map<VehicleId, VehicleRenderedPath> = emptyMap()
        private set

    // Called from Dispatchers.Default after each game tick.
    // Computes new paths for spawned vehicles and re-computes for rerouted vehicles.
    // Removes paths for despawned vehicles.
    suspend fun update(
        vehicles: List<Vehicle>,
        topology: TopologyGraph,
        geometry: GeometryCache,
    ) {
        val current = paths
        val updated = coroutineScope {
            vehicles.mapNotNull { vehicle ->
                val moving = vehicle.state as? VehicleState.Moving ?: return@mapNotNull null
                async {
                    val existing = current[vehicle.id]
                    val path = if (existing != null && existing.routeSignature == moving.remainingRoute) {
                        existing
                    } else {
                        buildPath(moving.remainingRoute, topology, geometry)
                    }
                    vehicle.id to path
                }
            }.awaitAll()
        }
        paths = updated.toMap()
    }

    private fun buildPath(
        route: List<EdgeId>,
        topology: TopologyGraph,
        geometry: GeometryCache,
    ): VehicleRenderedPath {
        val edgeStartArcLengths = FloatArray(route.size + 1)
        val arcLengthPerCell = FloatArray(route.size)
        var cumulative = 0f
        for (i in route.indices) {
            edgeStartArcLengths[i] = cumulative
            val edgeId = route[i]
            val cellCount = topology.edges[edgeId]?.cellCount?.coerceAtLeast(1) ?: 1
            val arcLen = geometry.laneByEdge[edgeId]?.tileLength ?: 0f
            arcLengthPerCell[i] = arcLen / cellCount
            cumulative += arcLen
        }
        edgeStartArcLengths[route.size] = cumulative
        return VehicleRenderedPath(
            routeSignature = route,
            edgeStartArcLengths = edgeStartArcLengths,
            arcLengthPerCell = arcLengthPerCell,
            totalArcLength = cumulative,
        )
    }
}
