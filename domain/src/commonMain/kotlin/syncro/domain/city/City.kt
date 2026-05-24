package syncro.domain.city

import syncro.domain.simulation.BalanceConfig

data class City internal constructor(
    val tiles: Map<TilePos, TileType>,
    val topology: TopologyGraph,  // derived from tiles; rebuilt after city growth
    val buildings: Map<BuildingId, Building>,
    val day: Int,
) {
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
        )
    }
}
