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

    @Test
    fun `generateEvolution returns empty CityEvolution`() {
        val evo = gen.generateEvolution(city, Random(1))
        assertTrue(evo.newTiles.isEmpty())
        assertTrue(evo.newBuildings.isEmpty())
        assertTrue(evo.modifiedTiles.isEmpty())
        assertTrue(evo.removedTiles.isEmpty())
        assertTrue(evo.removedBuildings.isEmpty())
        assertTrue(evo.removedIntersections.isEmpty())
    }

    @Test
    fun `applyEvolution with result of generateEvolution leaves city unchanged`() {
        val evo = gen.generateEvolution(city, Random(1))
        val evolved = city.applyEvolution(evo)
        assertEquals(city.tiles, evolved.tiles)
        assertEquals(city.buildings, evolved.buildings)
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
