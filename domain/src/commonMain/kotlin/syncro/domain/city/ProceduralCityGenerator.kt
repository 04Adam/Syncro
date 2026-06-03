package syncro.domain.city

import kotlin.random.Random
import syncro.domain.simulation.BalanceConfig

class ProceduralCityGenerator(private val config: BalanceConfig = BalanceConfig()) : CityGenerator {

    private data class GrowthHook(val pos: TilePos, val dir: CardinalDir)

    override fun generate(random: Random): City {
        val baseSeed = random.nextLong()
        for (attempt in 0 until 50) {
            tryGenerate(Random(baseSeed + attempt))?.let { return it }
        }
        error("ProceduralCityGenerator: generation failed after 50 attempts (base seed $baseSeed)")
    }

    override fun generateEvolution(current: City, random: Random): CityEvolution = CityEvolution.empty()

    private fun tryGenerate(random: Random): City? {
        val tiles = mutableMapOf<TilePos, TileType>()
        val centre = TilePos(0, 0)

        val hooks = pass1(random, tiles, centre)

        // Pass 2 (frontier extension): TODO S2-4
        // Block detection: TODO S2-5
        // Building placement: TODO S2-6
        // Validation and City.create(): TODO S2-7
        return null
    }

    // Lays one horizontal and one vertical arterial corridor through `centre`, places
    // IntersectionX at the crossing and at each of the four corridor endpoints, and returns
    // one GrowthHook per endpoint pointing away from centre.
    private fun pass1(
        random: Random,
        tiles: MutableMap<TilePos, TileType>,
        centre: TilePos,
    ): List<GrowthHook> {
        val segLen = 2 + random.nextInt(3)
        val step = segLen + 1

        val hLeft  = TilePos(centre.col - step, centre.row)
        val hRight = TilePos(centre.col + step, centre.row)
        val vTop   = TilePos(centre.col, centre.row - step)
        val vBot   = TilePos(centre.col, centre.row + step)

        // Fill corridors with straight tiles; intersections are placed afterwards
        for (col in hLeft.col..hRight.col) tiles[TilePos(col, centre.row)] = TileType.StraightH
        for (row in vTop.row..vBot.row)    tiles[TilePos(centre.col, row)] = TileType.StraightV

        // Intersection tiles overwrite the straight tiles at the five junction positions
        tiles[hLeft]  = TileType.IntersectionX
        tiles[hRight] = TileType.IntersectionX
        tiles[vTop]   = TileType.IntersectionX
        tiles[vBot]   = TileType.IntersectionX
        tiles[centre] = TileType.IntersectionX

        return listOf(
            GrowthHook(hLeft,  CardinalDir.W),
            GrowthHook(hRight, CardinalDir.E),
            GrowthHook(vTop,   CardinalDir.N),
            GrowthHook(vBot,   CardinalDir.S),
        )
    }

    private fun bfsConnected(tiles: Map<TilePos, TileType>): Boolean {
        val roads = tiles.entries
            .filter { it.value != TileType.BuildingPart && it.value != TileType.Empty }
            .map { it.key }
        if (roads.isEmpty()) return false
        val roadSet = roads.toHashSet()
        val visited = HashSet<TilePos>(roadSet.size)
        val queue = ArrayDeque<TilePos>()
        queue += roads.first()
        while (queue.isNotEmpty()) {
            val p = queue.removeFirst()
            if (!visited.add(p)) continue
            for (dir in CardinalDir.entries) {
                val n = p.step(dir)
                if (n in roadSet) queue += n
            }
        }
        return visited.size == roadSet.size
    }
}
