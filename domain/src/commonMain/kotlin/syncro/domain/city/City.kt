package syncro.domain.city

data class City(
    val tiles: Map<TilePos, TileType>,
    val topology: TopologyGraph,  // derived from tiles; rebuilt after city growth
    val buildings: Map<BuildingId, Building>,
    val day: Int,
)
