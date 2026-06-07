package syncro.domain.city

import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.GaussianSpatialMap

data class City internal constructor(
    val tiles: Map<TilePos, TileType>,
    val topology: TopologyGraph,
    val buildings: Map<BuildingId, Building>,
    val day: Int,
    val gaussianSpatialMap: GaussianSpatialMap,
) {
    fun applyEvolution(evolution: CityEvolution, config: BalanceConfig = BalanceConfig()): City {
        // Step 1: remove removedTiles
        val step1 = tiles - evolution.removedTiles
        // Step 2: overwrite with modifiedTiles (promotions on surviving tiles)
        check(evolution.modifiedTiles.keys.all { it in step1 }) {
            "modifiedTiles keys must all be present after removedTiles removal"
        }
        val step2 = step1 + evolution.modifiedTiles
        // Step 3: merge newTiles (must not overlap surviving tiles)
        check(evolution.newTiles.keys.none { it in step2 }) {
            "newTiles keys must not overlap with surviving tiles"
        }
        val step3 = step2 + evolution.newTiles
        // Step 4: remove removedBuildings, add newBuildings
        val step4 = (buildings - evolution.removedBuildings) +
            evolution.newBuildings.associateBy { it.id }
        // Step 5: rebuild topology unconditionally
        return create(step3, step4, day, config)
    }

    companion object {
        fun create(
            tiles: Map<TilePos, TileType>,
            buildings: Map<BuildingId, Building>,
            day: Int,
            config: BalanceConfig = BalanceConfig(),
        ): City = City(
            tiles = tiles,
            topology = TopologyBuilder(tiles, buildings, config).build(),
            buildings = buildings,
            day = day,
            gaussianSpatialMap = GaussianSpatialMap.compute(tiles, config),
        )
    }
}
