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

    // CCW arm order used by the chord-crossing and ring-segment models.
    // N=0, W=1, S=2, E=3 — matches geographic CCW rotation starting from North.
    private val armCCW = mapOf(CardinalDir.N to 0, CardinalDir.W to 1, CardinalDir.S to 2, CardinalDir.E to 3)

    // Returns true when the chord from1→to1 strictly crosses the chord from2→to2 on the
    // 4-arm CCW circle.  Two chords cross iff their endpoints alternate around the circle.
    private fun pathsConflict(from1: CardinalDir, to1: CardinalDir, from2: CardinalDir, to2: CardinalDir): Boolean {
        if (from1 == from2) return false
        val a = armCCW[from1]!!
        val b = armCCW[to1]!!
        val c = armCCW[from2]!!
        val d = armCCW[to2]!!
        if (a == b || c == d) return false

        fun strictlyBetweenCCW(x: Int, start: Int, end: Int): Boolean {
            val xRel = (x - start + 4) % 4
            val endRel = (end - start + 4) % 4
            return xRel > 0 && xRel < endRel
        }

        return strictlyBetweenCCW(c, a, b) != strictlyBetweenCCW(d, a, b)
    }

    // Builds the cell conflict map for a regular intersection using the chord-crossing rule.
    // Two conflict classes per crossing path pair:
    //   Centre-cell: mutual block at the physical crossing point (floor(cellCount / 2)).
    //   Entry-cell ("look left"): the yielding vehicle's cell 0 is blocked by the priority
    //     vehicle's cell 0 and its centre cell. One-directional: the vehicle whose left
    //     neighbour arm (CCW order) is the other from-arm must yield. This models the
    //     right-hand traffic rule — yield to vehicles approaching from your left.
    private fun buildIntersectionCellConflicts(
        internalPaths: Set<EdgeId>,
        edges: Map<EdgeId, TopologyEdge>,
        nodes: Map<NodeId, TopologyNode>,
    ): Map<CellPos, List<CellPos>> {
        val result = mutableMapOf<CellPos, MutableList<CellPos>>()
        val pathList = internalPaths.toList()
        for (i in pathList.indices) {
            for (j in i + 1 until pathList.size) {
                val e1 = edges[pathList[i]] ?: continue
                val e2 = edges[pathList[j]] ?: continue
                val from1 = nodes[e1.from]!!.direction
                val to1   = nodes[e1.to]!!.direction
                val from2 = nodes[e2.from]!!.direction
                val to2   = nodes[e2.to]!!.direction
                if (!pathsConflict(from1, to1, from2, to2)) continue

                val centre1 = CellPos(e1.id, e1.cellCount / 2)
                val centre2 = CellPos(e2.id, e2.cellCount / 2)
                result.getOrPut(centre1) { mutableListOf() }.add(centre2)
                result.getOrPut(centre2) { mutableListOf() }.add(centre1)

                // Entry-cell conflict: arm A is to arm B's left when armA == (armB - 1 + 4) % 4.
                // B yields to A → B's entry (cell 0) is blocked by A's entry and A's centre.
                val arm1 = armCCW[from1]!!
                val arm2 = armCCW[from2]!!
                val entry1 = CellPos(e1.id, 0)
                val entry2 = CellPos(e2.id, 0)
                // Entry-cell conflicts are symmetric at the "blocking" level:
                // the yielding vehicle's entry is blocked by the priority vehicle's entry
                // and centre. Additionally, the priority vehicle's entry is also blocked
                // by the yielding vehicle's entry — so that a vehicle already at cell 0
                // (committed to its path) prevents the other from entering as well.
                // This avoids the "merging" visual where a straight vehicle enters alongside
                // a left-turning vehicle that is already on the intersection.
                when {
                    arm1 == (arm2 - 1 + 4) % 4 -> {
                        // arm1 is to arm2's left → path2 yields to path1
                        result.getOrPut(entry2) { mutableListOf() }.also { it.add(entry1); it.add(centre1) }
                        result.getOrPut(entry1) { mutableListOf() }.add(entry2)
                    }
                    arm2 == (arm1 - 1 + 4) % 4 -> {
                        // arm2 is to arm1's left → path1 yields to path2
                        result.getOrPut(entry1) { mutableListOf() }.also { it.add(entry2); it.add(centre2) }
                        result.getOrPut(entry2) { mutableListOf() }.add(entry1)
                    }
                    else -> {
                        // Non-adjacent from-arms (shouldn't occur for chord-crossing conflicts).
                        // Fallback: lower CCW index has priority.
                        if (arm1 < arm2) {
                            result.getOrPut(entry2) { mutableListOf() }.also { it.add(entry1); it.add(centre1) }
                            result.getOrPut(entry1) { mutableListOf() }.add(entry2)
                        } else {
                            result.getOrPut(entry1) { mutableListOf() }.also { it.add(entry2); it.add(centre2) }
                            result.getOrPut(entry2) { mutableListOf() }.add(entry1)
                        }
                    }
                }
            }
        }
        return result.mapValues { it.value.toList() }
    }

    // Builds the cell conflict map for a roundabout using a ring-segment model.
    // The ring is divided into 4 CCW segments of 2 cells each (N-W, W-S, S-E, E-N).
    // Each arm's entry segment is its CCW index (N=0, W=1, S=2, E=3).
    // Cell i of a path entering from arm A occupies ring position (startSeg + i/2) % 4, i%2.
    // Two rule classes:
    //   Same-position: cells sharing the same ring address physically overlap → conflict.
    //   Adjacent-position: the last position of segment s-1 (addr (s-1, 1)) borders the first
    //     position of segment s (addr (s, 0)). A vehicle entering at arm s must yield to vehicles
    //     already approaching from the upstream segment ("look left" rule).
    private fun buildRoundaboutCellConflicts(
        internalPaths: Set<EdgeId>,
        edges: Map<EdgeId, TopologyEdge>,
        nodes: Map<NodeId, TopologyNode>,
    ): Map<CellPos, List<CellPos>> {
        val ringToCell = mutableMapOf<Pair<Int, Int>, MutableList<CellPos>>()
        for (eid in internalPaths) {
            val edge = edges[eid] ?: continue
            val startSeg = armCCW[nodes[edge.from]!!.direction]!!
            for (cellIdx in 0 until edge.cellCount) {
                val addr = (startSeg + cellIdx / 2) % 4 to cellIdx % 2
                ringToCell.getOrPut(addr) { mutableListOf() }.add(CellPos(eid, cellIdx))
            }
        }
        val result = mutableMapOf<CellPos, MutableList<CellPos>>()

        // Same-position conflicts.
        for ((_, cells) in ringToCell) {
            for (cell1 in cells) {
                for (cell2 in cells) {
                    if (cell1 != cell2) result.getOrPut(cell1) { mutableListOf() }.add(cell2)
                }
            }
        }

        // Adjacent-position conflicts (one-directional): the first position of segment s
        // (addr (s, 0)) must yield to vehicles at the last position of segment s-1 (addr (s-1, 1)).
        // One-directional: only the entry cell (s, 0) gains the upstream cell in its conflict list.
        // The upstream cell does NOT gain the entry cell — ring vehicles have priority over
        // entering vehicles and must never be blocked by them (prevents circular ring deadlock).
        for (s in 0 until 4) {
            val entryCells    = ringToCell[s to 0]               ?: continue
            val upstreamCells = ringToCell[(s - 1 + 4) % 4 to 1] ?: continue
            for (cell1 in entryCells) {
                for (cell2 in upstreamCells) {
                    result.getOrPut(cell1) { mutableListOf() }.add(cell2)
                    // Intentionally no reverse: cell2 must not be blocked by cell1.
                }
            }
        }

        return result.mapValues { it.value.toList() }
    }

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

            val isRoundabout = type == TileType.Roundabout
            val internalPaths = mutableSetOf<EdgeId>()
            for (fromArm in arms) {
                for (toArm in arms) {
                    if (fromArm == toArm && !isRoundabout) continue
                    val eid = EdgeId("${pos.col}_${pos.row}_${fromArm.name}_${toArm.name}")
                    edges[eid] = TopologyEdge(
                        id = eid,
                        from = inputs.getValue(fromArm),
                        to = outputs.getValue(toArm),
                        cellCount = if (isRoundabout) roundaboutPathCells(fromArm, toArm) else internalPathCells(fromArm, toArm),
                        isIntersectionPath = true,
                        maxVelocity = if (isRoundabout) config.vMaxRoundabout else Int.MAX_VALUE,
                    )
                    internalPaths.add(eid)
                }
            }

            val cellConflicts = if (isRoundabout)
                buildRoundaboutCellConflicts(internalPaths, edges, nodes)
            else
                buildIntersectionCellConflicts(internalPaths, edges, nodes)

            intersections[iid] = TopologyIntersection(
                id = iid,
                inputs = inputs,
                outputs = outputs,
                internalPaths = internalPaths,
                phases = listOf(SignalPhase("${pos.col}_${pos.row}_p0", internalPaths, 70)),
                cellConflicts = cellConflicts,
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

    // Roundabout paths have lengths proportional to how far around the ring the vehicle travels.
    // Each quarter-turn of the ring = 2 cells; a U-turn covers all 4 quarters = 8 cells.
    private fun roundaboutPathCells(fromArm: CardinalDir, toArm: CardinalDir): Int = when (toArm) {
        fromArm.rotate90CCW() -> 2   // first exit  (1 quarter CCW)
        fromArm.opposite()    -> 4   // second exit (2 quarters)
        fromArm.rotate90CW()  -> 6   // third exit  (3 quarters)
        fromArm               -> 8   // U-turn      (full circle)
        else -> error("roundaboutPathCells: unexpected arm pair $fromArm → $toArm")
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
