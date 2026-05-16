package syncro.domain.city

import syncro.domain.traffic.SignalTier
import kotlin.math.hypot

object CityFactory {

    private const val GRID_SPACING = 200f
    private const val DEFAULT_SPEED_LIMIT = 50f
    private const val DEFAULT_CAPACITY = 6
    private const val BUILDING_OFFSET = 60f
    private const val RESIDENTIAL_PARKED = 3
    private const val BUILDING_CAPACITY = 6

    fun seedCity(): City {
        val positions = nodeGrid()
        val connections = roadConnections()
        val segments = buildSegments(positions, connections)
        val intersections = buildIntersections(positions, segments)
        val buildings = buildBuildings(intersections)

        val center = Vec2(
            x = positions.values.map { it.x }.average().toFloat(),
            y = positions.values.map { it.y }.average().toFloat(),
        )
        val radius = positions.values
            .maxOf { hypot(it.x - center.x, it.y - center.y) }

        return City(
            intersections = intersections,
            segments = segments,
            buildings = buildings,
            center = center,
            radius = radius,
            day = 1,
        )
    }

    private fun nodeGrid(): Map<IntersectionId, Vec2> = buildMap {
        for (row in 0..2) {
            for (col in 0..3) {
                val id = IntersectionId("i$col$row")
                put(id, Vec2(col * GRID_SPACING, row * GRID_SPACING))
            }
        }
    }

    private data class RoadSpec(
        val a: IntersectionId,
        val b: IntersectionId,
        val isDiagonal: Boolean = false,
    )

    private fun roadConnections(): List<RoadSpec> = buildList {
        for (row in 0..2) {
            for (col in 0..2) {
                add(RoadSpec(IntersectionId("i$col$row"), IntersectionId("i${col + 1}$row")))
            }
        }
        for (col in 0..3) {
            for (row in 0..1) {
                add(RoadSpec(IntersectionId("i$col$row"), IntersectionId("i$col${row + 1}")))
            }
        }
        add(RoadSpec(IntersectionId("i00"), IntersectionId("i11"), isDiagonal = true))
        add(RoadSpec(IntersectionId("i32"), IntersectionId("i21"), isDiagonal = true))
    }

    private fun buildSegments(
        positions: Map<IntersectionId, Vec2>,
        connections: List<RoadSpec>,
    ): Map<RoadSegmentId, RoadSegment> {
        val out = mutableMapOf<RoadSegmentId, RoadSegment>()
        for (road in connections) {
            val pa = positions.getValue(road.a)
            val pb = positions.getValue(road.b)
            val length = hypot(pb.x - pa.x, pb.y - pa.y)
            out += directedSegment(road.a, road.b, length, road.isDiagonal)
            out += directedSegment(road.b, road.a, length, road.isDiagonal)
        }
        return out
    }

    private fun directedSegment(
        from: IntersectionId,
        to: IntersectionId,
        length: Float,
        isDiagonal: Boolean,
    ): Pair<RoadSegmentId, RoadSegment> {
        val id = RoadSegmentId("${from.value}->${to.value}")
        return id to RoadSegment(
            id = id,
            from = from,
            to = to,
            length = length,
            speedLimit = DEFAULT_SPEED_LIMIT,
            capacity = DEFAULT_CAPACITY,
            currentOccupancy = 0,
            isDiagonal = isDiagonal,
            isBlocked = false,
        )
    }

    private fun buildIntersections(
        positions: Map<IntersectionId, Vec2>,
        segments: Map<RoadSegmentId, RoadSegment>,
    ): Map<IntersectionId, Intersection> {
        val incidentByNode: Map<IntersectionId, Set<RoadSegmentId>> = positions.keys
            .associateWith { node ->
                segments.values
                    .filter { it.from == node || it.to == node }
                    .map { it.id }
                    .toSet()
            }

        return positions.mapValues { (id, pos) ->
            val incident = incidentByNode.getValue(id)
            // Each physical road contributes 2 directed segments to a node.
            val physicalRoads = incident.size / 2
            val type: IntersectionType = if (physicalRoads >= 4) IntersectionType.X else IntersectionType.T
            Intersection(
                id = id,
                position = pos,
                type = type,
                signalTier = SignalTier.Uncontrolled,
                automations = emptySet(),
                connectedSegments = incident,
            )
        }
    }

    private data class BuildingSpec(
        val slug: String,
        val type: BuildingType,
        val anchor: IntersectionId,
        val dx: Float,
        val dy: Float,
    )

    private fun buildBuildings(
        intersections: Map<IntersectionId, Intersection>,
    ): Map<BuildingId, Building> {
        val plan = listOf(
            BuildingSpec("home_nw", BuildingType.Residential, IntersectionId("i00"), -BUILDING_OFFSET, -BUILDING_OFFSET),
            BuildingSpec("home_ne", BuildingType.Residential, IntersectionId("i30"), BUILDING_OFFSET, -BUILDING_OFFSET),
            BuildingSpec("home_sw", BuildingType.Residential, IntersectionId("i02"), -BUILDING_OFFSET, BUILDING_OFFSET),
            BuildingSpec("home_se", BuildingType.Residential, IntersectionId("i32"), BUILDING_OFFSET, BUILDING_OFFSET),
            BuildingSpec("office_n", BuildingType.Office, IntersectionId("i11"), 0f, -BUILDING_OFFSET),
            BuildingSpec("office_e", BuildingType.Office, IntersectionId("i21"), BUILDING_OFFSET, 0f),
            BuildingSpec("office_s", BuildingType.Office, IntersectionId("i12"), 0f, BUILDING_OFFSET),
        )
        return plan.associate { spec ->
            val anchor = intersections.getValue(spec.anchor)
            val id = BuildingId(spec.slug)
            val parked = if (spec.type == BuildingType.Residential) RESIDENTIAL_PARKED else 0
            id to Building(
                id = id,
                position = Vec2(anchor.position.x + spec.dx, anchor.position.y + spec.dy),
                type = spec.type,
                nearestIntersection = spec.anchor,
                parkedVehicleCount = parked,
                capacity = BUILDING_CAPACITY,
            )
        }
    }
}
