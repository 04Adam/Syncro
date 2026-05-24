package syncro.domain.city

data class TilePos(val col: Int, val row: Int)

fun TilePos.step(dir: CardinalDir): TilePos = when (dir) {
    CardinalDir.N -> TilePos(col, row - 1)
    CardinalDir.S -> TilePos(col, row + 1)
    CardinalDir.E -> TilePos(col + 1, row)
    CardinalDir.W -> TilePos(col - 1, row)
}
