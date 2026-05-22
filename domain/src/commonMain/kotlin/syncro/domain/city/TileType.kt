package syncro.domain.city

enum class CardinalDir { N, S, E, W }

sealed interface TileType {
    data object StraightH : TileType  // horizontal straight road (E↔W)
    data object StraightV : TileType  // vertical straight road (N↔S)
    data object TurnNE : TileType     // curve connecting N and E sides
    data object TurnNW : TileType     // curve connecting N and W sides
    data object TurnSE : TileType     // curve connecting S and E sides
    data object TurnSW : TileType     // curve connecting S and W sides
    data object IntersectionX : TileType
    data class IntersectionT(val missingArm: CardinalDir) : TileType
    data object Roundabout : TileType
    data object BuildingPart : TileType  // visual only; no topology contribution
    data object Empty : TileType
    // TODO: river and other non-road blocked tiles
}
