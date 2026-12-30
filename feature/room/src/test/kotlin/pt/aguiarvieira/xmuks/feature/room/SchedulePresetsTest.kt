package pt.aguiarvieira.xmuks.feature.room

import org.junit.Assert.assertEquals
import org.junit.Test

class SchedulePresetsTest {
    private val minute = 60_000L

    @Test
    fun `five quick choices, from five minutes to six hours, on the minute`() {
        val now = 1_000 * minute + 42_000
        val presets = SchedulePresets.of(now)
        assertEquals(listOf(5, 30, 60, 180, 360), presets.map { it.minutes })
        assertEquals(1_005 * minute, presets[0].at)
        assertEquals(1_360 * minute, presets[4].at)
        assertEquals(presets[2].at, SchedulePresets.inHours(now, 1))
    }

    @Test
    fun `how long until it goes reads in days, hours and minutes`() {
        assertEquals("1 min", SchedulePresets.untilLabel(10_000))
        assertEquals("45 min", SchedulePresets.untilLabel(45 * minute))
        assertEquals("2 h", SchedulePresets.untilLabel(120 * minute))
        assertEquals("2 h 5 min", SchedulePresets.untilLabel(125 * minute))
        assertEquals("1 d 3 h", SchedulePresets.untilLabel(27 * 60 * minute))
    }
}
