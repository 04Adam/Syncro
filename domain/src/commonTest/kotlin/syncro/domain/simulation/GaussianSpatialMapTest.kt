package syncro.domain.simulation

import syncro.domain.city.TilePos
import syncro.domain.city.TileType
import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GaussianSpatialMapTest {

    private fun grid(cols: Int, rows: Int): Map<TilePos, TileType> =
        (0 until cols).flatMap { c -> (0 until rows).map { r -> TilePos(c, r) to TileType.StraightH } }.toMap()

    @Test
    fun `center tile has higher weight than corner tile`() {
        val tiles = grid(20, 20)
        val map = GaussianSpatialMap.compute(tiles, BalanceConfig())

        val centerWeight = map.weightAt(TilePos(10, 10))
        val cornerWeight = map.weightAt(TilePos(0, 0))

        assertTrue(centerWeight > cornerWeight, "Center ($centerWeight) must exceed corner ($cornerWeight)")
    }

    @Test
    fun `weightAt returns 0f for tiles not in map`() {
        val tiles = grid(10, 10)
        val map = GaussianSpatialMap.compute(tiles, BalanceConfig())

        assertEquals(0f, map.weightAt(TilePos(100, 100)))
    }

    @Test
    fun `very large sigma produces near-uniform weights`() {
        val tiles = grid(10, 10)
        // Enormous sigma → distribution approaches uniform
        val config = BalanceConfig(gaussianBaseSigmaTiles = 1_000_000f)
        val map = GaussianSpatialMap.compute(tiles, config)

        val centerWeight = map.weightAt(TilePos(5, 5))
        val cornerWeight = map.weightAt(TilePos(0, 0))

        assertTrue(
            cornerWeight / centerWeight > 0.99f,
            "With huge sigma, corner/center ratio should be > 0.99, got ${cornerWeight / centerWeight}",
        )
    }

    @Test
    fun `sigma scales proportionally with city radius - exact weight check`() {
        // 20x20 city: cityRadius = max(20,20)/2 = 10.0
        // Default config: gaussianBaseSigmaTiles=20, referenceRadiusTiles=50
        // sigma = 20 * (10.0 / 50.0) = 4.0, 2σ² = 32.0
        // center = (9.5, 9.5); TilePos(0,0): dx=-9.5, dy=-9.5, dist²=180.5
        val largeSigma = 4.0
        val largeTiles = grid(20, 20)
        val config = BalanceConfig(gaussianBaseSigmaTiles = 20f, referenceRadiusTiles = 50f)
        val largeMap = GaussianSpatialMap.compute(largeTiles, config)

        val largeExpected = exp(-180.5 / (2 * largeSigma * largeSigma)).toFloat()
        assertEquals(largeExpected, largeMap.weightAt(TilePos(0, 0)), 1e-6f)

        // 10x10 city: cityRadius = max(10,10)/2 = 5.0
        // sigma = 20 * (5.0 / 50.0) = 2.0 — exactly half the large-city sigma, proportional to radius
        // center = (4.5, 4.5); TilePos(0,0): dx=-4.5, dy=-4.5, dist²=40.5
        val smallSigma = 2.0
        val smallTiles = grid(10, 10)
        val smallMap = GaussianSpatialMap.compute(smallTiles, config)

        val smallExpected = exp(-40.5 / (2 * smallSigma * smallSigma)).toFloat()
        assertEquals(smallExpected, smallMap.weightAt(TilePos(0, 0)), 1e-6f)
    }
}
