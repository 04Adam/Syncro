package syncro.domain.city

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GrowthHooksTest {

    private fun hooksAt(tiles: Map<TilePos, TileType>, pos: TilePos): Set<CardinalDir> =
        findGrowthHooks(tiles).filter { it.pos == pos }.map { it.dir }.toSet()

    // ── Per tile-type hook directions ─────────────────────────────────────────

    @Test
    fun `StraightH contributes N and S hooks`() {
        val tiles = mapOf(TilePos(0, 0) to TileType.StraightH)
        assertEquals(setOf(CardinalDir.N, CardinalDir.S), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `StraightV contributes E and W hooks`() {
        val tiles = mapOf(TilePos(0, 0) to TileType.StraightV)
        assertEquals(setOf(CardinalDir.E, CardinalDir.W), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `TurnNE contributes S and W hooks`() {
        val tiles = mapOf(TilePos(0, 0) to TileType.TurnNE)
        assertEquals(setOf(CardinalDir.S, CardinalDir.W), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `TurnNW contributes S and E hooks`() {
        val tiles = mapOf(TilePos(0, 0) to TileType.TurnNW)
        assertEquals(setOf(CardinalDir.S, CardinalDir.E), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `TurnSE contributes N and W hooks`() {
        val tiles = mapOf(TilePos(0, 0) to TileType.TurnSE)
        assertEquals(setOf(CardinalDir.N, CardinalDir.W), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `TurnSW contributes N and E hooks`() {
        val tiles = mapOf(TilePos(0, 0) to TileType.TurnSW)
        assertEquals(setOf(CardinalDir.N, CardinalDir.E), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `IntersectionT contributes hook only in missing arm direction`() {
        val tiles = mapOf(TilePos(0, 0) to TileType.IntersectionT(CardinalDir.E))
        assertEquals(setOf(CardinalDir.E), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `DeadEnd contributes hooks in all three non-connected directions`() {
        // DeadEnd(closedSide=N) connects only S (the open arm).
        // N extends it straight → StraightV; E/W turn it into a Turn tile — all valid promotions.
        val tiles = mapOf(TilePos(0, 0) to TileType.DeadEnd(CardinalDir.N))
        assertEquals(setOf(CardinalDir.N, CardinalDir.E, CardinalDir.W), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `IntersectionX contributes no hooks`() {
        val tiles = mapOf(TilePos(0, 0) to TileType.IntersectionX)
        assertTrue(hooksAt(tiles, TilePos(0, 0)).isEmpty())
    }

    // ── Non-traversable tiles produce no hooks ────────────────────────────────

    @Test
    fun `BuildingPart contributes no hooks`() {
        assertTrue(findGrowthHooks(mapOf(TilePos(0, 0) to TileType.BuildingPart)).isEmpty())
    }

    @Test
    fun `Empty contributes no hooks`() {
        assertTrue(findGrowthHooks(mapOf(TilePos(0, 0) to TileType.Empty)).isEmpty())
    }

    // ── Occupied neighbour suppresses the hook in that direction ─────────────

    @Test
    fun `StraightH has no N hook when northern position is occupied`() {
        val tiles = mapOf(
            TilePos(0, 0) to TileType.StraightH,
            TilePos(0, -1) to TileType.StraightV,  // North of (0,0)
        )
        // N is occupied → no N hook; S is empty → S hook only
        assertEquals(setOf(CardinalDir.S), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `DeadEnd loses only the hook whose direction is occupied`() {
        // N position is occupied — no N hook. E and W are still empty — those hooks remain.
        val tiles = mapOf(
            TilePos(0, 0)  to TileType.DeadEnd(CardinalDir.N),
            TilePos(0, -1) to TileType.StraightH,  // occupies the N position
        )
        assertEquals(setOf(CardinalDir.E, CardinalDir.W), hooksAt(tiles, TilePos(0, 0)))
    }

    @Test
    fun `BuildingPart neighbour suppresses hook in that direction`() {
        val tiles = mapOf(
            TilePos(0, 0) to TileType.StraightH,
            TilePos(0, -1) to TileType.BuildingPart, // North
        )
        assertEquals(setOf(CardinalDir.S), hooksAt(tiles, TilePos(0, 0)))
    }

    // ── Multi-tile map produces correct aggregate ─────────────────────────────

    @Test
    fun `segment with terminal produces hooks on all unconnected open sides`() {
        // StraightH at (-1,0) and (1,0), IntersectionT(missingArm=S) at (0,0) — a simple T
        val tiles = mapOf(
            TilePos(-1, 0) to TileType.StraightH,
            TilePos(0, 0)  to TileType.IntersectionT(CardinalDir.S),
            TilePos(1, 0)  to TileType.StraightH,
        )
        // StraightH at (-1,0): N and S are empty → 2 hooks
        assertEquals(setOf(CardinalDir.N, CardinalDir.S), hooksAt(tiles, TilePos(-1, 0)))
        // IntersectionT(missingArm=S) at (0,0): only S is unconnected and empty → 1 hook
        assertEquals(setOf(CardinalDir.S), hooksAt(tiles, TilePos(0, 0)))
        // StraightH at (1,0): N and S are empty → 2 hooks
        assertEquals(setOf(CardinalDir.N, CardinalDir.S), hooksAt(tiles, TilePos(1, 0)))
    }
}
