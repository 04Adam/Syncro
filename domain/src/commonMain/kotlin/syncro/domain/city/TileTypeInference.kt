package syncro.domain.city

fun inferTileType(connectedArms: Set<CardinalDir>): TileType {
    require(connectedArms.size in 1..4) {
        "inferTileType requires 1–4 connected arms, got ${connectedArms.size}: $connectedArms"
    }
    return when (connectedArms.size) {
        4 -> TileType.IntersectionX
        3 -> TileType.IntersectionT(missingArm = CardinalDir.entries.first { it !in connectedArms })
        1 -> TileType.DeadEnd(closedSide = connectedArms.first().opposite())
        else -> when {
            CardinalDir.E in connectedArms && CardinalDir.W in connectedArms -> TileType.StraightH
            CardinalDir.N in connectedArms && CardinalDir.S in connectedArms -> TileType.StraightV
            CardinalDir.N in connectedArms && CardinalDir.E in connectedArms -> TileType.TurnNE
            CardinalDir.N in connectedArms && CardinalDir.W in connectedArms -> TileType.TurnNW
            CardinalDir.S in connectedArms && CardinalDir.E in connectedArms -> TileType.TurnSE
            else -> TileType.TurnSW // only remaining case: {S, W}
        }
    }
}
