package pt.aguiarvieira.xmuks.core.designsystem.util

import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Room-list timestamps: the time today, the weekday within the last week, day and month this year,
 * a short date otherwise — all in the user's locale and 12/24 h preference.
 */
object ListTimestamps {
    fun format(
        timestamp: Long,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
        is24Hour: Boolean = true,
    ): String {
        if (timestamp <= 0) return ""
        val then = Instant.ofEpochMilli(timestamp).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(then.toLocalDate(), today)
        val pattern =
            when {
                days <= 0L -> timePattern(is24Hour)
                days < WEEK_DAYS -> WEEKDAY
                then.year == today.year -> dayMonthPattern(locale)
                else -> null
            }
        return then.format(formatter(pattern, locale))
    }

    /**
     * Every shape [format] can take, at its widest: a two-digit hour, each weekday, day 28 of each
     * month, a date from another year. The widest of them is a slot every row's timestamp fits in.
     */
    fun samples(
        locale: Locale = Locale.getDefault(),
        is24Hour: Boolean = true,
    ): List<String> {
        val year = LocalDate.now().year
        val evening = LocalDateTime.of(year, 1, SAMPLE_DAY, SAMPLE_HOUR, SAMPLE_MINUTE)
        val morning = evening.minusHours(HALF_DAY)
        return buildList {
            val time = formatter(timePattern(is24Hour), locale)
            add(evening.format(time))
            add(morning.format(time))
            val weekday = formatter(WEEKDAY, locale)
            repeat(WEEK_DAYS.toInt()) { add(evening.plusDays(it.toLong()).format(weekday)) }
            val dayMonth = formatter(dayMonthPattern(locale), locale)
            for (month in 1..MONTHS) add(evening.withMonth(month).format(dayMonth))
            add(evening.withYear(year - 1).withMonth(MONTHS).format(formatter(null, locale)))
        }
    }

    private fun timePattern(is24Hour: Boolean) = if (is24Hour) "HH:mm" else "h:mm a"

    private fun dayMonthPattern(locale: Locale) = DateFormat.getBestDateTimePattern(locale, "dMMM")

    /** Formatters are immutable and costly to build; a list redraw must not build one per row. */
    private val formatters = ConcurrentHashMap<Pair<String?, Locale>, DateTimeFormatter>()

    private fun formatter(
        pattern: String?,
        locale: Locale,
    ) = formatters.getOrPut(pattern to locale) {
        pattern?.let { DateTimeFormatter.ofPattern(it, locale) }
            ?: DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale)
    }

    private const val WEEK_DAYS = 7L
    private const val WEEKDAY = "EEE"
    private const val MONTHS = 12
    private const val SAMPLE_DAY = 28
    private const val SAMPLE_HOUR = 22
    private const val SAMPLE_MINUTE = 48
    private const val HALF_DAY = 12L
}
