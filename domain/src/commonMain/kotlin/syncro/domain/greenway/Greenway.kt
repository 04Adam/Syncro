package syncro.domain.greenway

import syncro.domain.city.EdgeId
import syncro.domain.city.GreenwayId

// A single signal-coordination implication within a greenway:
// when triggerPath receives green, consequentPath should receive green tickOffset ticks later.
data class GreenwayImplication(
    val triggerPath: EdgeId,     // an internal edge of some intersection
    val consequentPath: EdgeId,  // an internal edge of a downstream intersection
    val tickOffset: Int,
)

// A greenway is a directed acyclic structure of signal-coordination implications
// across a road corridor. Each implication propagates green phases downstream.
data class Greenway(
    val id: GreenwayId,
    val implications: List<GreenwayImplication>,
    val cycleLength: Int,  // shared reference cycle length in ticks
)
