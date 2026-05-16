package syncro.domain.vehicle

import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.BuildingType
import syncro.domain.city.City
import syncro.domain.city.RoadSegment
import syncro.domain.city.RoadSegmentId
import syncro.domain.city.VehicleId
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import kotlin.random.Random

object VehicleSpawner {

    data class Result(
        val vehicles: List<Vehicle>,
        val buildings: Map<BuildingId, Building>,
        val segments: Map<RoadSegmentId, RoadSegment>,
    )

    fun morningDeparture(
        city: City,
        vehicles: List<Vehicle>,
        dayPhase: DayPhase,
        config: BalanceConfig,
        random: Random,
        idGen: () -> VehicleId,
    ): Result {
        val buildings = city.buildings.toMutableMap()
        val segments = city.segments.toMutableMap()
        val out = vehicles.toMutableList()

        val residentialIds = buildings.values
            .filter { it.type == BuildingType.Residential && it.parkedVehicleCount > 0 }
            .map { it.id }

        for (id in residentialIds) {
            val src = buildings[id] ?: continue
            if (src.parkedVehicleCount <= 0) continue
            val candidates = buildings.values.toList()
            val dest = DestinationSelector.pick(
                source = src.position,
                candidates = candidates,
                dayPhase = dayPhase,
                config = config,
                random = random,
                excludeBuilding = src.id,
            ) ?: continue

            val workingCity = city.copy(segments = segments, buildings = buildings)
            val route = AStarRouter.route(src.nearestIntersection, dest.nearestIntersection, workingCity)
                ?: continue
            if (route.isEmpty()) continue
            val firstSeg = segments[route[0]] ?: continue
            if (firstSeg.currentOccupancy >= firstSeg.capacity) continue

            buildings[src.id] = src.copy(parkedVehicleCount = src.parkedVehicleCount - 1)
            segments[route[0]] = firstSeg.copy(currentOccupancy = firstSeg.currentOccupancy + 1)
            out += Vehicle(
                id = idGen(),
                homeBuilding = src.id,
                currentDestination = dest.id,
                state = VehicleState.EnRoute(route = route, currentSegmentIndex = 0, progressOnSegment = 0f),
                speed = firstSeg.speedLimit,
            )
        }
        return Result(out, buildings, segments)
    }
}
