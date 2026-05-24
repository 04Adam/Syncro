package syncro.app.game

import kotlinx.coroutines.test.runTest
import syncro.domain.city.HardCodedCityGenerator
import syncro.domain.simulation.BalanceConfig
import syncro.domain.simulation.DayPhase
import syncro.domain.simulation.GameTime
import syncro.domain.simulation.GameTourPhase
import syncro.domain.simulation.NoOpGameLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DayCycleOrchestratorTest {

    private val config = BalanceConfig()

    private fun timeAt(hour: Int) = GameTime(
        day = 1,
        tick = 0,
        hourOfDay = hour.toFloat(),
        phase = DayPhase.of(hour),
    )

    @Test
    fun `phase sequence advances through all 7 DaySimulation phases in order`() = runTest {
        val orchestrator = DayCycleOrchestrator(
            cityGenerator = HardCodedCityGenerator(),
            logger = NoOpGameLogger,
            scope = this,
            config = config,
        )

        assertEquals(GameTourPhase.DaySimulation(DayPhase.EARLY_MORNING), orchestrator.tourPhase.value)

        orchestrator.onTick(timeAt(7), emptyList())
        assertEquals(GameTourPhase.DaySimulation(DayPhase.MORNING_RUSH), orchestrator.tourPhase.value)

        orchestrator.onTick(timeAt(9), emptyList())
        assertEquals(GameTourPhase.DaySimulation(DayPhase.MIDDAY), orchestrator.tourPhase.value)

        orchestrator.onTick(timeAt(14), emptyList())
        assertEquals(GameTourPhase.DaySimulation(DayPhase.MIDDAY_RUSH), orchestrator.tourPhase.value)

        orchestrator.onTick(timeAt(16), emptyList())
        assertEquals(GameTourPhase.DaySimulation(DayPhase.AFTERNOON), orchestrator.tourPhase.value)

        orchestrator.onTick(timeAt(17), emptyList())
        assertEquals(GameTourPhase.DaySimulation(DayPhase.EVENING_RUSH), orchestrator.tourPhase.value)

        orchestrator.onTick(timeAt(21), emptyList())
        assertEquals(GameTourPhase.DaySimulation(DayPhase.LATE_EVENING), orchestrator.tourPhase.value)
    }

    @Test
    fun `each phase boundary fires exactly one tourPhase transition`() = runTest {
        val orchestrator = DayCycleOrchestrator(
            cityGenerator = HardCodedCityGenerator(),
            logger = NoOpGameLogger,
            scope = this,
            config = config,
        )

        val boundaries = listOf(
            7  to DayPhase.MORNING_RUSH,
            9  to DayPhase.MIDDAY,
            14 to DayPhase.MIDDAY_RUSH,
            16 to DayPhase.AFTERNOON,
            17 to DayPhase.EVENING_RUSH,
            21 to DayPhase.LATE_EVENING,
        )

        for ((hour, expectedPhase) in boundaries) {
            val before = orchestrator.tourPhase.value

            orchestrator.onTick(timeAt(hour), emptyList())
            val after = orchestrator.tourPhase.value

            assertEquals(
                GameTourPhase.DaySimulation(expectedPhase),
                after,
                "Expected transition to $expectedPhase at hour $hour",
            )
            assertTrue(before != after, "Expected phase change at hour $hour")

            // Second tick at same hour must not trigger another transition
            orchestrator.onTick(timeAt(hour), emptyList())
            assertEquals(after, orchestrator.tourPhase.value, "Unexpected extra transition at hour $hour")
        }
    }

    @Test
    fun `rush phases have departure probability at least 3x MIDDAY`() {
        val params = config.departureParamsByPhase
        val middayP = params.getValue(DayPhase.MIDDAY).departureProbabilityPerBuilding

        val rushPhases = listOf(DayPhase.MORNING_RUSH, DayPhase.MIDDAY_RUSH, DayPhase.EVENING_RUSH)
        for (phase in rushPhases) {
            val rushP = params.getValue(phase).departureProbabilityPerBuilding
            assertTrue(
                rushP >= 3f * middayP,
                "Expected $phase ($rushP) >= 3x MIDDAY ($middayP)",
            )
        }
    }

    @Test
    fun `LATE_EVENING departure probability is exactly 0_0f`() {
        val p = config.departureParamsByPhase
            .getValue(DayPhase.LATE_EVENING)
            .departureProbabilityPerBuilding
        assertEquals(0.0f, p)
    }
}
