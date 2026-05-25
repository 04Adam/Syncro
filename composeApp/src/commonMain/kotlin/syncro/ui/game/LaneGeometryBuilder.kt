package syncro.ui.game

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import syncro.domain.city.Building
import syncro.domain.city.BuildingId
import syncro.domain.city.CardinalDir
import syncro.domain.city.CellPos
import syncro.domain.city.EdgeId
import syncro.domain.city.TileType
import syncro.domain.city.TilePos
import syncro.domain.city.TopologyEdge
import syncro.domain.city.TopologyGraph
import syncro.domain.city.TopologyNode
import syncro.domain.city.isRoadTile
import syncro.domain.city.opposite
import syncro.domain.city.roadCells
import syncro.domain.city.roadExitDir
import syncro.domain.city.step
import syncro.domain.simulation.BalanceConfig

data class GeometryCache(
    val laneByEdge: Map<EdgeId, LaneGeometry>,
    val buildingSideByEntrance: Map<CellPos, BuildingSideDirection>,
)

object LaneGeometryBuilder {

    private const val ARC_SAMPLES_PER_QUARTER = 12

    fun build(
        topology: TopologyGraph,
        tiles: Map<TilePos, TileType>,
        buildings: Map<BuildingId, Building>,
        config: BalanceConfig,
    ): GeometryCache {
        val laneByEdge = HashMap<EdgeId, LaneGeometry>(topology.edges.size)
        for ((edgeId, edge) in topology.edges) {
            laneByEdge[edgeId] = buildEdgeGeometry(edge, topology, tiles, config)
        }
        val buildingSide = buildBuildingSideMap(topology, buildings, laneByEdge)
        return GeometryCache(laneByEdge, buildingSide)
    }

    // ────────────────────────────────────────────────────────────────────────
    // Edge geometry dispatch

    private fun buildEdgeGeometry(
        edge: TopologyEdge,
        topology: TopologyGraph,
        tiles: Map<TilePos, TileType>,
        config: BalanceConfig,
    ): LaneGeometry =
        if (edge.isIntersectionPath) {
            internalPathGeometry(edge, topology, tiles, config)
        } else {
            roadLaneGeometry(edge, topology, tiles, config)
        }

    // ────────────────────────────────────────────────────────────────────────
    // Road-lane edges: span one or more road tiles between two intersections.

    private fun roadLaneGeometry(
        edge: TopologyEdge,
        topology: TopologyGraph,
        tiles: Map<TilePos, TileType>,
        config: BalanceConfig,
    ): LaneGeometry {
        val fromNode = topology.nodes.getValue(edge.from)
        val sourceIntersection = topology.intersections.getValue(fromNode.intersectionId)
        val exitArm = fromNode.direction
        val raw = ArrayList<PathPoint>(edge.cellCount + 4)

        var pos = sourceIntersection.id.tilePos.step(exitArm)
        var direction = exitArm
        var cellsSoFar = 0
        val totalCells = edge.cellCount

        while (tiles[pos]?.isRoadTile() == true) {
            val tile = tiles.getValue(pos)
            val entryArm = direction.opposite()
            val cellsInTile = tile.roadCells(entryArm, config)
            val segment = tileLaneSegment(pos, tile, entryArm, cellsInTile)
            for (sample in segment) {
                val globalProgression = (cellsSoFar + sample.progression * cellsInTile) / totalCells
                raw += sample.copy(progression = globalProgression)
            }
            cellsSoFar += cellsInTile
            direction = tile.roadExitDir(entryArm)
            pos = pos.step(direction)
        }

        return LaneGeometry(edge.id, dedupeAndClamp(raw))
    }

    // ────────────────────────────────────────────────────────────────────────
    // Per-tile lane segment (straight or arc) covering one tile's contribution
    // to a multi-tile road edge. Progression is local to the tile: 0..1.

    private fun tileLaneSegment(
        tilePos: TilePos,
        tile: TileType,
        entryArm: CardinalDir,
        cellsInTile: Int,
    ): List<PathPoint> = when (tile) {
        TileType.StraightH, TileType.StraightV -> straightTileSegment(tilePos, entryArm)
        TileType.TurnNE, TileType.TurnNW, TileType.TurnSE, TileType.TurnSW ->
            turnTileSegment(tilePos, tile, entryArm, cellsInTile)
        else -> error("tileLaneSegment requires a road tile, got $tile at $tilePos")
    }

    private fun straightTileSegment(tilePos: TilePos, entryArm: CardinalDir): List<PathPoint> {
        // Right-hand drive: the lane is offset perpendicular to travel direction.
        val travel = entryArm.opposite()
        val (entry, exit) = entryExitPoints(tilePos, travel)
        val heading = directionHeading(travel)
        return listOf(
            PathPoint(0f, entry.x, entry.y, heading),
            PathPoint(1f, exit.x, exit.y, heading),
        )
    }

