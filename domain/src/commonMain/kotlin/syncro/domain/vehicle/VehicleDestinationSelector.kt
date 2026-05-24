package syncro.domain.vehicle

import kotlin.random.Random
import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.BuildingType
import syncro.domain.city.VehicleId
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger
import syncro.domain.simulation.GaussianSpatialMap
import syncro.domain.simulation.SelectionFailureReason

class VehicleDestinationSelector(
    private val logger: GameLogger,
    private val random: Random,
) {
    fun select(
        vehicleId: VehicleId,
        originBuildingId: BuildingId,
        dayPhase: DayPhase,
        buildings: Map<BuildingId, Building>,
        typeWeights: Map<BuildingType, Float>,
        gaussianMap: GaussianSpatialMap,
    ): BuildingId? {
        val candidates = buildings.entries
            .filter { (id, _) -> id != originBuildingId }
            .map { (id, building) ->
                val typeWeight = typeWeights[building.type] ?: 0f
                val spatialWeight = gaussianMap.weightAt(building.occupiedTiles.first())
                id to (typeWeight * spatialWeight)
            }

        val totalWeight = candidates.sumOf { (_, w) -> w.toDouble() }.toFloat()

        if (totalWeight == 0f) {
            logger.log(
                GameLogEvent.DestinationSelectionFailed(
                    vehicleId = vehicleId,
                    originBuildingId = originBuildingId,
                    dayPhase = dayPhase,
                    reason = SelectionFailureReason.NO_VALID_CANDIDATES,
                )
            )
            return null
        }

        val pick = random.nextFloat() * totalWeight
        var cumulative = 0f
        var chosen: BuildingId? = null
        for ((id, weight) in candidates) {
            cumulative += weight
            if (cumulative >= pick) {
                chosen = id
                break
            }
        }
        if (chosen == null) chosen = candidates.last().first

        logger.log(
            GameLogEvent.DestinationSelected(
                vehicleId = vehicleId,
                originBuildingId = originBuildingId,
                destinationBuildingId = chosen,
                dayPhase = dayPhase,
            )
        )
        return chosen
    }
}
