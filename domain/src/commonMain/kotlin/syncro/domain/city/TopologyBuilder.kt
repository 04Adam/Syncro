package syncro.domain.city

import syncro.domain.simulation.BalanceConfig
import syncro.domain.traffic.SignalPhase
import syncro.domain.traffic.SignalTier

internal class TopologyBuilder(
    private val tiles: Map<TilePos, TileType>,
    private val buildings: Map<BuildingId, Building>,
    private val config: BalanceConfig,
) {
    private data class TileSegment(val tilePos: TilePos, val cells: Int)

    private data class EdgeTrace(
        val segments: List<TileSegment>,
        val endPos: TilePos,
        val endInputArm: CardinalDir,
    )

    fun build(): TopologyGraph {
        val nodes = mutableMapOf<NodeId, TopologyNode>()
        val edges = mutableMapOf<EdgeId, TopologyEdge>()
        val intersections = mutableMapOf<IntersectionId, TopologyIntersection>()
        val cellPosIndex = mutableMapOf<CellPos, TileLocation>()
        val exitMap = mutableMapOf<BuildingId, MutableList<CellPos>>()
        val entranceMap = mutableMapOf<CellPos, BuildingId>()

        // Pre-compute entrance tile → buildings for O(1) lookup during tracing.
        // Multiple buildings can share a tile (e.g. road tile between two facing buildings).
        val entranceTileToBuildings = buildMap<TilePos, MutableList<BuildingId>> {
            for ((id, building) in buildings) {
                for (tile in building.entrances) { getOrPut(tile) { mutableListOf() }.add(id) }
            }
        }

        // Phase 1 + 2: intersection port nodes and internal path edges
        for ((pos, type) in tiles) {
            if (!type.isIntersectionTile()) continue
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
                    if (fromArm == toArm) continue
                    val eid = EdgeId("${pos.col}_${pos.row}_${fromArm.name}_${toArm.name}")
                    edges[eid] = TopologyEdge(
                        id = eid,
                        from = inputs.getValue(fromArm),
                        to = outputs.getValue(toArm),
                        cellCount = internalPathCells(fromArm, toArm),
                        isIntersectionPath = true,
                    )
                    internalPaths.add(eid)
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

        // Phase 3 + 4: road-lane edge tracing with cellPosIndex and building maps
        for ((pos, type) in tiles) {
            if (!type.isIntersectionTile()) continue
            val intersection = intersections.getValue(IntersectionId(pos))
            for (arm in type.connectedArms()) {
                val trace = traceEdge(pos, arm) ?: continue
                val endIntersection = intersections[IntersectionId(trace.endPos)] ?: continue
                if (trace.endInputArm !in endIntersection.inputs) continue
                val eid = EdgeId("road_${pos.col}_${pos.row}_${arm.name}_${trace.endPos.col}_${trace.endPos.row}")
                if (eid in edges) continue

                edges[eid] = TopologyEdge(
                    id = eid,
                    from = intersection.outputs.getValue(arm),
                    to = endIntersection.inputs.getValue(trace.endInputArm),
                    cellCount = trace.segments.sumOf { it.cells },
                    isIntersectionPath = false,
                )

                // Populate cellPosIndex (T015) and building entrance/exit maps (T016)
                var globalCell = 0
                for ((tilePos, cellsInTile) in trace.segments) {
                    for (localCell in 0 until cellsInTile) {
                        cellPosIndex[CellPos(eid, globalCell + localCell)] = TileLocation(
                            tilePos = tilePos,
                            edgeId = eid,
                            progression = (localCell + 1).toFloat() / cellsInTile.toFloat(),
                        )
                    }
                    val buildingIds = entranceTileToBuildings[tilePos]
                    if (buildingIds != null) {
                        val exitCell = CellPos(eid, globalCell + cellsInTile - 1)
                        for ((index, bid) in buildingIds.withIndex()) {
                            val entranceCell = CellPos(eid, globalCell + index)
                            check(entranceCell != exitCell) {
                                "Entrance and exit cells coincide for $bid at $tilePos on $eid (index=$index, cellsInTile=$cellsInTile)"
                            }
                            entranceMap[entranceCell] = bid
                            exitMap.getOrPut(bid) { mutableListOf() }.add(exitCell)
                        }
                    }
                    globalCell += cellsInTile
                }
            }
        }

        // Build-time invariant: no cell may appear in both maps (FR-007)
        val overlapCells = exitMap.values.flatten().toSet() intersect entranceMap.keys
        check(overlapCells.isEmpty()) {
            "TopologyBuilder invariant violated: entrance and exit cells overlap at $overlapCells"
        }

        val buildingEntrancesMap = buildMap<BuildingId, MutableList<CellPos>> {
            for ((cell, bid) in entranceMap) getOrPut(bid) { mutableListOf() }.add(cell)
        }.mapValues { it.value.toList() }

        return TopologyGraph(
            nodes = nodes,
            edges = edges,
            intersections = intersections,
            cellPosIndex = cellPosIndex,
            exitMap = exitMap.mapValues { it.value.toList() },
            entranceMap = entranceMap,
            buildingEntrancesMap = buildingEntrancesMap,
        )
    }

    private fun internalPathCells(fromArm: CardinalDir, toArm: CardinalDir): Int = when (toArm) {
        fromArm.opposite()    -> config.cellsInternalStraight
        fromArm.rotate90CCW() -> config.cellsInternalRight
        else                  -> config.cellsInternalLeft
    }

    private fun traceEdge(start: TilePos, arm: CardinalDir): EdgeTrace? {
        var pos = start.step(arm)
        var direction = arm
        val segments = mutableListOf<TileSegment>()
        while (tiles[pos]?.isRoadTile() == true) {
            val tile = tiles.getValue(pos)
            val entryArm = direction.opposite()
            segments += TileSegment(pos, tile.roadCells(entryArm, config))
            direction = tile.roadExitDir(entryArm)
            pos = pos.step(direction)
        }
        if (tiles[pos]?.isIntersectionTile() != true) return null
        return EdgeTrace(segments, pos, direction.opposite())
    }
}
