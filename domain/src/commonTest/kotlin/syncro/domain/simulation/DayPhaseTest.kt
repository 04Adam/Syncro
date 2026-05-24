package syncro.domain.simulation

import kotlin.test.Test
import kotlin.test.assertEquals

class DayPhaseTest {

    @Test
    fun `NIGHT covers midnight to early morning`() {
        assertEquals(DayPhase.NIGHT, DayPhase.of(0))
        assertEquals(DayPhase.NIGHT, DayPhase.of(5))
    }

    @Test
    fun `EARLY_MORNING starts at hour 6`() {
        assertEquals(DayPhase.EARLY_MORNING, DayPhase.of(6))
    }

    @Test
    fun `MORNING_RUSH starts at hour 7`() {
        assertEquals(DayPhase.MORNING_RUSH, DayPhase.of(7))
        assertEquals(DayPhase.MORNING_RUSH, DayPhase.of(8))
    }

    @Test
    fun `MIDDAY starts at hour 9`() {
        assertEquals(DayPhase.MIDDAY, DayPhase.of(9))
        assertEquals(DayPhase.MIDDAY, DayPhase.of(13))
    }

    @Test
    fun `MIDDAY_RUSH starts at hour 14`() {
        assertEquals(DayPhase.MIDDAY_RUSH, DayPhase.of(14))
        assertEquals(DayPhase.MIDDAY_RUSH, DayPhase.of(15))
    }

    @Test
    fun `AFTERNOON starts at hour 16`() {
        assertEquals(DayPhase.AFTERNOON, DayPhase.of(16))
    }

    @Test
    fun `EVENING_RUSH starts at hour 17`() {
        assertEquals(DayPhase.EVENING_RUSH, DayPhase.of(17))
        assertEquals(DayPhase.EVENING_RUSH, DayPhase.of(20))
    }

    @Test
    fun `LATE_EVENING starts at hour 21`() {
        assertEquals(DayPhase.LATE_EVENING, DayPhase.of(21))
        assertEquals(DayPhase.LATE_EVENING, DayPhase.of(23))
    }
}
