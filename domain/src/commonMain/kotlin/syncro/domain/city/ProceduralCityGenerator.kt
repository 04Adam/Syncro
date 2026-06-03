package syncro.domain.city

import kotlin.random.Random
import syncro.domain.simulation.BalanceConfig

class ProceduralCityGenerator(private val config: BalanceConfig = BalanceConfig()) : CityGenerator {

    override fun generate(random: Random): City {
        val baseSeed = random.nextLong()
        for (attempt in 0 until 50) {
            tryGenerate(Random(baseSeed + attempt))?.let { return it }
        }
        error("ProceduralCityGenerator: generation failed after 50 attempts (base seed $baseSeed)")
    }

    override fun generateEvolution(current: City, random: Random): CityEvolution = CityEvolution.empty()

    // Builds a 4×4 intersection grid: 16 intersections and 9 enclosed blocks.
    // segLen (2–4 straight tiles between adjacent intersections) is drawn from random.
    private fun tryGenerate(random: Random): City? {
        val segLen = 2 + random.nextInt(3)
        val step = segLen + 1
        val nCols = 4
        val nRows = 4
        val originCol = 2
        val originRow = 2

        fun ipos(i: Int, j: Int) = TilePos(originCol + i * step, originRow + j * step)

        val tiles = mutableMapOf<TilePos, TileType>()

        // Horizontal straight tiles between column-adjacent intersections
        for (j in 0 until nRows) {
            for (i in 0 until nCols - 1) {
                val leftCol = ipos(i, j).col
                val rightCol = ipos(i + 1, j).col
                val row = ipos(i, j).row
                for (col in leftCol + 1 until rightCol) tiles[TilePos(col, row)] = TileType.StraightH
            }
        }

        // Vertical straight tiles between row-adjacent intersections
        for (i in 0 until nCols) {
            for (j in 0 until nRows - 1) {
                val topRow = ipos(i, j).row
                val botRow = ipos(i, j + 1).row
                val col = ipos(i, j).col
                for (row in topRow + 1 until botRow) tiles[TilePos(col, row)] = TileType.StraightV
            }
        }

        // Intersection and turn tiles at grid points
        for (i in 0 until nCols) {
            for (j in 0 until nRows) {
                tiles[ipos(i, j)] = gridTileType(i, j, nCols, nRows)
            }
        }

        // Validation gate 1: arm consistency
        if (verifyArmConsistency(tiles).isNotEmpty()) return null

        // Place buildings in enclosed blocks; adds BuildingPart tiles to `tiles`
        val buildings = placeBuildings(tiles, nCols, nRows, ::ipos) ?: return null

        // Minimum constraint checks
        val intersectionCount = tiles.values.count { it.isIntersectionTile() }
        val xCount = tiles.values.count { it == TileType.IntersectionX }
        if (intersectionCount < config.initialMinIntersections) return null
        if (xCount < config.initialMinXIntersections) return null

        val residentialCount = buildings.count { it.type == BuildingType.Residential }
        val dealershipCount = buildings.count { it.type == BuildingType.CarDealership }
        val functionalCount = buildings.count {
            it.type == BuildingType.Office || it.type == BuildingType.ShoppingMall
        }
        if (residentialCount < config.initialMinResidential) return null
        if (dealershipCount < config.initialMinDealerships) return null
        if (functionalCount < config.initialMinFunctional) return null

        if (!bfsConnected(tiles)) return null

        return City.create(tiles, buildings.associateBy { it.id }, day = 1, config = config)
    }

    private fun gridTileType(i: Int, j: Int, nCols: Int, nRows: Int): TileType = when {
        i == 0 && j == 0                    -> TileType.TurnSE
        i == nCols - 1 && j == 0            -> TileType.TurnSW
        i == 0 && j == nRows - 1            -> TileType.TurnNE
        i == nCols - 1 && j == nRows - 1    -> TileType.TurnNW
        j == 0                              -> TileType.IntersectionT(CardinalDir.N)
        j == nRows - 1                      -> TileType.IntersectionT(CardinalDir.S)
        i == 0                              -> TileType.IntersectionT(CardinalDir.W)
        i == nCols - 1                      -> TileType.IntersectionT(CardinalDir.E)
        else                                -> TileType.IntersectionX
    }

    // Assigns one building per enclosed block.
    // Blocks sorted by distance from grid centre: commercial near centre, residential at periphery.
    private fun placeBuildings(
        tiles: MutableMap<TilePos, TileType>,
        nCols: Int,
        nRows: Int,
        ipos: (Int, Int) -> TilePos,
    ): List<Building>? {
        val centerI = (nCols - 2) / 2.0
        val centerJ = (nRows - 2) / 2.0

        val blocks = (0 until nCols - 1).flatMap { i ->
            (0 until nRows - 1).map { j ->
                val d = (i - centerI) * (i - centerI) + (j - centerJ) * (j - centerJ)
                Triple(i, j, d)
            }
        }.sortedWith(compareBy({ it.third }, { it.first }, { it.second }))

        // Type sequence: commercial nearest centre, residential at periphery.
        // Produces 2 Office + 1 ShoppingMall + 4 Residential + 1 MultiLevelGarage + 1 CarDealership.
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

        val result = mutableListOf<Building>()
        var idCounter = 0

        for ((idx, block) in blocks.withIndex()) {
            val (bi, bj, _) = block
            val tl = ipos(bi, bj)
            val br = ipos(bi + 1, bj + 1)

            // Interior tiles: the rectangle strictly inside the four bounding road rows/cols
            val occupied = mutableSetOf<TilePos>()
            for (col in tl.col + 1 until br.col) {
                for (row in tl.row + 1 until br.row) {
                    occupied += TilePos(col, row)
                }
            }
            if (occupied.isEmpty()) return null  // degenerate segLen; should never happen for segLen ≥ 2

            // Entrance tiles: middle straight tile on the top boundary and left boundary
            val topBound = (tl.col + 1 until br.col).map { c -> TilePos(c, tl.row) }
            val leftBound = (tl.row + 1 until br.row).map { r -> TilePos(tl.col, r) }
            val entrances = buildList<TilePos> {
                topBound.getOrNull(topBound.size / 2)?.let { add(it) }
                leftBound.getOrNull(leftBound.size / 2)?.let { add(it) }
            }
            if (entrances.isEmpty()) return null

            val type = typeSeq.getOrElse(idx) { BuildingType.Residential }
            result += Building(BuildingId("b${++idCounter}"), type, entrances, occupied)
            for (pos in occupied) tiles[pos] = TileType.BuildingPart
        }

        return result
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