    private fun turnTileSegment(
        tilePos: TilePos,
        tile: TileType,
        entryArm: CardinalDir,
        cellsInTile: Int,
    ): List<PathPoint> {
        val travelIn = entryArm.opposite()
        val travelOut = tile.roadExitDir(entryArm)
        val arcCenter = turnArcCenterTileUnits(tilePos, tile)
        val (entry, _) = entryExitPoints(tilePos, travelIn)
        val (_, exit) = entryExitPoints(tilePos, travelOut)
        val radius = distance(arcCenter, entry)
        val startAngle = angleOf(arcCenter, entry)
        val endAngle = angleOf(arcCenter, exit)
        // Turn-tile arc is always ≤ 90°; the shorter-arc sweep is what we want.
        val sweep = normaliseAngle(endAngle - startAngle)
        val samples = ARC_SAMPLES_PER_QUARTER.coerceAtLeast(cellsInTile + 1)
        val tangentSign = if (sweep > 0f) 1f else -1f
        val result = ArrayList<PathPoint>(samples + 1)
        for (i in 0..samples) {
            val t = i.toFloat() / samples
            val angle = startAngle + sweep * t
            val px = arcCenter.x + radius * cos(angle)
            val py = arcCenter.y + radius * sin(angle)
            val heading = angle + tangentSign * (PI / 2.0).toFloat()
            result += PathPoint(t, px, py, normaliseAngle(heading))
        }
        return result
    }

    // ────────────────────────────────────────────────────────────────────────
    // Intersection internal paths (straight, right turn, left turn) and roundabout.

    private fun internalPathGeometry(
        edge: TopologyEdge,
        topology: TopologyGraph,
        tiles: Map<TilePos, TileType>,
        @Suppress("UNUSED_PARAMETER") config: BalanceConfig,
    ): LaneGeometry {
        val fromNode = topology.nodes.getValue(edge.from)
        val toNode = topology.nodes.getValue(edge.to)
        val tilePos = fromNode.intersectionId.tilePos
        val tileType = tiles[tilePos]
            ?: error("internalPathGeometry: missing tile at $tilePos for edge ${edge.id}")
        val travelIn = fromNode.direction.opposite()
        val travelOut = toNode.direction
        // Intersection internal paths use ε=0 (centerline entry/exit) so that a single
        // circular-arc center exists for right/left turns. The small visual discontinuity
        // at the road→intersection boundary is intentional (FR-022 requires a true 90° arc).
        val (entry, _) = entryExitPoints(tilePos, travelIn, offset = 0f)
        val (_, exit) = entryExitPoints(tilePos, travelOut, offset = 0f)

        return when (tileType) {
            TileType.Roundabout -> roundaboutArc(edge.id, tilePos, fromNode, toNode)
            TileType.IntersectionX, is TileType.IntersectionT -> intersectionInternalArc(
                edge.id, tilePos, fromNode, toNode, entry, exit,
            )
            else -> error("internalPathGeometry: unsupported intersection type $tileType at $tilePos")
        }
    }

    // Roundabout internal path: a clockwise (screen) circular arc on the ring around the
    // tile center. Entry and exit are snapped onto the ring at the arm's angle.
    private fun roundaboutArc(
        edgeId: EdgeId,
        tilePos: TilePos,
        fromNode: TopologyNode,
        toNode: TopologyNode,
    ): LaneGeometry {
        val center = tileCenter(tilePos)
        val radius = ROUNDABOUT_RING_RADIUS
        val entryAngle = armAngle(fromNode.direction)
        val exitAngle = armAngle(toNode.direction)
        val sweep = counterClockwiseSweep(entryAngle, exitAngle)
        val samples = ARC_SAMPLES_PER_QUARTER * 2
        val result = ArrayList<PathPoint>(samples + 1)
        for (i in 0..samples) {
            val t = i.toFloat() / samples
            val angle = entryAngle + sweep * t
            val px = center.x + radius * cos(angle)
            val py = center.y + radius * sin(angle)
            val heading = angle - (PI / 2.0).toFloat()
            result += PathPoint(t, px, py, normaliseAngle(heading))
        }
        return LaneGeometry(edgeId, result)
    }

    private fun armAngle(arm: CardinalDir): Float = when (arm) {
        CardinalDir.N -> (-PI / 2.0).toFloat()
        CardinalDir.E -> 0f
        CardinalDir.S -> (PI / 2.0).toFloat()
        CardinalDir.W -> PI.toFloat()
    }

