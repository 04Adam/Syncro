package syncro.domain.city

import syncro.domain.simulation.BalanceConfig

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
    // closedSide names the direction of the closed wall; open arm = closedSide.opposite()
    data class DeadEnd(val closedSide: CardinalDir) : TileType
    data object BuildingPart : TileType  // visual only; no topology contribution
    data object Empty : TileType
    // TODO: river and other non-road blocked tiles
}

fun CardinalDir.opposite(): CardinalDir = when (this) {
    CardinalDir.N -> CardinalDir.S
    CardinalDir.S -> CardinalDir.N
    CardinalDir.E -> CardinalDir.W
    CardinalDir.W -> CardinalDir.E
}

fun CardinalDir.rotate90CW(): CardinalDir = when (this) {
    CardinalDir.N -> CardinalDir.E
    CardinalDir.E -> CardinalDir.S
    CardinalDir.S -> CardinalDir.W
    CardinalDir.W -> CardinalDir.N
}

fun CardinalDir.rotate90CCW(): CardinalDir = when (this) {
    CardinalDir.N -> CardinalDir.W
    CardinalDir.W -> CardinalDir.S
    CardinalDir.S -> CardinalDir.E
    CardinalDir.E -> CardinalDir.N
}

fun TileType.isIntersectionTile(): Boolean = when (this) {
    is TileType.IntersectionT,
    TileType.IntersectionX,
    TileType.Roundabout,
    is TileType.DeadEnd -> true
    TileType.TurnNE,
    TileType.TurnNW,
    TileType.TurnSE,
    TileType.TurnSW,
    TileType.StraightH,
    TileType.StraightV,
    TileType.BuildingPart,
    TileType.Empty -> false
}

fun TileType.isStraightRoadTile(): Boolean =
    this == TileType.StraightH || this == TileType.StraightV

fun TileType.isPerpendicularStraight(dir: CardinalDir): Boolean = when (dir) {
    CardinalDir.E, CardinalDir.W -> this == TileType.StraightV
    CardinalDir.N, CardinalDir.S -> this == TileType.StraightH
}

fun TileType.isRoadTile(): Boolean = when (this) {
    TileType.StraightH,
    TileType.StraightV,
    TileType.TurnNE,
    TileType.TurnNW,
    TileType.TurnSE,
    TileType.TurnSW -> true
    is TileType.IntersectionT,
    TileType.IntersectionX,
    TileType.Roundabout,
    is TileType.DeadEnd,
    TileType.BuildingPart,
    TileType.Empty -> false
}

// Returns connected arms for all traversable tile types (road and intersection).
// Empty for BuildingPart, Empty, and any future non-traversable tile.
fun TileType.allConnectedArms(): Set<CardinalDir> = when (this) {
    TileType.StraightH -> setOf(CardinalDir.E, CardinalDir.W)
    TileType.StraightV -> setOf(CardinalDir.N, CardinalDir.S)
    TileType.TurnNE    -> setOf(CardinalDir.N, CardinalDir.E)
    TileType.TurnNW    -> setOf(CardinalDir.N, CardinalDir.W)
    TileType.TurnSE    -> setOf(CardinalDir.S, CardinalDir.E)
    TileType.TurnSW    -> setOf(CardinalDir.S, CardinalDir.W)
    else               -> connectedArms()
}

// Returns connected arms for intersection tiles only; empty for all other tile types.
fun TileType.connectedArms(): Set<CardinalDir> = when (this) {
    is TileType.IntersectionT -> CardinalDir.entries.filter { it != missingArm }.toSet()
    TileType.IntersectionX,
    TileType.Roundabout -> setOf(CardinalDir.N, CardinalDir.S, CardinalDir.E, CardinalDir.W)
    is TileType.DeadEnd -> setOf(closedSide.opposite())
    else -> emptySet()
}

fun TileType.isControllableIntersection(): Boolean = when (this) {
    TileType.IntersectionX, is TileType.IntersectionT -> true
    else -> false
}

// Exit direction for a road tile given the arm the vehicle entered from.
fun TileType.roadExitDir(entryArm: CardinalDir): CardinalDir = when (this) {
    TileType.StraightH, TileType.StraightV -> entryArm.opposite()
    TileType.TurnNE -> if (entryArm == CardinalDir.N) CardinalDir.E else CardinalDir.N
    TileType.TurnNW -> if (entryArm == CardinalDir.N) CardinalDir.W else CardinalDir.N
    TileType.TurnSE -> if (entryArm == CardinalDir.S) CardinalDir.E else CardinalDir.S
    TileType.TurnSW -> if (entryArm == CardinalDir.S) CardinalDir.W else CardinalDir.S
    else -> error("roadExitDir called on non-road tile: $this")
}

// NS cell count for a road tile: straight tiles use cellsRoadStraight; turn tiles use
// cellsRoadTurnOuter (left/outer arc) or cellsRoadTurnInner (right/inner arc).
fun TileType.roadCells(entryArm: CardinalDir, config: BalanceConfig): Int = when (this) {
    TileType.StraightH, TileType.StraightV -> config.cellsRoadStraight
    TileType.TurnNE -> if (entryArm == CardinalDir.N) config.cellsRoadTurnOuter else config.cellsRoadTurnInner
    TileType.TurnNW -> if (entryArm == CardinalDir.N) config.cellsRoadTurnInner else config.cellsRoadTurnOuter
    TileType.TurnSE -> if (entryArm == CardinalDir.S) config.cellsRoadTurnInner else config.cellsRoadTurnOuter
    TileType.TurnSW -> if (entryArm == CardinalDir.S) config.cellsRoadTurnOuter else config.cellsRoadTurnInner
    else -> error("roadCells called on non-road tile: $this")
}
