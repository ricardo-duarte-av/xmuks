package pt.aguiarvieira.xmuks.feature.room

import android.widget.Toast
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import pt.aguiarvieira.xmuks.core.data.scheduled.Scheduling
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

/**
 * A send button's hold: holding it asks when to send instead ([ScheduleDialog]); a tap still sends
 * now. Give the button [interactionSource], wrap its onClick in [click] and add [modifier] (the
 * hold for accessibility services).
 */
@Stable
class SendHold internal constructor(
    val interactionSource: MutableInteractionSource,
    private val onHold: () -> Unit,
    private val holdLabel: String,
) {
    internal var held = false

    /** [onClick], except for the release that ends a hold. */
    fun click(onClick: () -> Unit): () -> Unit =
        {
            if (held) held = false else onClick()
        }

    /** Holding, for TalkBack and switch access too. */
    val modifier: Modifier
        get() =
            Modifier.semantics {
                onLongClick(holdLabel) {
                    onHold()
                    true
                }
            }
}

/**
 * Holding the send button in [content] schedules what it would send: a small dialog asks when,
 * then [onSchedule] gets that time. Cancelling the dialog just closes it; nothing is lost.
 * [availability] says whether this account can schedule: if it can't, holding says why.
 */
@Composable
fun ScheduleSend(
    onSchedule: (sendAt: Long) -> Unit,
    availability: Scheduling,
    /** Why it can't be scheduled right now (an edit, say), if it can't: holding says so. */
    refusal: Int? = null,
    content: @Composable (SendHold) -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val timeout = LocalViewConfiguration.current.longPressTimeoutMillis
    var asking by rememberSaveable { mutableStateOf(false) }
    val why =
        refusal ?: when (availability) {
            Scheduling.NoGomuks -> R.string.schedule_no_gomuks
            Scheduling.NoServer -> R.string.schedule_no_server
            else -> null
        }
    val currentWhy by rememberUpdatedState(why)
    val holdLabel = stringResource(R.string.schedule_hold)
    val source = remember { MutableInteractionSource() }
    val hold =
        remember(source, holdLabel) {
            SendHold(source, {
                val reason = currentWhy
                if (reason != null) Toast.makeText(context, reason, Toast.LENGTH_LONG).show() else asking = true
            }, holdLabel)
        }
    LaunchedEffect(hold) {
        source.interactions.collectLatest { interaction ->
            if (interaction is PressInteraction.Press) {
                hold.held = false
                // Cancelled by the release (or the finger sliding off) before then.
                delay(timeout)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                hold.held = true
                val reason = currentWhy
                if (reason != null) Toast.makeText(context, reason, Toast.LENGTH_LONG).show() else asking = true
            }
        }
    }
    content(hold)
    if (asking) {
        ScheduleDialog(
            onSchedule = { at ->
                asking = false
                onSchedule(at)
            },
            onDismiss = { asking = false },
        )
    }
}

/**
 * When to send: a few quick choices, or any date and time. [initial] is where it starts (a
 * scheduled message being moved), else an hour from now.
 */
