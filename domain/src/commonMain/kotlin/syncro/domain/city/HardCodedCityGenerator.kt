package syncro.domain.city

import kotlin.random.Random
import syncro.domain.city.CardinalDir.E
import syncro.domain.city.CardinalDir.N
import syncro.domain.city.CardinalDir.S
import syncro.domain.city.CardinalDir.W

/**
 * City layout (30 cols × 26 rows, 0-indexed):
 *
 *   Perimeter loop: corners at (2,2) SE, (28,2) SW, (2,24) NE, (28,24) NW
 *   Interior H roads at rows 10 and 17 (full width)
 *   Partial H road at row 6 (col 9→22) and row 21 (col 9→12)
 *   Interior V roads at cols 9, 12, 18 (full height)
 *   NE cul-de-sac: IntersectionX at (18,6), E spur StraightH cols 19–24, TurnSW (25,6), StraightV (25,7), DeadEnd(S) (25,8)
 *   L-spur: (18,17)→(18,21) TurnNE →(22,21) TurnNW →(22,17) T(N)
 *   Roundabout at (12,10); 18 buildings filling the blocks
 */
class HardCodedCityGenerator : CityGenerator {

    override fun generate(random: Random): City {
        val roadTiles = buildRoadTiles()
        val buildings = buildBuildings()
        val buildingTiles = buildings.values
            .flatMap { it.occupiedTiles }
            .associateWith { TileType.BuildingPart }
        val allTiles = roadTiles + buildingTiles
        return City.create(
            tiles = allTiles,
            buildings = buildings,
            day = 1,
        )
    }

    // ── Road network ─────────────────────────────────────────────────────────

    private fun buildRoadTiles(): Map<TilePos, TileType> {
        val t = mutableMapOf<TilePos, TileType>()
        addPerimeter(t)
        addRowSix(t)
        addRowTen(t)
        addRowSeventeen(t)
        addRowTwentyone(t)
        addColNine(t)
        addColTwelve(t)
        addColEighteen(t)
        addLSpur(t)
        return t
    }

    private fun addPerimeter(t: MutableMap<TilePos, TileType>) {
        // Corner turns
        t[TilePos(2, 2)]   = TileType.TurnSE
        t[TilePos(28, 2)]  = TileType.TurnSW
        t[TilePos(2, 24)]  = TileType.TurnNE
        t[TilePos(28, 24)] = TileType.TurnNW

        // Top perimeter — T-intersections where interior V roads branch south
        t[TilePos(9, 2)]   = TileType.IntersectionT(N)
        t[TilePos(12, 2)]  = TileType.IntersectionT(N)
        t[TilePos(18, 2)]  = TileType.IntersectionT(N)
        hRoad(t, 2, 3..27, skip = setOf(9, 12, 18))

        // Bottom perimeter — T-intersections where col 9 and col 12 branch north
        t[TilePos(9, 24)]  = TileType.IntersectionT(S)
        t[TilePos(12, 24)] = TileType.IntersectionT(S)
        hRoad(t, 24, 3..27, skip = setOf(9, 12))

        // Left perimeter — T-intersections where row 10 and row 17 branch east
        t[TilePos(2, 10)]  = TileType.IntersectionT(W)
        t[TilePos(2, 17)]  = TileType.IntersectionT(W)
        vRoad(t, 2, 3..23, skip = setOf(10, 17))

        // Right perimeter — T-intersections where row 10 and row 17 branch west
        t[TilePos(28, 10)] = TileType.IntersectionT(E)
        t[TilePos(28, 17)] = TileType.IntersectionT(E)
        vRoad(t, 28, 3..23, skip = setOf(10, 17))
    }

