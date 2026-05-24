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
    fun revealExpansion(expansion: CityExpansion, config: BalanceConfig = BalanceConfig()): City {
        val newTiles     = tiles + expansion.newTiles
        val newBuildings = buildings + expansion.newBuildings.associateBy { it.id }
        return create(newTiles, newBuildings, day, config)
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
