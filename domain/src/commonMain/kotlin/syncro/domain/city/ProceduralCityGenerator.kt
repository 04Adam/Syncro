package syncro.domain.city

import kotlin.random.Random
import syncro.domain.simulation.BalanceConfig

class ProceduralCityGenerator(private val config: BalanceConfig = BalanceConfig()) : CityGenerator {

    private data class BuildableArea(val tiles: Set<TilePos>, val frontage: Set<TilePos>)

    override fun generate(random: Random): City {
        val baseSeed = random.nextLong()
        for (attempt in 0 until 50) {
            tryGenerate(Random(baseSeed + attempt))?.let { return it }
        }
        error("ProceduralCityGenerator: generation failed after 50 attempts (base seed $baseSeed)")
    }

    override fun generateEvolution(current: City, random: Random): CityEvolution {
        val centre = cityBoundingCentre(current.tiles)
        val hooks = findGrowthHooks(current.tiles)
        if (hooks.isEmpty()) return CityEvolution.empty()

        // Try hooks in quadrant-weighted order until one produces a valid extension.
        val remaining = hooks.toMutableList()
        while (remaining.isNotEmpty()) {
            val counts = intersectionsPerQuadrant(current.tiles, centre)
            val minCount = remaining.minOf { counts[quadrant(it.pos, centre)] }
            val candidates = remaining.filter { counts[quadrant(it.pos, centre)] == minCount }
            val h = candidates[random.nextInt(candidates.size)]
            remaining.remove(h)
            tryExtendHook(current, centre, h, random)?.let { return it }
        }
        return CityEvolution.empty()
    }

    private fun cityBoundingCentre(tiles: Map<TilePos, TileType>): TilePos {
        val road = tiles.entries
            .filter { (_, t) -> t != TileType.BuildingPart && t != TileType.Empty }
            .map { it.key }
        if (road.isEmpty()) return TilePos(0, 0)
        return TilePos((road.minOf { it.col } + road.maxOf { it.col }) / 2,
                       (road.minOf { it.row } + road.maxOf { it.row }) / 2)
    }

    private fun tryExtendHook(current: City, centre: TilePos, h: GrowthHook, random: Random): CityEvolution? {
        val L = 2 + random.nextInt(3)
        val terminal = stepN(h.pos, h.dir, L + 1)
        if (terminal in current.tiles) return null

        val segType = inferTileType(setOf(h.dir.opposite(), h.dir))

        // Cross-street scan: perpendicular straight tiles can be promoted; anything else blocks.
        for (i in 1..L) {
            val existing = current.tiles[stepN(h.pos, h.dir, i)]
            if (existing != null && !existing.isPerpendicularStraight(h.dir)) return null
        }

        val newSegmentTiles = mutableMapOf<TilePos, TileType>()
        for (i in 1..L) {
            val p = stepN(h.pos, h.dir, i)
            newSegmentTiles[p] = if (current.tiles[p] == null) segType else TileType.IntersectionX
        }

        val naturalArms = mutableSetOf(h.dir.opposite())
        for (d in CardinalDir.entries) {
            if (d != h.dir.opposite() && terminal.step(d) in current.tiles) naturalArms += d
        }
        val terminalArms: Set<CardinalDir> = if (naturalArms.size >= 3) naturalArms
            else CardinalDir.entries.toSet() - h.dir
        newSegmentTiles[terminal] = inferTileType(terminalArms)

        val combinedTiles = current.tiles.toMutableMap()
        combinedTiles += newSegmentTiles

        retypeAll(combinedTiles)
        stripDanglingArms(combinedTiles)

        if (verifyArmConsistency(combinedTiles).isNotEmpty()) return null
        if (!bfsConnected(combinedTiles)) return null

        // Capture road keys before building placement so the BFS inside placeBuildingsEvolution
        // seeds from road tiles only, not from BuildingPart tiles that will be added next.
        val newRoadTileKeys = combinedTiles.keys.filterTo(HashSet()) { it !in current.tiles }

        val newBuildings = placeBuildingsEvolution(
            combinedTiles, newRoadTileKeys, current.buildings.values, centre, random,
        )

        // Compute after placement so BuildingPart tiles for new footprints are included in
        // newTiles. Without this, those positions are absent from the evolved City.tiles,
        // and the next evolution treats them as empty space — laying roads through buildings.
        val modifiedTiles = current.tiles.entries
            .filter { (pos, type) -> combinedTiles[pos] != null && combinedTiles[pos] != type }
            .associate { (pos, _) -> pos to combinedTiles.getValue(pos) }
        val newTiles = combinedTiles.entries
            .filter { (pos, _) -> pos !in current.tiles }
            .associate { it.key to it.value }

        return CityEvolution(
            id = "night-${current.day}",
            newTiles = newTiles,
            newBuildings = newBuildings,
            modifiedTiles = modifiedTiles,
            removedTiles = emptySet(),
            removedBuildings = emptySet(),
            removedIntersections = emptySet(),
        )
    }

