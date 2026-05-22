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
    // road cells where vehicles enter or exit; a vehicle arriving at any entrance cell
    // is considered to have reached this building and disappears on the next tick
    val entrances: List<CellPos>,
) {
    init {
        require(parkedVehicleCount >= 0) { "parkedVehicleCount must be non-negative" }
    }
}
