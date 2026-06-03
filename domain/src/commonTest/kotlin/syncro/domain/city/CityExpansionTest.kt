package syncro.domain.city

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CityExpansionTest {

    // HardCodedCity: col 2–28, row 2–24; TilePos(0,0) is outside the bounding box.
    // TilePos(5,2) is a StraightH tile on the perimeter road, not already used by any building
    // entrance, so a new building there will appear cleanly in buildingEntrancesMap.

    private val base          = HardCodedCityGenerator().generate(Random.Default)
    private val newBuildingId = BuildingId("new-office")
    private val newTilePos    = TilePos(0, 0)
    private val entranceTile  = TilePos(5, 2)    // StraightH on the perimeter road at row 2

    private val stubExpansion = CityExpansion(
        expansionId  = "e1",
        newTiles     = mapOf(newTilePos to TileType.StraightH),
        newBuildings = listOf(
            Building(
                id                = newBuildingId,
                type              = BuildingType.Office,
                entrances         = listOf(entranceTile),
                occupiedTiles     = setOf(newTilePos),
            )
        ),
    )

    // ── 1. revealExpansion merges tiles, rebuilds topology, recomputes gaussian ──

    @Test
    fun `new tile key appears in expanded city tiles`() {
        val expanded = base.revealExpansion(stubExpansion)
        assertTrue(expanded.tiles.containsKey(newTilePos), "Expected new tile at $newTilePos")
    }

    @Test
    fun `new building appears in topology buildingEntrancesMap after expansion`() {
        val expanded = base.revealExpansion(stubExpansion)
        assertNotNull(
            expanded.topology.buildingEntrancesMap[newBuildingId],
            "Expected $newBuildingId in buildingEntrancesMap",
        )
        assertTrue(
            expanded.topology.buildingEntrancesMap.getValue(newBuildingId).isNotEmpty(),
            "buildingEntrancesMap entry must be non-empty",
        )
    }

    @Test
    fun `gaussianSpatialMap is recomputed to include new tile position`() {
        val original = base.gaussianSpatialMap.weightAt(newTilePos)
        val expanded = base.revealExpansion(stubExpansion)
        val updated  = expanded.gaussianSpatialMap.weightAt(newTilePos)
        assertEquals(0f, original, "New tile must not be in original gaussian map")
        assertTrue(updated > 0f, "New tile must have positive weight in expanded gaussian map")
    }

    // ── 2. Original City instance is unchanged (immutable) ───────────────────

    @Test
    fun `original city is unchanged after revealExpansion`() {
        val origTileCount     = base.tiles.size
        val origBuildingCount = base.buildings.size

        base.revealExpansion(stubExpansion)

        assertEquals(origTileCount,     base.tiles.size,     "Original tile count must not change")
        assertEquals(origBuildingCount, base.buildings.size, "Original building count must not change")
        assertFalse(base.tiles.containsKey(newTilePos),       "Original city must not contain new tile")
        assertFalse(base.buildings.containsKey(newBuildingId), "Original city must not contain new building")
    }

    // ── 3. NoOpCityExpansionGenerator always returns empty CityExpansion ─────

    @Test
    fun `NoOpCityExpansionGenerator generateExpansion returns empty CityExpansion`() {
        val generator  = NoOpCityExpansionGenerator(HardCodedCityGenerator())
        val expansion = generator.generateExpansion(base, Random.Default)
        assertTrue(expansion.newTiles.isEmpty(),    "Expected empty newTiles")
        assertTrue(expansion.newBuildings.isEmpty(), "Expected empty newBuildings")
    }

    @Test
    fun `NoOpCityExpansionGenerator delegates generate to wrapped generator`() {
        val generator = NoOpCityExpansionGenerator(HardCodedCityGenerator())
        val city      = generator.generate(Random.Default)
        assertEquals(base.buildings.size, city.buildings.size, "Should produce same building count as delegate")
    }

    // ── 4. revealExpansion with empty expansion leaves city unchanged ─────────

    @Test
    fun `revealExpansion with empty CityExpansion leaves tiles and buildings unchanged`() {
        val expanded = base.revealExpansion(CityExpansion.empty())
        assertEquals(base.tiles,     expanded.tiles,     "Tiles must be identical after empty expansion")
        assertEquals(base.buildings, expanded.buildings, "Buildings must be identical after empty expansion")
    }
}
