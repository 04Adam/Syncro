package syncro.domain.city

fun verifyArmConsistency(tiles: Map<TilePos, TileType>): List<TilePos> =
    tiles.entries
        .filter { (_, type) -> type.isIntersectionTile() }
        .filter { (pos, type) ->
            type.connectedArms().any { arm -> !armTracesToIntersection(tiles, pos, arm) }
        }
        .map { it.key }

internal fun armTracesToIntersection(tiles: Map<TilePos, TileType>, start: TilePos, arm: CardinalDir): Boolean {
    var pos = start.step(arm)
    var direction = arm
    while (tiles[pos]?.isRoadTile() == true) {
        val tile = tiles.getValue(pos)
        val entryArm = direction.opposite()
        direction = tile.roadExitDir(entryArm)
        pos = pos.step(direction)
    }
    return tiles[pos]?.isIntersectionTile() == true
}