    // Partial horizontal road col 9→24 at row 6; creates mid-block branches on cols 9, 12, 18
    // plus an L-shaped cul-de-sac: east leg cols 19–24, turn south at (25,6), one tile south (25,7), DeadEnd(S) at (25,8)
    private fun addRowSix(t: MutableMap<TilePos, TileType>) {
        t[TilePos(9, 6)]   = TileType.IntersectionT(W)   // opens N/S/E
        t[TilePos(12, 6)]  = TileType.IntersectionX
        t[TilePos(18, 6)]  = TileType.IntersectionX
        hRoad(t, 6, 10..17, skip = setOf(12))
        hRoad(t, 6, 19..24)                              // eastward leg of cul-de-sac
        t[TilePos(25, 6)]  = TileType.TurnSW             // turn south (W↔S bidirectional)
        t[TilePos(25, 7)]  = TileType.StraightV          // south leg
        t[TilePos(25, 8)]  = TileType.DeadEnd(S)         // terminus
    }

    private fun addRowTen(t: MutableMap<TilePos, TileType>) {
        t[TilePos(9, 10)]  = TileType.IntersectionX
        t[TilePos(12, 10)] = TileType.Roundabout
        t[TilePos(18, 10)] = TileType.IntersectionX
        hRoad(t, 10, 3..27, skip = setOf(9, 12, 18))
    }

    private fun addRowSeventeen(t: MutableMap<TilePos, TileType>) {
        t[TilePos(9, 17)]  = TileType.IntersectionX
        t[TilePos(12, 17)] = TileType.IntersectionX
        t[TilePos(18, 17)] = TileType.IntersectionX
        t[TilePos(22, 17)] = TileType.IntersectionT(N)   // opens S/E/W; N arm unused
        hRoad(t, 17, 3..27, skip = setOf(9, 12, 18, 22))
    }

    // Partial horizontal road col 9→12 at row 21; adds mid-block branches on cols 9, 12
    private fun addRowTwentyone(t: MutableMap<TilePos, TileType>) {
        t[TilePos(9, 21)]  = TileType.IntersectionT(W)   // opens N/S/E
        t[TilePos(12, 21)] = TileType.IntersectionT(E)   // opens N/S/W
        hRoad(t, 21, 10..11)
    }

    private fun addColNine(t: MutableMap<TilePos, TileType>) {
        vRoad(t, 9, 3..23, skip = setOf(6, 10, 17, 21))
    }

    private fun addColTwelve(t: MutableMap<TilePos, TileType>) {
        vRoad(t, 12, 3..23, skip = setOf(6, 10, 17, 21))
    }

    // Col 18 runs top→row 20, then turns east at TurnNE (18,21)
    private fun addColEighteen(t: MutableMap<TilePos, TileType>) {
        vRoad(t, 18, 3..20, skip = setOf(6, 10, 17))
        t[TilePos(18, 21)] = TileType.TurnNE   // enters N exits E
    }

    // L-shaped spur: east leg (19..21, row 21), corner TurnNW (22,21), north leg (col 22, rows 18..20)
    private fun addLSpur(t: MutableMap<TilePos, TileType>) {
        hRoad(t, 21, 19..21)
        t[TilePos(22, 21)] = TileType.TurnNW   // enters W exits N
        vRoad(t, 22, 18..20)
    }

    // ── Buildings ────────────────────────────────────────────────────────────

