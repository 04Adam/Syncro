package syncro.domain.city

sealed interface BuildingType {
    data object Residential : BuildingType
    data object Office : BuildingType
    data object ShoppingMall : BuildingType
    data object MultiLevelGarage : BuildingType
    data object CarDealership : BuildingType
}

data class Building(
    val id: BuildingId,
    val type: BuildingType,
    val parkedVehicleCount: Int,
    // neighbouring road tiles where vehicles enter or exit this building;
    // stored as TilePos so CityGenerator can produce them before the topology graph exists.
    // The corresponding CellPos values are derived from these TilePos values after
    // TopologyGraph construction and used by the simulation layer.
    val entrances: List<TilePos>,
    val occupiedTiles: Set<TilePos>,
) {
    init {
        require(parkedVehicleCount >= 0) { "parkedVehicleCount must be non-negative" }
        require(occupiedTiles.isNotEmpty()) { "occupiedTiles must not be empty" }
    }
}
