package syncro.domain.city

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HardCodedCityGeneratorTest {

    private val city by lazy { HardCodedCityGenerator().generate() }

    @Test
    fun roadTileCountIsAtLeast200() {
        val count = city.tiles.values.count { it != TileType.BuildingPart && it != TileType.Empty }
        assertTrue(count >= 200, "Expected ≥200 road tiles, got $count")
    }

    @Test
    fun buildingTileCountIsAtLeast50() {
        val count = city.tiles.values.count { it == TileType.BuildingPart }
        assertTrue(count >= 50, "Expected ≥50 building tiles, got $count")
    }

    @Test
    fun atLeast5DistinctBuildings() {
        assertTrue(city.buildings.size >= 5, "Expected ≥5 buildings, got ${city.buildings.size}")
    }

    @Test
    fun intersectionCountIsAtLeast20() {
        val count = city.tiles.values.count { type ->
            type is TileType.IntersectionX || type is TileType.IntersectionT || type is TileType.Roundabout
        }
        assertTrue(count >= 20, "Expected ≥20 intersections, got $count")
    }

    @Test
    fun allIntersectionTArmVariantsPresent() {
        val missingArms = city.tiles.values
            .filterIsInstance<TileType.IntersectionT>()
            .map { it.missingArm }
            .toSet()
        assertEquals(
            CardinalDir.entries.toSet(),
            missingArms,
            "Not all IntersectionT arm variants present, found: $missingArms",
        )
    }

    @Test
    fun allTileTypeNonEmptyVariantsPresent() {
        val present = city.tiles.values.toSet()
        assertTrue(TileType.StraightH in present, "StraightH missing")
        assertTrue(TileType.StraightV in present, "StraightV missing")
        assertTrue(TileType.TurnNE in present, "TurnNE missing")
        assertTrue(TileType.TurnNW in present, "TurnNW missing")
        assertTrue(TileType.TurnSE in present, "TurnSE missing")
        assertTrue(TileType.TurnSW in present, "TurnSW missing")
        assertTrue(TileType.IntersectionX in present, "IntersectionX missing")
        assertTrue(TileType.Roundabout in present, "Roundabout missing")
        assertTrue(TileType.BuildingPart in present, "BuildingPart missing")
        assertTrue(present.any { it is TileType.IntersectionT }, "IntersectionT missing")
    }

    @Test
    fun roadTilesBfsConnectivity() {
        val roadTiles = city.tiles.entries
            .filter { (_, t) -> t != TileType.BuildingPart && t != TileType.Empty }
            .map { it.key }
            .toSet()

        assertTrue(roadTiles.isNotEmpty(), "No road tiles in city")

        val visited = mutableSetOf<TilePos>()
        val queue = ArrayDeque(listOf(roadTiles.first()))
        while (queue.isNotEmpty()) {
            val pos = queue.removeFirst()
            if (!visited.add(pos)) continue
            listOf(
                TilePos(pos.col - 1, pos.row),
                TilePos(pos.col + 1, pos.row),
                TilePos(pos.col, pos.row - 1),
                TilePos(pos.col, pos.row + 1),
            ).filter { it in roadTiles }.forEach { queue.add(it) }
        }

        assertEquals(
            roadTiles.size, visited.size,
            "Not all road tiles reachable: ${roadTiles.size - visited.size} tiles unreachable",
        )
    }

    @Test
    fun everyBuildingHas1Or2Entrances() {
        for ((id, building) in city.buildings) {
            assertTrue(
                building.entrances.size in 1..2,
                "Building $id has ${building.entrances.size} entrances, expected 1..2",
            )
        }
    }

    @Test
    fun allEntrancesAreRoadTilesAdjacentToBuilding() {
        for ((id, building) in city.buildings) {
            val adjacent = building.occupiedTiles.flatMap { pos ->
                listOf(
                    TilePos(pos.col - 1, pos.row),
                    TilePos(pos.col + 1, pos.row),
                    TilePos(pos.col, pos.row - 1),
                    TilePos(pos.col, pos.row + 1),
                )
            }.toSet() - building.occupiedTiles

            for (entrance in building.entrances) {
                assertTrue(
                    entrance in adjacent,
                    "Building $id: entrance $entrance is not adjacent to the building footprint",
                )
                val type = city.tiles[entrance]
                assertTrue(
                    type != null && type != TileType.BuildingPart && type != TileType.Empty,
                    "Building $id: entrance $entrance has non-road tile type $type",
                )
            }
        }
    }

    @Test
    fun everyBuildingHasNonEmptyOccupiedTiles() {
        for ((id, building) in city.buildings) {
            assertTrue(building.occupiedTiles.isNotEmpty(), "Building $id has empty occupiedTiles")
        }
    }

    @Test
    fun buildingOccupiedTilesMatchCityTiles() {
        for ((id, building) in city.buildings) {
            for (tilePos in building.occupiedTiles) {
                assertEquals(
                    TileType.BuildingPart,
                    city.tiles[tilePos],
                    "Building $id: tile at $tilePos is not BuildingPart in city.tiles",
                )
            }
        }
    }
}