    private fun intersectionInternalArc(
        edgeId: EdgeId,
        tilePos: TilePos,
        fromNode: TopologyNode,
        toNode: TopologyNode,
        entry: TileF,
        exit: TileF,
    ): LaneGeometry {
        val fromArm = fromNode.direction
        val toArm = toNode.direction
        // Straight-through: same axis, opposite directions.
        if (toArm == fromArm.opposite()) {
            val heading = directionHeading(fromArm.opposite())
            return LaneGeometry(
                edgeId,
                listOf(
                    PathPoint(0f, entry.x, entry.y, heading),
                    PathPoint(1f, exit.x, exit.y, heading),
                ),
            )
        }
        // Right or left turn: 90° arc centered at the corner shared by the from-arm and to-arm.
        // With centerline (offset=0) entry/exit, radius = 0.5.
        val arcCorner = intersectionTurnArcCorner(tilePos, fromArm, toArm)
        val radius = distance(arcCorner, entry)
        val startAngle = angleOf(arcCorner, entry)
        val endAngle = angleOf(arcCorner, exit)
        val sweep = normaliseAngle(endAngle - startAngle)
        val tangentSign = if (sweep > 0f) 1f else -1f
        val samples = ARC_SAMPLES_PER_QUARTER
        val result = ArrayList<PathPoint>(samples + 1)
        for (i in 0..samples) {
            val t = i.toFloat() / samples
            val angle = startAngle + sweep * t
            val px = arcCorner.x + radius * cos(angle)
            val py = arcCorner.y + radius * sin(angle)
            val heading = angle + tangentSign * (PI / 2.0).toFloat()
            result += PathPoint(t, px, py, normaliseAngle(heading))
        }
        return LaneGeometry(edgeId, result)
    }

    // ────────────────────────────────────────────────────────────────────────
    // Per-entrance BuildingSideDirection: which side of the lane the building sits on.

    private fun buildBuildingSideMap(
        topology: TopologyGraph,
        buildings: Map<BuildingId, Building>,
        laneByEdge: Map<EdgeId, LaneGeometry>,
    ): Map<CellPos, BuildingSideDirection> {
        val out = HashMap<CellPos, BuildingSideDirection>(topology.entranceMap.size)
        for ((entranceCell, buildingId) in topology.entranceMap) {
            val tileLoc = topology.cellPosIndex[entranceCell] ?: continue
            val geometry = laneByEdge[entranceCell.edgeId] ?: continue
            val edge = topology.edges[entranceCell.edgeId] ?: continue
            val sample = geometry.interpolate((entranceCell.cell + 0.5f) / edge.cellCount)
            val building = buildings[buildingId] ?: continue
            val buildingCenter = buildingCenterTileUnits(building)
            // Vector from lane sample → building center; cross with heading direction.
            val dx = buildingCenter.x - sample.x
            val dy = buildingCenter.y - sample.y
            val cosH = cos(sample.heading.toDouble())
            val sinH = sin(sample.heading.toDouble())
            // 2D cross product: heading × (toBuilding). Screen y is down so positive
            // cross product means the building lies to the LEFT of the travel direction
            // when viewed on screen (heading is x = cosH, y = sinH).
            val cross = cosH * dy - sinH * dx
            out[entranceCell] = if (cross >= 0) BuildingSideDirection.RIGHT else BuildingSideDirection.LEFT
        }
        return out
    }

    private fun buildingCenterTileUnits(building: Building): TileF {
        val xs = building.occupiedTiles.map { it.col + 0.5f }
        val ys = building.occupiedTiles.map { it.row + 0.5f }
        return TileF(xs.average().toFloat(), ys.average().toFloat())
    }

    // ────────────────────────────────────────────────────────────────────────
    // Geometric primitives

    private data class TileF(val x: Float, val y: Float)

    /**
     * Entry point on the tile edge where a vehicle travelling in [travel] direction
     * enters the tile, and the exit point on the opposite edge. Right-hand drive:
     * the lane sits offset to the right of the road centerline.
     */
    private fun entryExitPoints(tilePos: TilePos, travel: CardinalDir, offset: Float = LANE_OFFSET_TILES): Pair<TileF, TileF> {
        val cx = tilePos.col + 0.5f
        val cy = tilePos.row + 0.5f
        return when (travel) {
            CardinalDir.S -> Pair(
                TileF(cx - offset, tilePos.row.toFloat()),
                TileF(cx - offset, (tilePos.row + 1).toFloat()),
            )
            CardinalDir.N -> Pair(
                TileF(cx + offset, (tilePos.row + 1).toFloat()),
                TileF(cx + offset, tilePos.row.toFloat()),
            )
            CardinalDir.E -> Pair(
                TileF(tilePos.col.toFloat(), cy + offset),
                TileF((tilePos.col + 1).toFloat(), cy + offset),
            )
            CardinalDir.W -> Pair(
                TileF((tilePos.col + 1).toFloat(), cy - offset),
                TileF(tilePos.col.toFloat(), cy - offset),
            )
        }
    }

