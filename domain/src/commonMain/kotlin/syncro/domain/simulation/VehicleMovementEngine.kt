package syncro.domain.simulation

import kotlin.random.Random
import syncro.domain.city.TopologyGraph
import syncro.domain.persistence.SessionState

// Domain component that advances all Moving vehicles by one Nagel–Schreckenberg tick.
// Stateless between calls; deterministic given a fixed Random seed.
interface VehicleMovementEngine {
    fun tick(state: SessionState, topology: TopologyGraph, random: Random): SessionState
}
