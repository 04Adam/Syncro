package syncro.domain.traffic

import syncro.domain.city.CardinalDir
import syncro.domain.city.EdgeId
import syncro.domain.city.IntersectionId
import syncro.domain.city.NodeId
import syncro.domain.city.TilePos
import syncro.domain.city.TopologyIntersection
import syncro.domain.simulation.BalanceConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhaseSchedulerTest {

    private val scheduler: PhaseScheduler = PhaseSchedulerImpl(BalanceConfig())

    // Builds a minimal intersection with [count] phases, each owning one unique EdgeId.
    private fun fakeIntersection(count: Int): TopologyIntersection {
        val phases = (0 until count).map { i -> SignalPhase("p$i", setOf(EdgeId("path_$i"))) }
        return TopologyIntersection(
            id = IntersectionId(TilePos(0, 0)),
            inputs = mapOf(CardinalDir.N to NodeId("in_N")),
            outputs = mapOf(CardinalDir.S to NodeId("out_S")),
            internalPaths = phases.flatMap { it.greenPaths }.toSet(),
            phases = phases,
            cellConflicts = emptyMap(),
        )
    }

    private fun equalSplit(count: Int): List<Float> = List(count) { 1f / count }

    private fun initialState() = PhaseSchedulerState(cyclePhase = 0f)

    // T-PS-001: FixedTime cycles through phases at correct positions
    @Test
    fun fixedTimeCyclesThroughPhasesAtCorrectPositions() {
        val intersection = fakeIntersection(4)
        val split = equalSplit(4)  // each phase occupies [0.0,0.25), [0.25,0.5), [0.5,0.75), [0.75,1.0)
        val cycleLength = 40

        // After 10 ticks: cyclePhase = 10/40 = 0.25, entering phase 1
        var state = initialState()
        var output: SignalOutput? = null
        repeat(10) { state = scheduler.tick(intersection, cycleLength, split, state).also { output = it.second }.first }

        assertEquals(intersection.phases[1], output!!.currentPhase,
            "After 10 ticks with equal split and cycleLength=40, should be in phase 1")
        assertTrue(state.cyclePhase >= 0.25f - 1e-5f && state.cyclePhase < 0.5f,
            "cyclePhase should be in [0.25, 0.5) after 10 ticks; got ${state.cyclePhase}")
    }

    // T-PS-002: Single-phase intersection (roundabout) never advances
    @Test
    fun singlePhaseIntersectionNeverAdvances() {
        val intersection = fakeIntersection(1)
        val split = listOf(1f)
        val cycleLength = 60

        var state = initialState()
        repeat(200) {
            val (newState, output) = scheduler.tick(intersection, cycleLength, split, state)
            assertEquals(intersection.phases[0], output.currentPhase,
                "Single-phase intersection must always be in phase 0")
            assertEquals(Int.MAX_VALUE, output.nextPhaseIn,
                "nextPhaseIn must be Int.MAX_VALUE for single-phase intersection")
            state = newState
        }
    }

    // T-PS-003: Split change does not reset cyclePhase
    @Test
    fun splitChangeDoesNotResetCyclePhase() {
        val intersection = fakeIntersection(2)
        val cycleLength = 60

        // Advance 15 ticks with equal split → cyclePhase ≈ 0.25
        var state = initialState()
        repeat(15) { state = scheduler.tick(intersection, cycleLength, listOf(0.5f, 0.5f), state).first }
        val cyclePhaseBeforeChange = state.cyclePhase

        // Change split; next tick must advance from the same cyclePhase, not reset
        val (newState, _) = scheduler.tick(intersection, cycleLength, listOf(0.25f, 0.75f), state)
        val expectedCyclePhase = (cyclePhaseBeforeChange + 1f / cycleLength) % 1f

        assertEquals(expectedCyclePhase, newState.cyclePhase, absoluteTolerance = 1e-5f,
            "cyclePhase must advance from existing position after split change, not reset")
    }

    // T-PS-004: cycleLength change does not reset cyclePhase
    @Test
    fun cycleLengthChangeDoesNotResetCyclePhase() {
        val intersection = fakeIntersection(2)
        val split = listOf(0.5f, 0.5f)

        // Advance to cyclePhase ≈ 0.5
        var state = initialState()
        repeat(30) { state = scheduler.tick(intersection, 60, split, state).first }
        val cyclePhaseBeforeChange = state.cyclePhase

        // Change cycleLength from 60 to 120; cyclePhase must continue from same position
        val (newState, _) = scheduler.tick(intersection, 120, split, state)
        val expectedCyclePhase = (cyclePhaseBeforeChange + 1f / 120) % 1f

        assertEquals(expectedCyclePhase, newState.cyclePhase, absoluteTolerance = 1e-5f,
            "cyclePhase must advance by 1/newCycleLength after cycleLength change, not reset")
    }

    // T-PS-005: ManualControl stays on selected phase (split = [0, 1, 0, 0])
    @Test
    fun manualControlStaysOnSelectedPhase() {
        val intersection = fakeIntersection(4)
        val split = listOf(0f, 1f, 0f, 0f)
        val cycleLength = 60

        var state = initialState()
        repeat(200) {
            val (newState, output) = scheduler.tick(intersection, cycleLength, split, state)
            assertEquals(intersection.phases[1], output.currentPhase,
                "ManualControl split=[0,1,0,0] must always yield phase 1")
            state = newState
        }
    }

    // T-PS-006: ManualControl switches immediately when split changes
    @Test
    fun manualControlSwitchesImmediatelyOnSplitChange() {
        val intersection = fakeIntersection(4)
        val cycleLength = 60

        // 10 ticks with phase 1 active
        var state = initialState()
        repeat(10) { state = scheduler.tick(intersection, cycleLength, listOf(0f, 1f, 0f, 0f), state).first }

        // On tick 11: switch to phase 2
        val (_, output) = scheduler.tick(intersection, cycleLength, listOf(0f, 0f, 1f, 0f), state)
        assertEquals(intersection.phases[2], output.currentPhase,
            "Phase must switch to phase 2 immediately on split change")
    }

    // T-PS-007: nextPhaseIn counts down monotonically within a phase, then resets at boundary
    @Test
    fun nextPhaseInCountsDownMonotonically() {
        val intersection = fakeIntersection(4)
        val split = equalSplit(4)
        val cycleLength = 40  // each phase = 10 ticks

        var state = initialState()
        var prevNextPhaseIn = Int.MAX_VALUE
        var seenBoundaryReset = false

        repeat(cycleLength) { tick ->
            val (newState, output) = scheduler.tick(intersection, cycleLength, split, state)
            if (output.nextPhaseIn > prevNextPhaseIn) {
                // Only allowed at a phase boundary (nextPhaseIn jumps to the new phase's remaining time)
                seenBoundaryReset = true
            } else {
                assertTrue(output.nextPhaseIn <= prevNextPhaseIn,
                    "nextPhaseIn must be non-increasing within a phase (tick $tick)")
            }
            prevNextPhaseIn = output.nextPhaseIn
            state = newState
        }
        assertTrue(seenBoundaryReset, "nextPhaseIn must reset at a phase boundary within one full cycle")
    }

    // T-PS-008: Determinism — same inputs always produce same output
    @Test
    fun tickIsDeterministic() {
        val intersection = fakeIntersection(4)
        val split = equalSplit(4)
        val cycleLength = 60
        val initState = PhaseSchedulerState(cyclePhase = 0.3f)

        val (stateA, outA) = scheduler.tick(intersection, cycleLength, split, initState)
        val (stateB, outB) = scheduler.tick(intersection, cycleLength, split, initState)

        assertEquals(stateA, stateB, "PhaseScheduler.tick must be deterministic: states differ")
        assertEquals(outA, outB, "PhaseScheduler.tick must be deterministic: outputs differ")
    }
}
