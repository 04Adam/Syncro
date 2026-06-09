package syncro.domain.simulation

import syncro.domain.city.BuildingId
import syncro.domain.city.VehicleId
import syncro.domain.persistence.SessionState

// A vehicle reaching its destination building this tick, earning a reward. A first-class domain
// output of SimulationEngine.tick — distinct from the diagnostic GameLogEvent stream. The app layer
// turns these into UI feedback (the floating "+§reward" labels); logging stays a separate concern.
//
// perfectTravelTicks/elapsedTicks are the trip's intrinsic travel-time figures at arrival; they let
// the app layer re-emit the diagnostic DestinationReached event without the movement engine needing
// a logger. The running wallet total is NOT carried here (it is reconstructed by SimulationEngineImpl
// for CurrencyEarned), keeping this feedback type free of mutable wallet state.
data class TripArrival(
    val vehicleId: VehicleId,
    val buildingId: BuildingId,
    val reward: Float,
    val perfectTravelTicks: Int,
    val elapsedTicks: Int,
)

// The result of one simulation tick: the new authoritative state plus the transient events that
// happened during it. Returning events as data (rather than via a side-channel logger) keeps the
// tick a pure function and the domain→app boundary an honest data flow.
data class TickResult(
    val state: SessionState,
    val arrivals: List<TripArrival> = emptyList(),
)

// The currency a completed trip earns: the base reward scaled by travel-time efficiency
// (min(perfect / elapsed, 1)). The single source of truth for the reward formula, shared by the
// movement engine (which credits the wallet) and the simulation engine (which surfaces the arrival).
fun tripReward(perfectTravelTicks: Int, elapsedTicks: Int, config: BalanceConfig): Float {
    val efficiency = if (perfectTravelTicks == 0) {
        1f
    } else {
        minOf(perfectTravelTicks.toFloat() / elapsedTicks.toFloat(), 1f)
    }
    return config.baseTripReward * efficiency
}
