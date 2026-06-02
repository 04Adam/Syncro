package syncro.domain.greenway

import syncro.domain.city.EdgeId
import syncro.domain.city.GreenwayId
import syncro.domain.city.IntersectionId

// One undirected edge in the greenway tree: a road connection between two adjacent member intersections.
data class GreenwayEdge(
    val from: IntersectionId,
    val to: IntersectionId,
    val fromThroughPath: EdgeId,  // internal edge at `from` for traffic flowing from→to
    val toThroughPath: EdgeId,    // internal edge at `to` for traffic flowing to→from
    val travelTicks: Int,         // average road travel time in ticks (both directions)
)

// A greenway is an undirected acyclic tree of intersections coordinated for green-wave progression.
data class Greenway(
    val id: GreenwayId,
    val edges: Set<GreenwayEdge>,   // forms an undirected acyclic tree; validated at creation
    val root: IntersectionId,       // the intersection whose cyclePhase is not changed when greenway is applied
    val cycleLength: Int,
)
