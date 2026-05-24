package syncro.domain.city

import syncro.domain.city.CardinalDir.E
import syncro.domain.city.CardinalDir.N
import syncro.domain.city.CardinalDir.S
import syncro.domain.city.CardinalDir.W
import syncro.domain.traffic.SignalPhase
import syncro.domain.traffic.SignalTier

/**
 * City layout (30 cols × 26 rows, 0-indexed):
 *
 *   Perimeter loop: corners at (2,2) SE, (28,2) SW, (2,24) NE, (28,24) NW
 *   Interior H roads at rows 10 and 17 (full width)
 *   Partial H road at row 6 (col 9→18) and row 21 (col 9→12)
 *   Interior V roads at cols 9, 12, 18 (full height)
 *   L-spur: (18,17)→(18,21) TurnNE →(22,21) TurnNW →(22,17) T(N)
 *   Roundabout at (12,10); 14 buildings filling the blocks
 */
class HardCodedCityGenerator : CityGenerator {

    override fun generate(): City {
        val roadTiles = buildRoadTiles()
        val buildings = buildBuildings()
        val buildingTiles = buildings.values
            .flatMap { it.occupiedTiles }
            .associateWith { TileType.BuildingPart }
        val allTiles = roadTiles + buildingTiles
        return City(
            tiles = allTiles,
            topology = buildTopology(allTiles),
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

    // Partial horizontal road col 9→18 at row 6; creates mid-block branches on cols 9, 12, 18
    private fun addRowSix(t: MutableMap<TilePos, TileType>) {
        t[TilePos(9, 6)]   = TileType.IntersectionT(W)   // opens N/S/E
        t[TilePos(12, 6)]  = TileType.IntersectionX
        t[TilePos(18, 6)]  = TileType.IntersectionT(E)   // opens N/S/W
        hRoad(t, 6, 10..17, skip = setOf(12))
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
                parkedVehicleCount = 0,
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

            // NE block: no interior roads between col 18 and col 28 in rows 3–9
            block("b05", BuildingType.MultiLevelGarage, 19..26, 3..9,
                TilePos(19, 2),  // N: row-2 perimeter
                TilePos(18, 5),  // W: col-18 vertical road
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

    // ── Topology ─────────────────────────────────────────────────────────────

    private fun buildTopology(tiles: Map<TilePos, TileType>): TopologyGraph {
        val nodes = mutableMapOf<NodeId, TopologyNode>()
        val edges = mutableMapOf<EdgeId, TopologyEdge>()
        val intersections = mutableMapOf<IntersectionId, TopologyIntersection>()

        val intersectionTiles = tiles.entries.filter { (_, t) -> t.isIntersectionType() }

        for ((pos, type) in intersectionTiles) {
            val iid = IntersectionId(pos)
            val arms = type.connectedArms()
            val inputs = mutableMapOf<CardinalDir, NodeId>()
            val outputs = mutableMapOf<CardinalDir, NodeId>()

            for (arm in arms) {
                val inId  = NodeId("${pos.col}_${pos.row}_${arm.name}_in")
                val outId = NodeId("${pos.col}_${pos.row}_${arm.name}_out")
                inputs[arm]  = inId
                outputs[arm] = outId
                nodes[inId]  = TopologyNode(inId,  iid, arm, isInput = true)
                nodes[outId] = TopologyNode(outId, iid, arm, isInput = false)
            }

            val internalPaths = mutableSetOf<EdgeId>()
            for (fromArm in arms) {
                for (toArm in arms) {
                    if (fromArm != toArm) {
                        val eid = EdgeId("${pos.col}_${pos.row}_${fromArm.name}_${toArm.name}")
                        edges[eid] = TopologyEdge(eid, inputs[fromArm]!!, outputs[toArm]!!, 1, true)
                        internalPaths.add(eid)
                    }
                }
            }

            intersections[iid] = TopologyIntersection(
                id = iid,
                inputs = inputs,
                outputs = outputs,
                internalPaths = internalPaths,
                phases = listOf(SignalPhase("${pos.col}_${pos.row}_p0", internalPaths, 70)),
                conflicts = emptySet(),
                signalTier = SignalTier.ManualControl,
                automations = emptySet(),
            )
        }

        val intersectionPosSet = intersectionTiles.map { it.key }.toSet()
        for ((pos, type) in intersectionTiles) {
            val intersection = intersections[IntersectionId(pos)]!!
            for (arm in type.connectedArms()) {
                var current = pos.step(arm)
                var direction = arm  // direction of travel; changes at turn tiles
                var cellCount = 0
                while (tiles[current]?.isRoadTile() == true) {
                    val tile = tiles[current]!!
                    val entryArm = direction.opposite()
                    if (tile == TileType.StraightH || tile == TileType.StraightV) {
                        cellCount += 3
                        current = current.step(direction)
                    } else {
                        // Turn tile: follow the road around the corner.
                        cellCount += tile.turnCellCount(entryArm)
                        direction = tile.connectedArms().first { it != entryArm }
                        current = current.step(direction)
                    }
                }
                if (current in intersectionPosSet) {
                    val inputArm = direction.opposite()
                    val target = intersections[IntersectionId(current)]!!
                    if (inputArm in target.inputs) {
                        val eid = EdgeId("road_${pos.col}_${pos.row}_${arm.name}_${current.col}_${current.row}")
                        if (eid !in edges) {
                            edges[eid] = TopologyEdge(
                                id = eid,
                                from = intersection.outputs[arm]!!,
                                to = target.inputs[inputArm]!!,
                                cellCount = cellCount,
                                isIntersectionPath = false,
                            )
                        }
                    }
                }
            }
        }

        return TopologyGraph(nodes, edges, intersections)
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun hRoad(t: MutableMap<TilePos, TileType>, row: Int, cols: IntRange, skip: Set<Int> = emptySet()) {
        for (col in cols) if (col !in skip) t[TilePos(col, row)] = TileType.StraightH
    }

    private fun vRoad(t: MutableMap<TilePos, TileType>, col: Int, rows: IntRange, skip: Set<Int> = emptySet()) {
        for (row in rows) if (row !in skip) t[TilePos(col, row)] = TileType.StraightV
    }

    private fun TileType.isIntersectionType(): Boolean = when (this) {
        is TileType.IntersectionT,
        TileType.IntersectionX,
        TileType.Roundabout -> true
        TileType.TurnNE,
        TileType.TurnNW,
        TileType.TurnSE,
        TileType.TurnSW,
        TileType.StraightH,
        TileType.StraightV,
        TileType.BuildingPart,
        TileType.Empty -> false
    }

    // Turn tiles are road tiles: the tracer follows them around corners.
    private fun TileType.isRoadTile(): Boolean = when (this) {
        TileType.StraightH,
        TileType.StraightV,
        TileType.TurnNE,
        TileType.TurnNW,
        TileType.TurnSE,
        TileType.TurnSW -> true
        is TileType.IntersectionT,
        TileType.IntersectionX,
        TileType.Roundabout,
        TileType.BuildingPart,
        TileType.Empty -> false
    }

    // Cells a turn tile contributes to a directed road-lane edge.
    // A right turn (inner arc) has 3 cells; a left turn (outer arc) has 4 cells.
    private fun TileType.turnCellCount(entryArm: CardinalDir): Int = when (this) {
        TileType.TurnNE -> if (entryArm == CardinalDir.N) 4 else 3  // N-entry = southbound turning east = left
        TileType.TurnNW -> if (entryArm == CardinalDir.N) 3 else 4  // N-entry = southbound turning west = right
        TileType.TurnSE -> if (entryArm == CardinalDir.S) 3 else 4  // S-entry = northbound turning east = right
        TileType.TurnSW -> if (entryArm == CardinalDir.S) 4 else 3  // S-entry = northbound turning west = left
        else -> 3
    }

    private fun TileType.connectedArms(): Set<CardinalDir> = when (this) {
        is TileType.IntersectionT -> CardinalDir.entries.filter { it != missingArm }.toSet()
        TileType.IntersectionX,
        TileType.Roundabout -> setOf(N, S, E, W)
        TileType.TurnNE -> setOf(N, E)
        TileType.TurnNW -> setOf(N, W)
        TileType.TurnSE -> setOf(S, E)
        TileType.TurnSW -> setOf(S, W)
        TileType.StraightH,
        TileType.StraightV,
        TileType.BuildingPart,
        TileType.Empty -> emptySet()
    }

    private fun TilePos.step(dir: CardinalDir): TilePos = when (dir) {
        N -> TilePos(col, row - 1)
        S -> TilePos(col, row + 1)
        E -> TilePos(col + 1, row)
        W -> TilePos(col - 1, row)
    }

    private fun CardinalDir.opposite(): CardinalDir = when (this) {
        N -> S; S -> N; E -> W; W -> E
    }
}
