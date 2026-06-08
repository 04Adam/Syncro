package syncro.domain.city

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProceduralCityGeneratorTest {

    private val config = syncro.domain.simulation.BalanceConfig()
    private val gen = ProceduralCityGenerator(config)
    private val city by lazy { gen.generate(Random(42)) }

    // ── Determinism ───────────────────────────────────────────────────────────

    @Test
    fun `generate is deterministic for same seed`() {
        val c1 = gen.generate(Random(42))
        val c2 = gen.generate(Random(42))
        assertEquals(c1.tiles, c2.tiles)
        assertEquals(c1.buildings.keys, c2.buildings.keys)
    }

    // ── Minimum constraints ───────────────────────────────────────────────────

    @Test
    fun `generate satisfies initialMinIntersections`() {
        val count = city.topology.intersections.size
        assertTrue(count >= config.initialMinIntersections,
            "Got $count intersections, need >= ${config.initialMinIntersections}")
    }

    @Test
    fun `generate satisfies initialMinXIntersections`() {
        val count = city.tiles.values.count { it == TileType.IntersectionX }
        assertTrue(count >= config.initialMinXIntersections,
            "Got $count X-intersections, need >= ${config.initialMinXIntersections}")
    }

    @Test
    fun `generate satisfies initialMinResidential`() {
        val count = city.buildings.values.count { it.type == BuildingType.Residential }
        assertTrue(count >= config.initialMinResidential,
            "Got $count Residential, need >= ${config.initialMinResidential}")
    }

    @Test
    fun `generate satisfies initialMinDealerships`() {
        val count = city.buildings.values.count { it.type == BuildingType.CarDealership }
        assertTrue(count >= config.initialMinDealerships,
            "Got $count CarDealership, need >= ${config.initialMinDealerships}")
    }

    @Test
    fun `generate satisfies initialMinFunctional`() {
        val count = city.buildings.values.count {
            it.type == BuildingType.Office || it.type == BuildingType.ShoppingMall
        }
        assertTrue(count >= config.initialMinFunctional,
            "Got $count Office+ShoppingMall, need >= ${config.initialMinFunctional}")
    }

    // ── Structural invariants ─────────────────────────────────────────────────

    @Test
    fun `all road tiles are BFS connected`() {
        val roadTiles = city.tiles.entries
            .filter { (_, t) -> t != TileType.BuildingPart && t != TileType.Empty }
            .map { it.key }.toSet()
        assertTrue(roadTiles.isNotEmpty())
        val visited = mutableSetOf<TilePos>()
        val queue = ArrayDeque(listOf(roadTiles.first()))
        while (queue.isNotEmpty()) {
            val pos = queue.removeFirst()
            if (!visited.add(pos)) continue
            CardinalDir.entries.map { pos.step(it) }.filter { it in roadTiles }.forEach { queue += it }
        }
        assertEquals(roadTiles.size, visited.size,
            "${roadTiles.size - visited.size} road tiles unreachable from the rest")
    }

    @Test
    fun `no dangling intersection arms`() {
        val dangling = verifyArmConsistency(city.tiles)
        assertTrue(dangling.isEmpty(), "Dangling arms at: $dangling")
    }

    @Test
    fun `building occupiedTiles are all BuildingPart`() {
        for ((id, b) in city.buildings) {
            for (pos in b.occupiedTiles) {
                assertEquals(TileType.BuildingPart, city.tiles[pos],
                    "Building $id: tile at $pos is not BuildingPart")
            }
        }
    }

    @Test
    fun `building entrances are road tiles adjacent to footprint`() {
        for ((id, b) in city.buildings) {
            val adjacent = b.occupiedTiles
                .flatMap { pos -> CardinalDir.entries.map { pos.step(it) } }
                .toSet() - b.occupiedTiles
            for (entrance in b.entrances) {
                assertTrue(entrance in adjacent,
                    "Building $id: entrance $entrance not adjacent to building footprint")
                val t = city.tiles[entrance]
                assertTrue(t != null && t != TileType.BuildingPart && t != TileType.Empty,
                    "Building $id: entrance $entrance has non-road tile type $t")
            }
        }
    }

    @Test
    fun `all buildings have topology entrances`() {
        for ((id, _) in city.buildings) {
            val entranceCells = city.topology.buildingEntrancesMap[id]
            assertTrue(!entranceCells.isNullOrEmpty(),
                "Building $id has no entrance cells in topology")
        }
    }

    @Test
    fun `all buildings have topology exit cells`() {
        for ((id, _) in city.buildings) {
            val exitCells = city.topology.exitMap[id]
            assertTrue(!exitCells.isNullOrEmpty(),
                "Building $id has no exit cells in topology")
        }
    }

    // ── generateEvolution ─────────────────────────────────────────────────────

    private val noReconstructionConfig = syncro.domain.simulation.BalanceConfig(reconstructionProbabilityPerNight = 0.0f)
    private val genNoReconstruction = ProceduralCityGenerator(noReconstructionConfig)

    @Test
    fun `generateEvolution newTiles keys do not overlap current tiles`() {
        val evo = gen.generateEvolution(city, Random(1))
        for (pos in evo.newTiles.keys) {
            assertTrue(pos !in city.tiles, "newTiles key $pos already exists in current.tiles")
        }
    }

    @Test
    fun `generateEvolution modifiedTiles keys are all present in current tiles`() {
        val evo = gen.generateEvolution(city, Random(1))
        for (pos in evo.modifiedTiles.keys) {
            assertTrue(pos in city.tiles, "modifiedTiles key $pos not in current.tiles")
        }
    }

    @Test
    fun `generateEvolution never produces removedTiles or removedBuildings`() {
        val base = genNoReconstruction.generate(Random(42))
        val evo = genNoReconstruction.generateEvolution(base, Random(1))
        assertTrue(evo.removedTiles.isEmpty())
        assertTrue(evo.removedBuildings.isEmpty())
        assertTrue(evo.removedIntersections.isEmpty())
    }

    @Test
    fun `generateEvolution result satisfies connectivity invariant after applyEvolution`() {
        val evo = gen.generateEvolution(city, Random(1))
        val evolved = city.applyEvolution(evo)
        val dangling = verifyArmConsistency(evolved.tiles)
        assertTrue(dangling.isEmpty(), "Dangling arms after evolution: $dangling")
        val roadTiles = evolved.tiles.entries
            .filter { (_, t) -> t != TileType.BuildingPart && t != TileType.Empty }
            .map { it.key }.toSet()
        if (roadTiles.isNotEmpty()) {
            val visited = mutableSetOf<TilePos>()
            val queue = ArrayDeque(listOf(roadTiles.first()))
            while (queue.isNotEmpty()) {
                val pos = queue.removeFirst()
                if (!visited.add(pos)) continue
                CardinalDir.entries.map { pos.step(it) }.filter { it in roadTiles }.forEach { queue += it }
            }
            assertEquals(roadTiles.size, visited.size, "Disconnected road tiles after evolution")
        }
    }

    @Test
    fun `generateEvolution passes connectivity invariant over 10 nights`() {
        var current = genNoReconstruction.generate(Random(42))
        val random = Random(99)
        repeat(10) { night ->
            val evo = genNoReconstruction.generateEvolution(current, random)
            current = current.applyEvolution(evo)
            val dangling = verifyArmConsistency(current.tiles)
            assertTrue(dangling.isEmpty(), "Night ${night + 1}: dangling arms at $dangling")
            val roadTiles = current.tiles.entries
                .filter { (_, t) -> t != TileType.BuildingPart && t != TileType.Empty }
                .map { it.key }.toSet()
            if (roadTiles.isNotEmpty()) {
                val visited = mutableSetOf<TilePos>()
                val queue = ArrayDeque(listOf(roadTiles.first()))
                while (queue.isNotEmpty()) {
                    val pos = queue.removeFirst()
                    if (!visited.add(pos)) continue
                    CardinalDir.entries.map { pos.step(it) }.filter { it in roadTiles }.forEach { queue += it }
                }
                assertEquals(roadTiles.size, visited.size, "Night ${night + 1}: disconnected road tiles")
            }
        }
    }

    // ── placeBuildingsEvolution ───────────────────────────────────────────────

    @Test
    fun `placeBuildingsEvolution places buildings with valid entrances and footprints`() {
        val combinedTiles = city.tiles.toMutableMap()
        val placed = gen.placeBuildingsEvolution(
            combinedTiles,
            newTileKeys = city.tiles.keys.toSet(),
            existingBuildings = city.buildings.values,
            centre = TilePos(0, 0),
            random = Random(1),
        )
        for (b in placed) {
            for (entrance in b.entrances) {
                assertTrue(
                    combinedTiles[entrance]?.isStraightRoadTile() == true,
                    "Building ${b.id}: entrance $entrance is not on a straight road tile",
                )
            }
            for (pos in b.occupiedTiles) {
                assertEquals(
                    TileType.BuildingPart, combinedTiles[pos],
                    "Building ${b.id}: tile at $pos should be BuildingPart",
                )
            }
        }
    }

    @Test
    fun `placeBuildingsEvolution returns empty list when no buildable space remains`() {
        // Fill every possible area by running placement repeatedly until nothing is left
        val combinedTiles = city.tiles.toMutableMap()
        val allBuildings = city.buildings.values.toMutableList()
        var iteration = 0
        while (iteration++ < 20) {
            val placed = gen.placeBuildingsEvolution(
                combinedTiles,
                newTileKeys = city.tiles.keys.toSet(),
                existingBuildings = allBuildings,
                centre = TilePos(0, 0),
                random = Random(iteration.toLong()),
            )
            if (placed.isEmpty()) break
            allBuildings += placed
        }
        // Once saturated, a further call must return an empty list without throwing
        val result = gen.placeBuildingsEvolution(
            combinedTiles,
            newTileKeys = city.tiles.keys.toSet(),
            existingBuildings = allBuildings,
            centre = TilePos(0, 0),
            random = Random(99),
        )
        assertTrue(result.isEmpty())
    }

    @Test
    fun `placeBuildingsEvolution prefers areas adjacent to new tile keys`() {
        // Construct a city with two separate straight-road strips separated by empty space.
        // Mark only the eastern strip as "new". Buildings should land on the eastern side first.
        //
        // Layout (col, row):
        //   Western strip:  IntersectionT(-3,0), StraightH(-2,0), StraightH(-1,0), IntersectionT(0,0) [missingArm=S]
        //   Eastern strip:  IntersectionT(2,0),  StraightH(3,0),  StraightH(4,0),  IntersectionT(5,0) [missingArm=S]
        //   (No connection between strips — two isolated segments to produce two isolated building areas.)
        val tiles = mutableMapOf(
            TilePos(-3, 0) to TileType.IntersectionT(CardinalDir.S),
            TilePos(-2, 0) to TileType.StraightH,
            TilePos(-1, 0) to TileType.StraightH,
            TilePos( 0, 0) to TileType.IntersectionT(CardinalDir.S),
            TilePos( 2, 0) to TileType.IntersectionT(CardinalDir.S),
            TilePos( 3, 0) to TileType.StraightH,
            TilePos( 4, 0) to TileType.StraightH,
            TilePos( 5, 0) to TileType.IntersectionT(CardinalDir.S),
        )
        val newTileKeys = setOf(
            TilePos(2, 0), TilePos(3, 0), TilePos(4, 0), TilePos(5, 0),
        )
        val placed = gen.placeBuildingsEvolution(
            tiles, newTileKeys, emptyList(), TilePos(0, 0), Random(42)
        )
        if (placed.isNotEmpty()) {
            // At least the first placed building must be adjacent to the eastern (new) strip
            val newAdjacentPositions = newTileKeys
                .flatMap { pos -> CardinalDir.entries.map { pos.step(it) } }
                .toSet()
            val firstBuilding = placed.first()
            assertTrue(
                firstBuilding.occupiedTiles.any { it in newAdjacentPositions },
                "First placed building should be adjacent to new tile keys, " +
                "but footprint ${firstBuilding.occupiedTiles} has no tile in $newAdjacentPositions",
            )
        }
    }

    // ── Building type placement ───────────────────────────────────────────────

    @Test
    fun `commercial buildings have at least two Office or ShoppingMall buildings`() {
        val commercial = city.buildings.values.filter {
            it.type == BuildingType.Office || it.type == BuildingType.ShoppingMall
        }
        assertTrue(commercial.size >= 2)
    }

    @Test
    fun `exactly one CarDealership exists`() {
        val count = city.buildings.values.count { it.type == BuildingType.CarDealership }
        assertEquals(1, count, "Expected exactly 1 CarDealership, got $count")
    }
}
