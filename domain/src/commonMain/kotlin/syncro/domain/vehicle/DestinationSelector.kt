package syncro.domain.vehicle

import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.BuildingType
import syncro.domain.city.Vec2
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import kotlin.math.exp
import kotlin.random.Random

object DestinationSelector {

    fun pick(
        source: Vec2,
        candidates: List<Building>,
        dayPhase: DayPhase,
        config: BalanceConfig,
        random: Random,
        excludeBuilding: BuildingId? = null,
    ): Building? {
        val pool = candidates.filter {
            it.id != excludeBuilding && it.parkedVehicleCount < it.capacity
        }
        if (pool.isEmpty()) return null

        val sigma = config.gaussianBaseSigma
        val twoSigmaSq = 2f * sigma * sigma

        val weights = pool.map { b ->
            val dx = b.position.x - source.x
            val dy = b.position.y - source.y
            val distSq = dx * dx + dy * dy
            val spatial = exp(-distSq / twoSigmaSq)
            val key = "${dayPhase.name}_${typeName(b.type)}"
            val typeWeight = config.buildingTypeWeights[key] ?: 1f
            spatial * typeWeight
        }
        val total = weights.sum()
        if (total <= 0f) return pool.random(random)

        val pick = random.nextFloat() * total
        var acc = 0f
        for ((i, w) in weights.withIndex()) {
            acc += w
            if (pick <= acc) return pool[i]
        }
        return pool.last()
    }

    private fun typeName(t: BuildingType): String = when (t) {
        BuildingType.Residential -> "Residential"
        BuildingType.Office -> "Office"
        BuildingType.ShoppingMall -> "ShoppingMall"
        BuildingType.MultiLevelGarage -> "MultiLevelGarage"
        BuildingType.CarDealership -> "CarDealership"
    }
}
