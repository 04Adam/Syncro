package syncro.app.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import syncro.domain.city.GreenwayId
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.city.IntersectionId
import syncro.domain.greenway.Greenway
import syncro.domain.greenway.GreenwayEdge
import syncro.domain.simulation.PlayerAction
import syncro.domain.traffic.SignalTier

class PlayerActionReducerCycleLengthTest {

    private val session = initialSessionState(HardCodedCityGenerator())

    // First signalled intersection, switched to FixedTime so the control is in scope.
    private val targetId: IntersectionId = session.intersectionControl.keys.first()

    private fun fixedTimeSession() = session.copy(
        intersectionControl = session.intersectionControl + (targetId to
            session.intersectionControl.getValue(targetId).copy(signalTier = SignalTier.FixedTime())),
    )

    @Test
    fun setsCycleLengthWithinBounds() {
        val state = fixedTimeSession()
        val result = applyPlayerAction(PlayerAction.SetCycleLength(targetId, 80), state)
        assertEquals(80, result.intersectionControl.getValue(targetId).cycleLength)
    }

    @Test
    fun clampsBelowMinimum() {
        val state = fixedTimeSession()
        val result = applyPlayerAction(PlayerAction.SetCycleLength(targetId, 5), state)
        assertEquals(state.config.minCycleLengthTicks, result.intersectionControl.getValue(targetId).cycleLength)
    }

    @Test
    fun clampsAboveMaximum() {
        val state = fixedTimeSession()
        val result = applyPlayerAction(PlayerAction.SetCycleLength(targetId, 10_000), state)
        assertEquals(state.config.maxCycleLengthTicks, result.intersectionControl.getValue(targetId).cycleLength)
    }

    @Test
    fun unknownIntersectionIsNoOp() {
        val state = fixedTimeSession()
        val unknown = IntersectionId(syncro.domain.city.TilePos(-999, -999))
        val result = applyPlayerAction(PlayerAction.SetCycleLength(unknown, 80), state)
        assertSame(state, result)
    }

    @Test
    fun greenwayMemberIsNoOp() {
        val baseline = fixedTimeSession()
        val edge = GreenwayEdge(
            from = targetId,
            to = baseline.intersectionControl.keys.elementAt(1),
            fromThroughPath = baseline.city.topology.intersections.getValue(targetId).internalPaths.first(),
            toThroughPath = baseline.city.topology.intersections
                .getValue(baseline.intersectionControl.keys.elementAt(1)).internalPaths.first(),
            travelTicks = 10,
        )
        val state = baseline.copy(
            greenways = listOf(
                Greenway(
                    id = GreenwayId("g1"),
                    edges = setOf(edge),
                    root = targetId,
                    cycleLength = baseline.intersectionControl.getValue(targetId).cycleLength,
                ),
            ),
        )
        val result = applyPlayerAction(PlayerAction.SetCycleLength(targetId, 80), state)
        assertSame(state, result)
    }
}
