package syncro.domain.simulation

import kotlin.math.exp
import kotlin.math.max
import syncro.domain.city.TilePos
import syncro.domain.city.TileType

class GaussianSpatialMap private constructor(
    private val weights: Map<TilePos, Float>,
) {
    fun weightAt(pos: TilePos): Float = weights[pos] ?: 0f

    companion object {
        fun compute(tiles: Map<TilePos, TileType>, config: BalanceConfig): GaussianSpatialMap {
            if (tiles.isEmpty()) return GaussianSpatialMap(emptyMap())

            val minCol = tiles.keys.minOf { it.col }
            val maxCol = tiles.keys.maxOf { it.col }
            val minRow = tiles.keys.minOf { it.row }
            val maxRow = tiles.keys.maxOf { it.row }

            val cityWidth  = maxCol - minCol + 1
            val cityHeight = maxRow - minRow + 1
            val cityRadius = max(cityWidth, cityHeight) / 2.0

            val sigma = config.gaussianBaseSigmaTiles * (cityRadius / config.referenceRadiusTiles)
            if (sigma <= 0) return GaussianSpatialMap(tiles.keys.associateWith { 1f })

            val twoSigmaSq = 2.0 * sigma * sigma
            val centerCol  = (minCol + maxCol) / 2.0
            val centerRow  = (minRow + maxRow) / 2.0

            val weights = tiles.keys.associateWith { pos ->
                val dx = pos.col - centerCol
                val dy = pos.row - centerRow
                exp(-(dx * dx + dy * dy) / twoSigmaSq).toFloat()
            }

            return GaussianSpatialMap(weights)
        }
    }
}
