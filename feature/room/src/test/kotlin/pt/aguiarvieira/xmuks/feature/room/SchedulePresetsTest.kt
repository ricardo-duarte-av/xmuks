package pt.aguiarvieira.xmuks.feature.room

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SchedulePresetsTest {
    private val zone = ZoneId.of("Europe/Lisbon")

    private fun at(text: String) =
        LocalDateTime
            .parse(text)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    @Test
    fun `in the afternoon there are four choices, tonight and tomorrow morning on the hour`() {
        val presets = SchedulePresets.of(at("2026-12-29T15:42:10"), zone)
        assertEquals(
            listOf(
                SchedulePresets.Kind.InHour,
                SchedulePresets.Kind.InThreeHours,
                SchedulePresets.Kind.Tonight,
                SchedulePresets.Kind.TomorrowMorning,
            ),
            presets.map { it.kind },
        )
        assertEquals(at("2026-12-29T16:42:00"), presets[0].at)
        assertEquals(at("2026-12-29T20:00:00"), presets[2].at)
        assertEquals(at("2026-12-30T09:00:00"), presets[3].at)
    }

    @Test
    fun `late in the evening tonight is no longer offered`() {
        val presets = SchedulePresets.of(at("2026-12-29T19:30:00"), zone)
        assertEquals(false, presets.any { it.kind == SchedulePresets.Kind.Tonight })
    }

    @Test
    fun `how long until it goes reads in days, hours and minutes`() {
        assertEquals("1 min", SchedulePresets.untilLabel(10_000))
        assertEquals("45 min", SchedulePresets.untilLabel(45 * 60_000L))
        assertEquals("2 h", SchedulePresets.untilLabel(120 * 60_000L))
        assertEquals("2 h 5 min", SchedulePresets.untilLabel(125 * 60_000L))
        assertEquals("1 d 3 h", SchedulePresets.untilLabel(27 * 60 * 60_000L))
    }
}