    private fun directionHeading(travel: CardinalDir): Float = when (travel) {
        CardinalDir.E -> 0f
        CardinalDir.S -> (PI / 2.0).toFloat()
        CardinalDir.W -> PI.toFloat()
        CardinalDir.N -> (-PI / 2.0).toFloat()
    }

    private fun tileCenter(tilePos: TilePos): TileF = TileF(tilePos.col + 0.5f, tilePos.row + 0.5f)

    /** Arc center for a turn tile: the corner of the tile where the two arms meet. */
    private fun turnArcCenterTileUnits(tilePos: TilePos, tile: TileType): TileF = when (tile) {
        TileType.TurnNE -> TileF((tilePos.col + 1).toFloat(), tilePos.row.toFloat())
        TileType.TurnNW -> TileF(tilePos.col.toFloat(), tilePos.row.toFloat())
        TileType.TurnSE -> TileF((tilePos.col + 1).toFloat(), (tilePos.row + 1).toFloat())
        TileType.TurnSW -> TileF(tilePos.col.toFloat(), (tilePos.row + 1).toFloat())
        else -> error("turnArcCenterTileUnits requires a turn tile, got $tile")
    }

    /** For an intersection internal turn (not straight-through), the arc center sits at the corner
     *  whose adjacent edges are the two arms involved. */
    private fun intersectionTurnArcCorner(tilePos: TilePos, fromArm: CardinalDir, toArm: CardinalDir): TileF {
        val arms = setOf(fromArm, toArm)
        return when {
            CardinalDir.N in arms && CardinalDir.E in arms -> TileF((tilePos.col + 1).toFloat(), tilePos.row.toFloat())
            CardinalDir.N in arms && CardinalDir.W in arms -> TileF(tilePos.col.toFloat(), tilePos.row.toFloat())
            CardinalDir.S in arms && CardinalDir.E in arms -> TileF((tilePos.col + 1).toFloat(), (tilePos.row + 1).toFloat())
            CardinalDir.S in arms && CardinalDir.W in arms -> TileF(tilePos.col.toFloat(), (tilePos.row + 1).toFloat())
            else -> error("intersectionTurnArcCorner: arms $arms do not form a corner")
        }
    }

    private fun distance(a: TileF, b: TileF): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    private fun angleOf(center: TileF, point: TileF): Float {
        return kotlin.math.atan2((point.y - center.y).toDouble(), (point.x - center.x).toDouble()).toFloat()
    }

    private fun clockwiseSweep(startAngle: Float, endAngle: Float): Float {
        var diff = endAngle - startAngle
        val twoPi = (2.0 * PI).toFloat()
        while (diff <= 0f) diff += twoPi
        while (diff > twoPi) diff -= twoPi
        return diff
    }

    // Returns the always-negative (CCW in screen coords) sweep from startAngle to endAngle.
    private fun counterClockwiseSweep(startAngle: Float, endAngle: Float): Float {
        var diff = endAngle - startAngle
        val twoPi = (2.0 * PI).toFloat()
        while (diff >= 0f) diff -= twoPi
        while (diff < -twoPi) diff += twoPi
        return diff
    }

    private fun normaliseAngle(a: Float): Float {
        val twoPi = (2.0 * PI).toFloat()
        var x = a
        while (x > PI) x -= twoPi
        while (x <= -PI) x += twoPi
        return x
    }

    private fun dedupeAndClamp(points: List<PathPoint>): List<PathPoint> {
        if (points.isEmpty()) return points
        val out = ArrayList<PathPoint>(points.size)
        out += points.first().copy(progression = 0f)
        var lastProg = 0f
        for (i in 1 until points.size - 1) {
            val p = points[i]
            if (p.progression > lastProg + 1e-5f) {
                out += p
                lastProg = p.progression
            }
        }
        out += points.last().copy(progression = 1f)
        return out
    }

    // Perpendicular distance from road centerline (0.5) to lane center, in tile units.
    // Chosen so the resulting turn-arc radii are 0.5 ± LANE_OFFSET, giving the inner/outer
    // ratio (0.5 − ε) / (0.5 + ε) = 3 / 4 = cellsRoadTurnInner / cellsRoadTurnOuter for the
    // default BalanceConfig (inner=3, outer=4). FR-021 calls for this match.
    private const val LANE_OFFSET_TILES = 1f / 14f
    private const val ROUNDABOUT_RING_RADIUS = 0.30f
}
