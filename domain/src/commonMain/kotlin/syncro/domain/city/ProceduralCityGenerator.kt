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
        pass2(random, tiles, centre, initialHooks) ?: return null

        // Arm-stripping pass: demote tiles with unbacked declared arms to DeadEnd or simpler types.
        // Must run before verifyArmConsistency so every remaining declared arm is backed.
        stripDanglingArms(tiles)

        // Validation gate 3: arm consistency (should always pass after stripping; kept as safety net)
        if (verifyArmConsistency(tiles).isNotEmpty()) return null

        val blocks = findBlocks(tiles)
        val minBlocks = config.initialMinResidential + config.initialMinDealerships + config.initialMinFunctional
        if (blocks.size < minBlocks) return null

        val buildings = placeBuildings(tiles, blocks, centre) ?: return null

        // Minimum building-type counts
        if (buildings.count { it.type == BuildingType.Residential } < config.initialMinResidential) return null
        if (buildings.count { it.type == BuildingType.CarDealership } < config.initialMinDealerships) return null
        if (buildings.count { it.type == BuildingType.Office || it.type == BuildingType.ShoppingMall } < config.initialMinFunctional) return null

        if (!bfsConnected(tiles)) return null

        return City.create(tiles, buildings.associateBy { it.id }, day = 1, config = config)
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

        // Register all non-inward arms of each endpoint as growth hooks (3 per endpoint = 12 total).
        // The inward arm is already connected via the corridor; the other three are open.
        val inwardDir = mapOf(hLeft to CardinalDir.E, hRight to CardinalDir.W,
                              vTop  to CardinalDir.S, vBot   to CardinalDir.N)
        return inwardDir.flatMap { (endpoint, inward) ->
            CardinalDir.entries.filter { it != inward }.map { GrowthHook(endpoint, it) }
        }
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

            // Pick a hook from the least-populated quadrant that has at least one hook.
            // counts.min() is not used directly because some quadrants may have no hooks at all;
            // choosing only among quadrants represented in the frontier ensures candidates is non-empty.
            val counts = intersectionsPerQuadrant(tiles, centre)
            val minCountWithHooks = frontier.minOf { counts[quadrant(it.pos, centre)] }
            val candidates = frontier.filter { counts[quadrant(it.pos, centre)] == minCountWithHooks }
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

    // ── Enclosed-block detection ───────────────────────────────────────

    // Returns each 4-connected interior region (non-road, non-exterior) as a Set<TilePos>.
    private fun findBlocks(tiles: Map<TilePos, TileType>): List<Set<TilePos>> {
        if (tiles.isEmpty()) return emptyList()
        val minCol = tiles.keys.minOf { it.col }
        val maxCol = tiles.keys.maxOf { it.col }
        val minRow = tiles.keys.minOf { it.row }
        val maxRow = tiles.keys.maxOf { it.row }

        // Flood-fill from the one-tile border outside the bbox to mark all exterior positions
        val exterior = mutableSetOf<TilePos>()
        val queue = ArrayDeque<TilePos>()
        fun enqueue(p: TilePos) { if (exterior.add(p)) queue += p }

        for (col in (minCol - 1)..(maxCol + 1)) {
            enqueue(TilePos(col, minRow - 1))
            enqueue(TilePos(col, maxRow + 1))
        }
        for (row in (minRow - 1)..(maxRow + 1)) {
            enqueue(TilePos(minCol - 1, row))
            enqueue(TilePos(maxCol + 1, row))
        }
        while (queue.isNotEmpty()) {
            val p = queue.removeFirst()
            for (dir in CardinalDir.entries) {
                val n = p.step(dir)
                if (n.col < minCol - 1 || n.col > maxCol + 1 ||
                    n.row < minRow - 1 || n.row > maxRow + 1) continue
                if (n in exterior) continue
                val t = tiles[n]
                if (t == null || t == TileType.Empty) enqueue(n)
                // road tiles and BuildingPart are barriers — don't flood through them
            }
        }

        // Interior candidates: inside bbox, not a road tile, not exterior
        val roadTypes = setOf<(TileType) -> Boolean>({ it != TileType.BuildingPart && it != TileType.Empty })
        val interior = mutableSetOf<TilePos>()
        for (col in minCol..maxCol) {
            for (row in minRow..maxRow) {
                val p = TilePos(col, row)
                if (p in exterior) continue
                val t = tiles[p]
                if (t == null || t == TileType.Empty) interior += p
            }
        }

        // Connected components of interior positions
        val visited = mutableSetOf<TilePos>()
        val blocks = mutableListOf<Set<TilePos>>()
        for (seed in interior) {
            if (seed in visited) continue
            val component = mutableSetOf<TilePos>()
            val bfsQ = ArrayDeque<TilePos>()
            bfsQ += seed
            while (bfsQ.isNotEmpty()) {
                val p = bfsQ.removeFirst()
                if (!component.add(p)) continue
                for (dir in CardinalDir.entries) {
                    val n = p.step(dir)
                    if (n in interior && n !in component) bfsQ += n
                }
            }
            visited += component
            blocks += component
        }
        return blocks
    }

    // ── Building assignment ─────────────────────────────────────────────

    private fun placeBuildings(
        tiles: MutableMap<TilePos, TileType>,
        blocks: List<Set<TilePos>>,
        centre: TilePos,
    ): List<Building>? {
        fun dist2(block: Set<TilePos>): Double {
            val cx = block.sumOf { it.col }.toDouble() / block.size
            val cy = block.sumOf { it.row }.toDouble() / block.size
            val dx = cx - centre.col
            val dy = cy - centre.row
            return dx * dx + dy * dy
        }

        val sorted = blocks.sortedBy { dist2(it) }

        val typeSeq = listOf(
            BuildingType.Office,
            BuildingType.Office,
            BuildingType.ShoppingMall,
            BuildingType.Residential,
            BuildingType.Residential,
            BuildingType.Residential,
            BuildingType.Residential,
            BuildingType.MultiLevelGarage,
            BuildingType.CarDealership,
        )

        val entranceCount = mutableMapOf<TilePos, Int>()
        val maxPerEntrance = config.cellsRoadStraight - 1
        val result = mutableListOf<Building>()
        var idCounter = 0

        for ((idx, block) in sorted.withIndex()) {
            val type = typeSeq.getOrElse(idx) { BuildingType.Residential }

            // Adjacent road tiles sorted for determinism (col then row)
            val adjacentRoads = block
                .flatMap { pos -> CardinalDir.entries.map { pos.step(it) } }
                .filter { it !in block }
                .filter { p -> tiles[p].let { it != null && it != TileType.BuildingPart && it != TileType.Empty } }
                .toSortedSet(compareBy({ it.col }, { it.row }))

            if (adjacentRoads.isEmpty()) continue  // block not adjacent to any road — skip

            // Pick up to 2 entrance tiles that have capacity remaining
            val entrances = adjacentRoads
                .filter { (entranceCount[it] ?: 0) < maxPerEntrance }
                .take(2)

            if (entrances.isEmpty()) return null  // capacity violation

            for (e in entrances) entranceCount[e] = (entranceCount[e] ?: 0) + 1

            val occupied = block.toSet()
            for (pos in occupied) tiles[pos] = TileType.BuildingPart
            result += Building(BuildingId("b${++idCounter}"), type, entrances, occupied)
        }

        return result
    }

    // Iteratively demotes intersection tiles whose declared arms include unbacked directions.
    // Terminates when a full sweep produces no changes; after this every declared arm points
    // at an actual road or intersection tile, so verifyArmConsistency returns empty.
    private fun stripDanglingArms(tiles: MutableMap<TilePos, TileType>) {
        var changed = true
        while (changed) {
            changed = false
            for (pos in tiles.keys.toList()) {
                val tile = tiles[pos] ?: continue
                val declared = tile.connectedArms()
                if (declared.isEmpty()) continue
                val backed = declared.filter { dir ->
                    tiles[pos.step(dir)]?.let { it.isRoadTile() || it.isIntersectionTile() } == true
                }.toSet()
                if (backed.size < declared.size) {
                    if (backed.isEmpty()) tiles.remove(pos) else tiles[pos] = inferTileType(backed)
                    changed = true
                }
            }
        }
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
