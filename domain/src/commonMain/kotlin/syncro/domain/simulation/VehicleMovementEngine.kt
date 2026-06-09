package syncro.domain.simulation

import kotlin.random.Random
import syncro.domain.city.TopologyGraph
import syncro.domain.persistence.SessionState

// Domain component that advances all Moving vehicles by one Nagel–Schreckenberg tick.
// Stateless between calls; deterministic given a fixed Random seed. Returns a TickResult: the new
// state plus the trip arrivals credited this tick — surfaced as data rather than leaked through a
// diagnostic logger side-channel.
interface VehicleMovementEngine {
    fun tick(state: SessionState, topology: TopologyGraph, random: Random): TickResult
}