    private fun tryGenerate(random: Random): City? {
        val tiles = mutableMapOf<TilePos, TileType>()
        val centre = TilePos(0, 0)

        val initialHooks = pass1(random, tiles, centre)
        pass2(random, tiles, centre, initialHooks) ?: return null

        // Re-typing pass: correct stale tile types caused by neighbours added after initial placement.
        // Change 1 only updates the source tile (h.pos) per extension; terminals and earlier tiles
        // are never revisited. This pass re-infers every tile from its actual current neighbours so
        // that (a) IntersectionT tiles whose missing arm now has a neighbour become IntersectionX,
        // and (b) Turn tiles that gained additional neighbours become IntersectionT/X.
        retypeAll(tiles)

        // Arm-stripping pass: demote tiles with unbacked declared arms to DeadEnd or simpler types.
        // Must run before verifyArmConsistency so every remaining declared arm is backed.
        stripDanglingArms(tiles)

        // Validation gate 3: arm consistency (should always pass after stripping; kept as safety net)
        if (verifyArmConsistency(tiles).isNotEmpty()) return null

        // Post-strip count checks: stripping may demote terminals to Turn/Straight (not isIntersectionTile).
        if (tiles.values.count { it.isIntersectionTile() } < config.initialMinIntersections) return null
        if (tiles.values.count { it == TileType.IntersectionX } < config.initialMinXIntersections) return null

        val areas = findBuildableAreas(tiles)
        val buildings = placeBuildings(tiles, areas, centre) ?: return null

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

            if (terminal in tiles) continue

            val segType = inferTileType(setOf(h.dir.opposite(), h.dir))

            // Cross-street scan: a perpendicular straight tile is promotable to IntersectionX;
            // any other occupied intermediate position blocks the extension entirely.
            // Scan before placing to avoid partial writes on the blocked path.
            var blocked = false
            for (i in 1..L) {
                val existing = tiles[stepN(h.pos, h.dir, i)]
                if (existing != null && !existing.isPerpendicularStraight(h.dir)) { blocked = true; break }
            }
            if (blocked) continue

            // Place segment tiles; promote cross-street positions to IntersectionX.
            for (i in 1..L) {
                val p = stepN(h.pos, h.dir, i)
                tiles[p] = if (tiles[p] == null) segType else TileType.IntersectionX
            }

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

            // Source tile update (Option B): recompute h.pos type from its actual backed neighbours.
            // Without this, Pass-1 endpoints stay typed as IntersectionX (4 arms) even after only
            // one arm is filled, inflating the isIntersectionTile count and causing the loop to exit
            // before enough real intersections exist. After this update the loop count reflects the
            // post-strip topology directly — an endpoint with only 2 backed arms becomes a Turn tile,
            // which is not isIntersectionTile, so the loop keeps running until the target is truly met.
            val backed = CardinalDir.entries.filter { dir ->
                tiles[h.pos.step(dir)]?.let { it.isRoadTile() || it.isIntersectionTile() } == true
            }.toSet()
            if (backed.isNotEmpty()) tiles[h.pos] = inferTileType(backed)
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

    // ── Buildable-area discovery ─────────────────────────────────────────

    // Returns connected clusters of empty tiles within buildingBlockDepth of a road.
    // Each area carries its frontage — the depth-1 subset directly adjacent to a road tile.
    private fun findBuildableAreas(tiles: Map<TilePos, TileType>): List<BuildableArea> {
        if (tiles.isEmpty()) return emptyList()

        val dist = mutableMapOf<TilePos, Int>()
        val queue = ArrayDeque<TilePos>()
        for ((pos, type) in tiles) {
            if (type != TileType.BuildingPart && type != TileType.Empty) {
                dist[pos] = 0
                queue += pos
            }
        }
        while (queue.isNotEmpty()) {
            val p = queue.removeFirst()
            val d = dist[p]!!
            if (d >= config.buildingBlockDepth) continue
            for (dir in CardinalDir.entries) {
                val n = p.step(dir)
                if (n in dist) continue
                val nt = tiles[n]
                if (nt != null && nt != TileType.Empty) continue
                dist[n] = d + 1
                queue += n
            }
        }

        val eligible = dist.keys.filterTo(HashSet()) { pos ->
            val t = tiles[pos]
            (t == null || t == TileType.Empty) && dist[pos]!! in 1..config.buildingBlockDepth
        }
        val globalFrontage = eligible.filterTo(HashSet()) { pos ->
            dist[pos] == 1 && CardinalDir.entries.any { tiles[pos.step(it)]?.isStraightRoadTile() == true }
        }

        val visited = mutableSetOf<TilePos>()
        val areas = mutableListOf<BuildableArea>()
        for (seed in eligible) {
            if (seed in visited) continue
            val component = mutableSetOf<TilePos>()
            val bfsQ = ArrayDeque<TilePos>()
            bfsQ += seed
            while (bfsQ.isNotEmpty()) {
                val p = bfsQ.removeFirst()
                if (!component.add(p)) continue
                for (dir in CardinalDir.entries) {
                    val n = p.step(dir)
                    if (n in eligible && n !in component) bfsQ += n
                }
            }
            visited += component
            areas += BuildableArea(component, component.filterTo(HashSet()) { it in globalFrontage })
        }
        return areas
    }

    // ── Building placement ────────────────────────────────────────────────

    // Greedily places buildings one at a time by picking a frontage tile, growing a footprint,
    // and removing the claimed tiles from the available pool.
    private fun placeBuildings(
        tiles: MutableMap<TilePos, TileType>,
        areas: List<BuildableArea>,
        centre: TilePos,
    ): List<Building>? {
        val available = areas.flatMapTo(HashSet()) { it.tiles }
        // Frontage is static: road positions do not change during placement.
        val frontage = areas.flatMapTo(HashSet()) { it.frontage }

        // Split initialMinFunctional into offices (majority) and malls (remainder),
        // preserving at least the default 2:1 ratio.
        val officeCount = maxOf(2, (config.initialMinFunctional + 1) / 2)
        val mallCount   = maxOf(1, config.initialMinFunctional - officeCount)
        val typeSeq = buildList {
            repeat(officeCount) { add(BuildingType.Office) }
            repeat(mallCount)   { add(BuildingType.ShoppingMall) }
            repeat(maxOf(4, config.initialMinResidential))   { add(BuildingType.Residential) }
            add(BuildingType.MultiLevelGarage)
            repeat(maxOf(1, config.initialMinDealerships))   { add(BuildingType.CarDealership) }
        }

        fun tileDist2(pos: TilePos): Double {
            val dx = (pos.col - centre.col).toDouble()
            val dy = (pos.row - centre.row).toDouble()
            return dx * dx + dy * dy
        }

        val entranceCount = mutableMapOf<TilePos, Int>()
        val maxPerEntrance = config.cellsRoadStraight - 1
        val result = mutableListOf<Building>()
        var idCounter = 0

        for (type in typeSeq) {
            val isCommercial = type != BuildingType.Residential
            val candidates = (available intersect frontage).let { pool ->
                if (isCommercial) pool.sortedBy { tileDist2(it) }
                else pool.sortedByDescending { tileDist2(it) }
            }
            if (candidates.isEmpty()) return null

            var placed = false
            for (anchor in candidates) {
                val footprint = growFootprint(anchor, maxFootprintSize(type), available)

                val entrance = footprint
                    .flatMap { pos -> CardinalDir.entries.map { dir -> pos.step(dir) } }
                    .filter { it !in footprint }
                    .filter { p -> tiles[p]?.isStraightRoadTile() == true }
                    .sortedWith(compareBy({ it.col }, { it.row }))
                    .firstOrNull { (entranceCount[it] ?: 0) < maxPerEntrance }
                    ?: continue

                entranceCount[entrance] = (entranceCount[entrance] ?: 0) + 1
                for (pos in footprint) {
                    tiles[pos] = TileType.BuildingPart
                    available -= pos
                }
                result += Building(BuildingId("b${++idCounter}"), type, listOf(entrance), footprint)
                placed = true
                break
            }

            if (!placed) return null
        }

        return result
    }

    private fun maxFootprintSize(type: BuildingType): Int = when (type) {
        BuildingType.Office, BuildingType.ShoppingMall, BuildingType.MultiLevelGarage -> 2
        else -> 1
    }

    // Places buildings into all currently available buildable areas (old and new), ranked by
    // proximity to newTileKeys (primary) then distance² from city centre (secondary).
    // Modifies combinedTiles in-place (marks footprints as BuildingPart).
    internal fun placeBuildingsEvolution(
        combinedTiles: MutableMap<TilePos, TileType>,
        newTileKeys: Set<TilePos>,
        existingBuildings: Collection<Building>,
        centre: TilePos,
        random: Random,
    ): List<Building> {
        val areas = findBuildableAreas(combinedTiles)
        val occupiedByExisting = existingBuildings.flatMapTo(HashSet()) { it.occupiedTiles }
        val available = areas.flatMapTo(HashSet()) { it.tiles } - occupiedByExisting
        val frontage  = areas.flatMapTo(HashSet()) { it.frontage } - occupiedByExisting

        // BFS from newTileKeys into available positions.
        // An available position adjacent to a new road tile gets distance 1; positions
        // reachable only via other available tiles get distance 2, 3, etc.
        // Positions not reachable from newTileKeys at all get Int.MAX_VALUE.
        val newDist = mutableMapOf<TilePos, Int>()
        val bfsQueue = ArrayDeque<TilePos>()
        for (newTile in newTileKeys) {
            for (dir in CardinalDir.entries) {
                val adj = newTile.step(dir)
                if (adj in available && adj !in newDist) {
                    newDist[adj] = 1
                    bfsQueue += adj
                }
            }
        }
        while (bfsQueue.isNotEmpty()) {
            val p = bfsQueue.removeFirst()
            val d = newDist.getValue(p)
            for (dir in CardinalDir.entries) {
                val n = p.step(dir)
                if (n in available && n !in newDist) {
                    newDist[n] = d + 1
                    bfsQueue += n
                }
            }
        }

        fun newDistOf(pos: TilePos): Int = newDist[pos] ?: Int.MAX_VALUE
        fun tileDist2(pos: TilePos): Double {
            val dx = (pos.col - centre.col).toDouble()
            val dy = (pos.row - centre.row).toDouble()
            return dx * dx + dy * dy
        }

        val typeSeq = buildList {
            repeat(config.newResidentialPerNight) { add(BuildingType.Residential) }
            if (random.nextFloat() < config.newOfficeProbabilityPerNight)        add(BuildingType.Office)
            if (random.nextFloat() < config.newShoppingMallProbabilityPerNight)  add(BuildingType.ShoppingMall)
            if (random.nextFloat() < config.newGarageProbabilityPerNight)        add(BuildingType.MultiLevelGarage)
        }

        val entranceCount = existingBuildings
            .flatMap { b -> b.entrances }
            .groupingBy { it }
            .eachCount()
            .toMutableMap()
        val maxPerEntrance = config.cellsRoadStraight - 1
        val mutableAvailable = available.toMutableSet()
        val result = mutableListOf<Building>()
        var idCounter = existingBuildings.size

        for (type in typeSeq) {
            val isCommercial = type != BuildingType.Residential
            val candidates = (mutableAvailable intersect frontage).let { pool ->
                if (isCommercial) pool.sortedWith(compareBy({ newDistOf(it) }, { tileDist2(it) }))
                else pool.sortedWith(compareBy({ newDistOf(it) }, { -tileDist2(it) }))
            }
            var placed = false
            for (anchor in candidates) {
                val footprint = growFootprint(anchor, maxFootprintSize(type), mutableAvailable)
                val entrance = footprint
                    .flatMap { pos -> CardinalDir.entries.map { dir -> pos.step(dir) } }
                    .filter { it !in footprint }
                    .filter { p -> combinedTiles[p]?.isStraightRoadTile() == true }
                    .sortedWith(compareBy({ it.col }, { it.row }))
                    .firstOrNull { (entranceCount[it] ?: 0) < maxPerEntrance }
                    ?: continue
                entranceCount[entrance] = (entranceCount[entrance] ?: 0) + 1
                for (pos in footprint) {
                    combinedTiles[pos] = TileType.BuildingPart
                    mutableAvailable -= pos
                }
                result += Building(BuildingId("b${++idCounter}"), type, listOf(entrance), footprint)
                placed = true
                break
            }
            // No valid candidate for this type this night — skip silently.
            if (!placed) continue
        }

        return result
    }

    // Largest square of up to maxSize × maxSize containing anchor with all tiles in available.
    // Falls back to 1×1 (anchor alone) which always succeeds.
    private fun growFootprint(anchor: TilePos, maxSize: Int, available: Set<TilePos>): Set<TilePos> {
        for (size in maxSize downTo 2) {
            for (dc in 0 until size) {
                for (dr in 0 until size) {
                    val minCol = anchor.col - dc
                    val minRow = anchor.row - dr
                    val footprint = buildSet {
                        for (col in minCol until minCol + size)
                            for (row in minRow until minRow + size)
                                add(TilePos(col, row))
                    }
                    if (footprint.all { it in available }) return footprint
                }
            }
        }
        return setOf(anchor)
    }

    // Re-infers every road/intersection tile type from its actual current neighbours.
    // Multi-pass with a per-pass snapshot for order-independence; iterates until stable.
    //
    // A direction is backed only if the neighbour has an arm pointing back (dir.opposite()
    // in allConnectedArms()). Tiles are never demoted: if the backed set is smaller than
    // what the tile currently declares, it is left alone and stripDanglingArms handles
    // demotion. This no-demotion rule makes backed sizes monotonically non-decreasing across
    // passes, guaranteeing convergence.
    private fun retypeAll(tiles: MutableMap<TilePos, TileType>) {
        var changed = true
        while (changed) {
            changed = false
            val snapshot = tiles.toMap()
            for (pos in snapshot.keys) {
                val current = snapshot[pos]!!
                if (current == TileType.BuildingPart || current == TileType.Empty) continue
                val backed = CardinalDir.entries.filter { dir ->
                    val neighbour = snapshot[pos.step(dir)] ?: return@filter false
                    val arms = neighbour.allConnectedArms()
                    arms.isNotEmpty() && dir.opposite() in arms
                }.toSet()
                if (backed.size < current.allConnectedArms().size) continue
                if (backed.isNotEmpty()) {
                    val newType = inferTileType(backed)
                    if (newType != current) {
                        tiles[pos] = newType
                        changed = true
                    }
                }
            }
        }
    }

    // Iteratively demotes intersection tiles whose declared arms do not trace all the way to
    // another intersection. Terminates when a full sweep produces no changes; after this every
    // declared arm is verified end-to-end, so verifyArmConsistency is always a no-op.
    private fun stripDanglingArms(tiles: MutableMap<TilePos, TileType>) {
        var changed = true
        while (changed) {
            changed = false
            for (pos in tiles.keys.toList()) {
                val tile = tiles[pos] ?: continue
                val declared = tile.connectedArms()
                if (declared.isEmpty()) continue
                val tracing = declared.filter { dir ->
                    armTracesToIntersection(tiles, pos, dir)
                }.toSet()
                if (tracing.size < declared.size) {
                    if (tracing.isEmpty()) tiles.remove(pos) else tiles[pos] = inferTileType(tracing)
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