@Composable
fun ScheduleDialog(
    onSchedule: (sendAt: Long) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initial: Long? = null,
    /** "Move" for a scheduled message, else "Send". */
    reschedule: Boolean = false,
) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val opened = remember { System.currentTimeMillis() }
    var at by rememberSaveable { mutableLongStateOf(initial ?: SchedulePresets.inHours(opened, 1)) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val future = at > now + SchedulePresets.MIN_AHEAD_MS
    val presets = remember(opened) { SchedulePresets.of(opened, zone) }
    val chosen = Instant.ofEpochMilli(at).atZone(zone)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        icon = { Icon(painterResource(R.drawable.ic_clock), null) },
        title = { Text(stringResource(if (reschedule) R.string.schedule_move_title else R.string.schedule_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = at == preset.at,
                            onClick = { at = preset.at },
                            label = { Text(presetLabel(preset)) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickingDate = true }) {
                        Icon(painterResource(R.drawable.ic_calendar), null, Modifier.size(18.dp))
                        Text(
                            chosen.format(DateTimeFormatter.ofPattern("EEE, d MMM")),
                            Modifier.padding(start = 8.dp),
                        )
                    }
                    OutlinedButton(onClick = { pickingTime = true }) {
                        Icon(painterResource(R.drawable.ic_clock), null, Modifier.size(18.dp))
                        Text(
                            chosen.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)),
                            Modifier.padding(start = 8.dp),
                        )
                    }
                }
                Text(
                    if (future) {
                        stringResource(R.string.schedule_sends_in, SchedulePresets.untilLabel(at - now))
                    } else {
                        stringResource(R.string.schedule_past)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (future) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            // A time that has passed: dimmed, and tapping says why.
            TextButton(
                onClick = {
                    if (at > System.currentTimeMillis() + SchedulePresets.MIN_AHEAD_MS) {
                        onSchedule(at)
                    } else {
                        Toast.makeText(context, R.string.schedule_past, Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.alpha(if (future) 1f else DISABLED_ALPHA),
            ) { Text(stringResource(if (reschedule) R.string.schedule_move else R.string.send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickingDate) {
        DatePickDialog(chosen, onPick = { date ->
            pickingDate = false
            at = chosen.with(date).toInstant().toEpochMilli()
        }, onDismiss = { pickingDate = false })
    }
    if (pickingTime) {
        TimePickDialog(chosen, onPick = { time ->
            pickingTime = false
            at =
                chosen
                    .with(time)
                    .truncatedTo(ChronoUnit.MINUTES)
                    .toInstant()
                    .toEpochMilli()
        }, onDismiss = { pickingTime = false })
    }
}

@Composable
private fun DatePickDialog(
    chosen: ZonedDateTime,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = remember { LocalDate.now(chosen.zone) }
    // The picker works in UTC midnights.
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis =
                chosen
                    .toLocalDate()
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
                    .toEpochMilli(),
            selectableDates =
                remember(today) {
                    object : SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                            !Instant
                                .ofEpochMilli(utcTimeMillis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                                .isBefore(today)

                        override fun isSelectableYear(year: Int): Boolean = year >= today.year
                    }
                },
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let {
                    onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                } ?: onDismiss()
            }) { Text(stringResource(R.string.schedule_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) { DatePicker(state) }
}

@Composable
private fun TimePickDialog(
    chosen: ZonedDateTime,
    onPick: (LocalTime) -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberTimePickerState(initialHour = chosen.hour, initialMinute = chosen.minute)
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.schedule_pick_time)) },
        confirmButton = {
            TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)) }) {
                Text(stringResource(R.string.schedule_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) { TimePicker(state) }
}

@Composable
private fun presetLabel(preset: SchedulePresets.Preset): String {
    val time = Instant.ofEpochMilli(preset.at).atZone(ZoneId.systemDefault()).toLocalTime()
    val clock = time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    return when (preset.kind) {
        SchedulePresets.Kind.InHour -> stringResource(R.string.schedule_in_hour)
        SchedulePresets.Kind.InThreeHours -> stringResource(R.string.schedule_in_three_hours)
        SchedulePresets.Kind.Tonight -> stringResource(R.string.schedule_tonight, clock)
        SchedulePresets.Kind.TomorrowMorning -> stringResource(R.string.schedule_tomorrow, clock)
    }
}

/** The quick choices, and how far off a time is, in words. */
internal object SchedulePresets {
    /** Closer than this and it might as well be sent now (and may be past by the time it's on the server). */
    const val MIN_AHEAD_MS = 30_000L
    private const val LATER_HOURS = 3L
    private const val TONIGHT_HOUR = 20
    private const val MORNING_HOUR = 9
    private const val MINUTE_MS = 60_000L
    private const val HOUR_MINUTES = 60L
    private const val DAY_MINUTES = 24 * HOUR_MINUTES

    enum class Kind { InHour, InThreeHours, Tonight, TomorrowMorning }

    data class Preset(
        val kind: Kind,
        val at: Long,
    )

    /** [hours] from [now], on the minute. */
    fun inHours(
        now: Long,
        hours: Long,
    ): Long = (now / MINUTE_MS) * MINUTE_MS + hours * HOUR_MINUTES * MINUTE_MS

    fun of(
        now: Long,
        zone: ZoneId,
    ): List<Preset> {
        val here = Instant.ofEpochMilli(now).atZone(zone)
        val tonight = here.toLocalDate().atTime(TONIGHT_HOUR, 0).atZone(zone)
        val morning =
            here
                .toLocalDate()
                .plusDays(1)
                .atTime(MORNING_HOUR, 0)
                .atZone(zone)
        return listOfNotNull(
            Preset(Kind.InHour, inHours(now, 1)),
            Preset(Kind.InThreeHours, inHours(now, LATER_HOURS)),
            // Only while there's an evening left to schedule into.
            Preset(Kind.Tonight, tonight.toInstant().toEpochMilli()).takeIf { here.isBefore(tonight.minusHours(1)) },
            Preset(Kind.TomorrowMorning, morning.toInstant().toEpochMilli()),
        )
    }

    /** "2 d 3 h", "4 h 5 min", "12 min": how long until it goes. */
    fun untilLabel(ms: Long): String {
        val minutes = ((ms + MINUTE_MS - 1) / MINUTE_MS).coerceAtLeast(1)
        val days = minutes / DAY_MINUTES
        val hours = (minutes % DAY_MINUTES) / HOUR_MINUTES
        val mins = minutes % HOUR_MINUTES
        return when {
            days > 0 -> if (hours > 0) "$days d $hours h" else "$days d"
            hours > 0 -> if (mins > 0) "$hours h $mins min" else "$hours h"
            else -> "$mins min"
        }
    }
}
