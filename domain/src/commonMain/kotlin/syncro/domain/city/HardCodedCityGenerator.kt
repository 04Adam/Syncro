package syncro.domain.city

import syncro.domain.city.CardinalDir.E
import syncro.domain.city.CardinalDir.N
import syncro.domain.city.CardinalDir.S
import syncro.domain.city.CardinalDir.W
import syncro.domain.traffic.SignalPhase
import syncro.domain.traffic.SignalTier

class HardCodedCityGenerator : CityGenerator {

    // 7 vertical road columns, 4 horizontal road rows
    // Spacing: 4 cols between V cols (segments of 3), 6 rows between H rows (segments of 5)
    private val vCols = listOf(3, 7, 11, 15, 19, 23, 27)
    private val hRows = listOf(3, 9, 15, 21)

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

    private fun buildRoadTiles(): Map<TilePos, TileType> {
        val tiles = mutableMapOf<TilePos, TileType>()

        for (col in vCols) {
            for (row in hRows) {
                tiles[TilePos(col, row)] = intersectionTypeAt(col, row)
            }
        }

        for (row in hRows) {
            for (i in 0 until vCols.size - 1) {
                for (col in (vCols[i] + 1) until vCols[i + 1]) {
                    tiles[TilePos(col, row)] = TileType.StraightH
                }
            }
        }

        for (col in vCols) {
            for (i in 0 until hRows.size - 1) {
                for (row in (hRows[i] + 1) until hRows[i + 1]) {
                    tiles[TilePos(col, row)] = TileType.StraightV
                }
            }
        }

        return tiles
    }

    private fun intersectionTypeAt(col: Int, row: Int): TileType {
        val isLeft = col == vCols.first()
        val isRight = col == vCols.last()
        val isTop = row == hRows.first()
        val isBottom = row == hRows.last()
        return when {
            isLeft && isTop -> TileType.TurnSE
            isRight && isTop -> TileType.TurnSW
            isLeft && isBottom -> TileType.TurnNE
            isRight && isBottom -> TileType.TurnNW
            isLeft -> TileType.IntersectionT(W)
            isRight -> TileType.IntersectionT(E)
            isTop -> TileType.IntersectionT(N)
            isBottom -> TileType.IntersectionT(S)
            col == 15 && row == 9 -> TileType.Roundabout
            else -> TileType.IntersectionX
        }
    }

    private fun buildBuildings(): Map<BuildingId, Building> {
        fun block(id: String, type: BuildingType, cols: IntRange, rows: IntRange): Pair<BuildingId, Building> {
            val tiles = cols.flatMap { c -> rows.map { r -> TilePos(c, r) } }.toSet()
            return BuildingId(id) to Building(
                id = BuildingId(id),
                type = type,
                parkedVehicleCount = 0,
                entrances = emptyList(),
                occupiedTiles = tiles,
            )
        }
        return mapOf(
            block("b01", BuildingType.Residential,      4..6,   4..8),
            block("b02", BuildingType.Office,           8..10,  4..8),
            block("b03", BuildingType.ShoppingMall,     12..14, 4..8),
            block("b04", BuildingType.MultiLevelGarage, 4..6,   10..14),
            block("b05", BuildingType.CarDealership,    8..10,  10..14),
            block("b06", BuildingType.Residential,      20..22, 16..20),
        )
    }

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
                val inId = NodeId("${pos.col}_${pos.row}_${arm.name}_in")
                val outId = NodeId("${pos.col}_${pos.row}_${arm.name}_out")
                inputs[arm] = inId
                outputs[arm] = outId
                nodes[inId] = TopologyNode(inId, iid, arm, isInput = true)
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
                var cellCount = 0
                while (tiles[current]?.isRoadOnly() == true) {
                    cellCount++
                    current = current.step(arm)
                }
                if (current in intersectionPosSet) {
                    val opp = arm.opposite()
                    val target = intersections[IntersectionId(current)]!!
                    if (opp in target.inputs) {
                        val eid = EdgeId("road_${pos.col}_${pos.row}_${arm.name}_${current.col}_${current.row}")
                        if (eid !in edges) {
                            edges[eid] = TopologyEdge(
                                id = eid,
                                from = intersection.outputs[arm]!!,
                                to = target.inputs[opp]!!,
                                cellCount = maxOf(cellCount, 1),
                                isIntersectionPath = false,
                            )
                        }
                    }
                }
            }
        }

        return TopologyGraph(nodes, edges, intersections)
    }

    private fun TileType.isIntersectionType(): Boolean = when (this) {
        is TileType.IntersectionT -> true
        TileType.IntersectionX,
        TileType.Roundabout,
        TileType.TurnNE,
        TileType.TurnNW,
        TileType.TurnSE,
        TileType.TurnSW -> true
        TileType.StraightH,
        TileType.StraightV,
        TileType.BuildingPart,
        TileType.Empty -> false
    }

    private fun TileType.isRoadOnly(): Boolean = when (this) {
        TileType.StraightH, TileType.StraightV -> true
        is TileType.IntersectionT,
        TileType.IntersectionX,
        TileType.Roundabout,
        TileType.TurnNE,
        TileType.TurnNW,
        TileType.TurnSE,
        TileType.TurnSW,
        TileType.BuildingPart,
        TileType.Empty -> false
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
        N -> S
        S -> N
        E -> W
        W -> E
    }
}