    private fun buildBuildings(): Map<BuildingId, Building> {
        fun block(
            id: String,
            type: BuildingType,
            cols: IntRange,
            rows: IntRange,
            vararg entranceTiles: TilePos,
        ): Pair<BuildingId, Building> {
            val tiles = cols.flatMap { c -> rows.map { r -> TilePos(c, r) } }.toSet()
            return BuildingId(id) to Building(
                id = BuildingId(id),
                type = type,
                entrances = entranceTiles.toList(),
                occupiedTiles = tiles,
            )
        }
        return mapOf(
            // NW block (cols 3–8, rows 3–9); no row-6 road here so spans full height
            block("b01", BuildingType.Residential,      3..6,   3..9,
                TilePos(3, 2),   // N: row-2 perimeter
                TilePos(2, 5),   // W: col-2 perimeter
            ),
            block("b02", BuildingType.Office,           7..8,   3..9,
                TilePos(7, 2),   // N: row-2 perimeter
                TilePos(9, 5),   // E: col-9 vertical road
            ),

            // Centre-north: split by partial row-6 road (cols 13–17)
            block("b03", BuildingType.ShoppingMall,     13..17, 3..5,
                TilePos(14, 2),  // N: row-2 perimeter
                TilePos(12, 4),  // W: col-12 vertical road
            ),
            block("b04", BuildingType.CarDealership,    13..17, 7..9,
                TilePos(14, 6),  // N: row-6 partial road
                TilePos(12, 8),  // W: col-12 vertical road
            ),

            // NE cul-de-sac: five buildings of mixed type around the L-shaped spur
            block("b_ne1", BuildingType.Residential,   19..22, 3..5,
                TilePos(21, 6),  // S: row-6 east leg
                TilePos(20, 2),  // N: row-2 perimeter
            ),
            block("b_ne2", BuildingType.Office,        23..24, 3..5,
                TilePos(23, 6),  // S: row-6 east leg
            ),
            block("b_ne3", BuildingType.ShoppingMall,  26..27, 3..9,
                TilePos(27, 2),  // N: row-2 perimeter
                TilePos(28, 6),  // E: col-28 right perimeter
            ),
            block("b_ne4", BuildingType.CarDealership, 19..21, 7..9,
                TilePos(19, 6),  // N: row-6 east leg
                TilePos(20, 10), // S: row-10 road
            ),
            block("b_ne5", BuildingType.Residential,   22..24, 7..9,
                TilePos(24, 6),  // N: row-6 east leg
                TilePos(25, 7),  // E: south leg of cul-de-sac
            ),

            // Centre row (rows 11–16, between row 10 and row 17)
            block("b06", BuildingType.Residential,      3..8,   11..16,
                TilePos(3, 10),  // N: row-10 road
                TilePos(2, 13),  // W: col-2 perimeter
            ),
            block("b07", BuildingType.Office,           10..11, 11..16,
                TilePos(10, 10), // N: row-10 road
                TilePos(12, 13), // E: col-12 vertical road
            ),
            block("b08", BuildingType.ShoppingMall,     13..17, 11..16,
                TilePos(15, 10), // N: row-10 road
                TilePos(15, 17), // S: row-17 road
            ),
            block("b09", BuildingType.CarDealership,    19..21, 11..16,
                TilePos(19, 10), // N: row-10 road
                TilePos(18, 13), // W: col-18 vertical road
            ),
            block("b10", BuildingType.MultiLevelGarage, 23..27, 11..16,
                TilePos(23, 10), // N: row-10 road
                TilePos(28, 13), // E: col-28 perimeter
            ),

            // Lower row (rows 18–23, between row 17 and bottom perimeter at row 24)
            block("b11", BuildingType.Residential,      3..8,   18..23,
                TilePos(3, 17),  // N: row-17 road
                TilePos(9, 20),  // E: col-9 vertical road
            ),
            block("b12", BuildingType.Office,           13..17, 18..23,
                TilePos(15, 17), // N: row-17 road
                TilePos(12, 20), // W: col-12 vertical road
            ),
            block("b13", BuildingType.ShoppingMall,     23..27, 18..23,
                TilePos(23, 17), // N: row-17 road
                TilePos(28, 20), // E: col-28 perimeter
            ),
            block("b14", BuildingType.CarDealership,    19..21, 22..23,
                TilePos(19, 21), // N: row-21 L-spur
                TilePos(20, 24), // S: row-24 perimeter
            ),
        )
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun hRoad(t: MutableMap<TilePos, TileType>, row: Int, cols: IntRange, skip: Set<Int> = emptySet()) {
        for (col in cols) if (col !in skip) t[TilePos(col, row)] = TileType.StraightH
    }

    private fun vRoad(t: MutableMap<TilePos, TileType>, col: Int, rows: IntRange, skip: Set<Int> = emptySet()) {
        for (row in rows) if (row !in skip) t[TilePos(col, row)] = TileType.StraightV
    }
}
