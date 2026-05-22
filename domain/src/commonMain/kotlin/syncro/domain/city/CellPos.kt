package syncro.domain.city

// A discrete position in the Nagel–Schreckenberg simulation: a specific cell on a
// directed topology edge. cell 0 is the cell adjacent to the edge's source node.
data class CellPos(val edgeId: EdgeId, val cell: Int) {
    init {
        require(cell >= 0) { "cell index must be non-negative" }
    }
}
