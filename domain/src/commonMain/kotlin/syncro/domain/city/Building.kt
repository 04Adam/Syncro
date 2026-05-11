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
    val position: Vec2,
    val type: BuildingType,
    val nearestIntersection: IntersectionId,
    val parkedVehicleCount: Int,
    val capacity: Int,
) {
    init {
        require(parkedVehicleCount >= 0) { "parkedVehicleCount must be non-negative" }
    }
}
