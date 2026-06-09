package syncro.app.game

import syncro.domain.city.BuildingId
import syncro.domain.city.VehicleId
import syncro.domain.simulation.GameLogEvent
import syncro.domain.simulation.GameLogger

/**
 * A [GameLogger] decorator that bridges domain trip-arrival events onto the UI [UserFeedback]
 * channel. It forwards every event to [delegate] unchanged (so diagnostic logging still happens),
 * and additionally pairs each [GameLogEvent.DestinationReached] (which carries the building reached)
 * with the [GameLogEvent.CurrencyEarned] (which carries the authoritative reward amount) that the
 * movement engine emits immediately afterwards for the same vehicle. The paired result is pushed to
 * [sink] as a [UserFeedback.TripReward].
 *
 * Wiring: constructed at the composition root, injected into `VehicleMovementEngineImpl`, and handed
 * to [GameViewModel], which sets [sink] to emit on its feedback flow.
 *
 * Threading: [log] is called synchronously from the simulation tick on `Dispatchers.Default`, which
 * is single-threaded per session, so the [pendingBuilding] map needs no synchronisation. [sink] is
 * assigned once at startup before the game loop begins.
 */
class FeedbackGameLogger(private val delegate: GameLogger) : GameLogger {

    /** Set by [GameViewModel] to forward paired rewards onto its feedback flow. */
    var sink: ((UserFeedback) -> Unit)? = null

    // The building from the most recent DestinationReached, awaiting its CurrencyEarned partner.
    private val pendingBuilding = HashMap<VehicleId, BuildingId>()

    override fun log(event: GameLogEvent) {
        delegate.log(event)
        when (event) {
            is GameLogEvent.DestinationReached ->
                pendingBuilding[event.vehicleId] = event.destinationBuildingId

            is GameLogEvent.CurrencyEarned -> {
                val building = pendingBuilding.remove(event.vehicleId) ?: return
                sink?.invoke(UserFeedback.TripReward(building, event.amount))
            }

            else -> {}
        }
    }
}
