package syncro.domain.vehicle

import kotlin.random.Random
import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.BuildingType
import syncro.domain.city.CellPos
import syncro.domain.city.TopologyGraph
import syncro.domain.city.ShortestPathResult
import syncro.domain.city.shortestPath
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.DepartureAbortReason
import syncro.domain.simulation.DepartureParameters
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GaussianSpatialMap
import syncro.domain.simulation.perfectTravelTime

class VehicleDepartureScheduler(
    private val destinationSelector: VehicleDestinationSelector,
    private val logger: GameLogger,
    private val random: Random,
    private val config: BalanceConfig,
) {
    fun schedule(
        dayPhase: DayPhase,
        departureParams: DepartureParameters,
        buildings: Map<BuildingId, Building>,
        parkedVehiclesByBuilding: Map<BuildingId, List<Vehicle>>,
        topology: TopologyGraph,
        typeWeights: Map<BuildingType, Float>,
        gaussianMap: GaussianSpatialMap,
        occupiedCells: Set<CellPos>,
    ): List<DepartureDecision> {
        val decisions = mutableListOf<DepartureDecision>()

        for ((buildingId, building) in buildings) {
            if (parkedVehiclesByBuilding[buildingId].isNullOrEmpty()) continue

            if (random.nextFloat() >= departureParams.departureProbabilityPerBuilding) continue

            val vehicle = parkedVehiclesByBuilding[buildingId]?.firstOrNull() ?: continue

            val destination = destinationSelector.select(
                vehicleId    = vehicle.id,
                originBuildingId = buildingId,
                dayPhase     = dayPhase,
                buildings    = buildings,
                typeWeights  = typeWeights,
                gaussianMap  = gaussianMap,
            )
            if (destination == null) {
                logger.log(GameLogEvent.DepartureAborted(buildingId, DepartureAbortReason.NO_DESTINATION, dayPhase))
                continue
            }

            val entrances = topology.buildingEntrancesMap[destination] ?: emptyList()
            var exitCell: CellPos? = null
            var pathResult: ShortestPathResult? = null
            for (exit in topology.exitMap[buildingId] ?: emptyList()) {
                pathResult = topology.shortestPath(exit, entrances) ?: continue
                if (exit in occupiedCells) continue
                exitCell = exit
                break
            }
            if (pathResult == null) {
                logger.log(GameLogEvent.DepartureAborted(buildingId, DepartureAbortReason.NO_ROUTE, dayPhase))
                continue
            }
            if (exitCell == null) {
                logger.log(GameLogEvent.DepartureAborted(buildingId, DepartureAbortReason.EXITS_OCCUPIED, dayPhase))
                continue
            }

            logger.log(
                GameLogEvent.DeparturePlanned(
                    vehicleId            = vehicle.id,
                    sourceBuildingId     = buildingId,
                    exitCellPos          = exitCell,
                    destinationBuildingId = destination,
                    dayPhase             = dayPhase,
                )
            )
            decisions.add(
                DepartureDecision(
                    vehicleId            = vehicle.id,
                    sourceBuildingId     = buildingId,
                    exitCellPos          = exitCell,
                    destinationBuildingId = destination,
                    destinationCellPos   = pathResult.destination,
                    route                = pathResult.route,
                    scheduledPerfectTravelTicks = topology.perfectTravelTime(
                        from   = exitCell,
                        to     = pathResult.destination,
                        path   = pathResult.route,
                        config = config,
                    ),
                )
            )
        }

        return decisions
    }
}
