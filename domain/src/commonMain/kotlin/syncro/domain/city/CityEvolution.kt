package syncro.domain.city

data class CityEvolution(
    val id: String,
    val newTiles: Map<TilePos, TileType>,
    val newBuildings: List<Building>,
    val modifiedTiles: Map<TilePos, TileType>,
    val removedTiles: Set<TilePos>,
    val removedBuildings: Set<BuildingId>,
    val removedIntersections: Set<IntersectionId>,
) {
    companion object {
        fun empty(id: String = "") = CityEvolution(
            id, emptyMap(), emptyList(), emptyMap(), emptySet(), emptySet(), emptySet()
        )
    }
}
