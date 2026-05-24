package syncro.domain.city

data class CityExpansion(
    val expansionId: String,
    val newTiles: Map<TilePos, TileType>,
    val newBuildings: List<Building>,
) {
    companion object {
        fun empty(id: String = "") = CityExpansion(id, emptyMap(), emptyList())
    }
}
