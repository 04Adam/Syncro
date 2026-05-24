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

        // Phase 3: road-lane edge tracing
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
            }
        }

        return TopologyGraph(nodes, edges, intersections)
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
