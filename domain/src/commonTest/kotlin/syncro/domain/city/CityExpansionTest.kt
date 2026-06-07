package syncro.domain.city

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CityEvolutionTest {

    // HardCodedCity: col 2–28, row 2–24; TilePos(0,0) is outside the bounding box.
    // TilePos(5,2) is a StraightH tile on the perimeter road, not already used by any building
    // entrance, so a new building there will appear cleanly in buildingEntrancesMap.

    private val base          = HardCodedCityGenerator().generate(Random.Default)
    private val newBuildingId = BuildingId("new-office")
    private val newTilePos    = TilePos(0, 0)
    private val entranceTile  = TilePos(5, 2)    // StraightH on the perimeter road at row 2

    private val stubEvolution = CityEvolution(
        id           = "e1",
        newTiles     = mapOf(newTilePos to TileType.StraightH),
        newBuildings = listOf(
            Building(
                id                = newBuildingId,
                type              = BuildingType.Office,
                entrances         = listOf(entranceTile),
                occupiedTiles     = setOf(newTilePos),
            )
        ),
        modifiedTiles      = emptyMap(),
        removedTiles       = emptySet(),
        removedBuildings   = emptySet(),
        removedIntersections = emptySet(),
    )

    // ── 1. applyEvolution merges tiles, rebuilds topology, recomputes gaussian ──

    @Test
    fun `new tile key appears in evolved city tiles`() {
        val evolved = base.applyEvolution(stubEvolution)
        assertTrue(evolved.tiles.containsKey(newTilePos), "Expected new tile at $newTilePos")
    }

    @Test
    fun `new building appears in topology buildingEntrancesMap after evolution`() {
        val evolved = base.applyEvolution(stubEvolution)
        assertNotNull(
            evolved.topology.buildingEntrancesMap[newBuildingId],
            "Expected $newBuildingId in buildingEntrancesMap",
        )
        assertTrue(
            evolved.topology.buildingEntrancesMap.getValue(newBuildingId).isNotEmpty(),
            "buildingEntrancesMap entry must be non-empty",
        )
    }

    @Test
    fun `gaussianSpatialMap is recomputed to include new tile position`() {
        val original = base.gaussianSpatialMap.weightAt(newTilePos)
        val evolved  = base.applyEvolution(stubEvolution)
        val updated  = evolved.gaussianSpatialMap.weightAt(newTilePos)
        assertEquals(0f, original, "New tile must not be in original gaussian map")
        assertTrue(updated > 0f, "New tile must have positive weight in evolved gaussian map")
    }

    // ── 2. Original City instance is unchanged (immutable) ───────────────────

    @Test
    fun `original city is unchanged after applyEvolution`() {
        val origTileCount     = base.tiles.size
        val origBuildingCount = base.buildings.size

        base.applyEvolution(stubEvolution)

        assertEquals(origTileCount,     base.tiles.size,     "Original tile count must not change")
        assertEquals(origBuildingCount, base.buildings.size, "Original building count must not change")
        assertFalse(base.tiles.containsKey(newTilePos),       "Original city must not contain new tile")
        assertFalse(base.buildings.containsKey(newBuildingId), "Original city must not contain new building")
    }

    // ── 3. NoOpCityEvolutionGenerator always returns empty CityEvolution ──────

    @Test
    fun `NoOpCityEvolutionGenerator generateEvolution returns empty CityEvolution`() {
        val generator = NoOpCityEvolutionGenerator(HardCodedCityGenerator())
        val evolution = generator.generateEvolution(base, Random.Default)
        assertTrue(evolution.newTiles.isEmpty(),        "Expected empty newTiles")
        assertTrue(evolution.newBuildings.isEmpty(),    "Expected empty newBuildings")
        assertTrue(evolution.modifiedTiles.isEmpty(),   "Expected empty modifiedTiles")
        assertTrue(evolution.removedTiles.isEmpty(),    "Expected empty removedTiles")
        assertTrue(evolution.removedBuildings.isEmpty(),"Expected empty removedBuildings")
    }

    @Test
    fun `NoOpCityEvolutionGenerator delegates generate to wrapped generator`() {
        val generator = NoOpCityEvolutionGenerator(HardCodedCityGenerator())
        val city      = generator.generate(Random.Default)
        assertEquals(base.buildings.size, city.buildings.size, "Should produce same building count as delegate")
    }

    // ── 4. applyEvolution with empty evolution leaves city unchanged ──────────

    @Test
    fun `applyEvolution with empty CityEvolution leaves tiles and buildings unchanged`() {
        val evolved = base.applyEvolution(CityEvolution.empty())
        assertEquals(base.tiles,     evolved.tiles,     "Tiles must be identical after empty evolution")
        assertEquals(base.buildings, evolved.buildings, "Buildings must be identical after empty evolution")
    }

    // ── 5. modifiedTiles promotion is applied ─────────────────────────────────

    @Test
    fun `modifiedTiles overwrites an existing tile type`() {
        // Pick a known StraightH tile from the base city and "promote" it via modifiedTiles.
        val targetPos = TilePos(3, 2)   // StraightH on top perimeter
        val promotionEvolution = CityEvolution(
            id               = "promo",
            newTiles         = emptyMap(),
            newBuildings     = emptyList(),
            modifiedTiles    = mapOf(targetPos to TileType.IntersectionT(CardinalDir.N)),
            removedTiles     = emptySet(),
            removedBuildings = emptySet(),
            removedIntersections = emptySet(),
        )
        val evolved = base.applyEvolution(promotionEvolution)
        assertEquals(
            TileType.IntersectionT(CardinalDir.N),
            evolved.tiles[targetPos],
            "modifiedTiles must overwrite the existing tile",
        )
    }

    // ── 6. removedTiles are absent from evolved city ──────────────────────────

    @Test
    fun `removedTiles are absent from evolved city`() {
        val targetPos = TilePos(3, 2)   // StraightH on top perimeter
        val removalEvolution = CityEvolution(
            id               = "remove",
            newTiles         = emptyMap(),
            newBuildings     = emptyList(),
            modifiedTiles    = emptyMap(),
            removedTiles     = setOf(targetPos),
            removedBuildings = emptySet(),
            removedIntersections = emptySet(),
        )
        val evolved = base.applyEvolution(removalEvolution)
        assertFalse(evolved.tiles.containsKey(targetPos), "Removed tile must not appear in evolved city")
    }
}
