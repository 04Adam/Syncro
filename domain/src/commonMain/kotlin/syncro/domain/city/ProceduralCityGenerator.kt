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

        val initialHooks = pass1(random, tiles, centre)
        val remainingHooks = pass2(random, tiles, centre, initialHooks) ?: return null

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

    // Extends the city from growth hooks until initialMinIntersections is reached.
    // Returns remaining hooks for Stage 3, or null if frontier exhausts before the target.
    private fun pass2(
        random: Random,
        tiles: MutableMap<TilePos, TileType>,
        centre: TilePos,
        initialHooks: List<GrowthHook>,
    ): List<GrowthHook>? {
        val frontier = initialHooks.toMutableList()

        while (tiles.values.count { it.isIntersectionTile() } < config.initialMinIntersections) {
            if (frontier.isEmpty()) return null

            // Pick a hook from the least-populated quadrant (random tiebreak)
            val counts = intersectionsPerQuadrant(tiles, centre)
            val minCount = counts.min()
            val candidates = frontier.filter { counts[quadrant(it.pos, centre)] == minCount }
            val h = candidates[random.nextInt(candidates.size)]
            frontier.remove(h)

            val L = 2 + random.nextInt(3)
            val terminal = stepN(h.pos, h.dir, L + 1)

            // Skip if terminal or any intermediate tile is already occupied
            if (terminal in tiles) continue
            if ((1..L).any { stepN(h.pos, h.dir, it) in tiles }) continue

            // Place L straight tiles between h.pos and terminal
            val segType = inferTileType(setOf(h.dir.opposite(), h.dir))
            for (i in 1..L) tiles[stepN(h.pos, h.dir, i)] = segType

            // Determine terminal's connected arms from existing neighbours
            val naturalArms = mutableSetOf(h.dir.opposite())
            for (d in CardinalDir.entries) {
                if (d != h.dir.opposite() && terminal.step(d) in tiles) naturalArms += d
            }
            // Augment to at least 3 arms (IntersectionT minimum); missing arm is the growth dir
            val terminalArms: Set<CardinalDir> = if (naturalArms.size >= 3) naturalArms
                else CardinalDir.entries.toSet() - h.dir

            tiles[terminal] = inferTileType(terminalArms)

            // Arms declared by the intersection but not yet road-connected become new hooks
            val openArms = terminalArms - naturalArms
            frontier += openArms.map { GrowthHook(terminal, it) }
        }

        return frontier
    }

    // ── Quadrant helpers ───────────────────────────────────────────────

    // 0=NW, 1=NE, 2=SW, 3=SE relative to centre
    private fun quadrant(pos: TilePos, centre: TilePos): Int = when {
        pos.col <= centre.col && pos.row <= centre.row -> 0
        pos.col > centre.col  && pos.row <= centre.row -> 1
        pos.col <= centre.col                          -> 2
        else                                           -> 3
    }

    private fun intersectionsPerQuadrant(tiles: Map<TilePos, TileType>, centre: TilePos): IntArray {
        val counts = IntArray(4)
        for ((pos, type) in tiles) {
            if (type.isIntersectionTile()) counts[quadrant(pos, centre)]++
        }
        return counts
    }

    private fun stepN(pos: TilePos, dir: CardinalDir, n: Int): TilePos {
        var p = pos
        repeat(n) { p = p.step(dir) }
        return p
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
