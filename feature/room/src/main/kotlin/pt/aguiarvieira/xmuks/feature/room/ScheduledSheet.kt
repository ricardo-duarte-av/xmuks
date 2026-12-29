package pt.aguiarvieira.xmuks.feature.room

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import pt.aguiarvieira.xmuks.core.data.scheduled.PendingSchedule
import pt.aguiarvieira.xmuks.core.data.scheduled.RoomSchedule
import pt.aguiarvieira.xmuks.core.data.scheduled.ScheduledMessage
import pt.aguiarvieira.xmuks.core.data.scheduled.Scheduling
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCard
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCards
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Under the header while messages are scheduled here: how many, opening the list. */
@Composable
internal fun ScheduledBar(
    count: Int,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ScreenCard(modifier.padding(horizontal = ScreenCards.Gap).padding(bottom = ScreenCards.Gap)) {
        Row(
            Modifier.fillMaxWidth().tapOrHold(onClick = onOpen).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_clock),
                null,
                Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                pluralStringResource(R.plurals.scheduled_count, count, count),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** The room's scheduled messages, soonest first: each can go now, move, or be cancelled. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduledSheet(
    schedule: RoomSchedule,
    actions: ScheduleActions,
    onDismiss: () -> Unit,
) {
    val refresh by rememberUpdatedState(actions::refresh)
    LaunchedEffect(Unit) { refresh() }
    var moving by remember { mutableStateOf<ScheduledMessage?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding()) {
            Text(
                stringResource(R.string.scheduled_messages),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            val scheduled = schedule.scheduled
            when {
                scheduled == null && schedule.pending.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                schedule.count == 0 -> {
                    Text(
                        stringResource(R.string.scheduled_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                    )
                }

                else -> {
                    LazyColumn {
                        items(schedule.pending, key = { "p:${it.localId}" }) { pending ->
                            PendingRow(pending, actions)
                        }
                        items(scheduled.orEmpty(), key = { "s:${it.delayId}" }) { message ->
                            ScheduledRow(message, actions, onMove = { moving = message })
                        }
                    }
                }
            }
        }
    }
    moving?.let { message ->
        ScheduleDialog(
            onSchedule = { at ->
                moving = null
                actions.move(message.delayId, at)
            },
            onDismiss = { moving = null },
            initial = message.sendAt,
            reschedule = true,
        )
    }
}

@Composable
private fun ScheduledRow(
    message: ScheduledMessage,
    actions: ScheduleActions,
    onMove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        supportingContent = { Text(whenLine(message.sendAt, inThread(message.content))) },
        leadingContent = { Icon(painterResource(R.drawable.ic_clock), null) },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ic_more), stringResource(R.string.scheduled_options))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.scheduled_send_now)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_send), null) },
                        onClick = {
                            menu = false
                            actions.sendNow(message.delayId)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.scheduled_move)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_calendar), null) },
                        onClick = {
                            menu = false
                            onMove()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.scheduled_cancel)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_delete), null) },
                        onClick = {
                            menu = false
                            actions.cancel(message.delayId)
                        },
                    )
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(scheduledSummary(message.content, message.sticker), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** One still on this phone: on its way to gomuks, or refused (then retry or discard). */
@Composable
private fun PendingRow(
    pending: PendingSchedule,
    actions: ScheduleActions,
) {
    val base = pending.params["base_content"] as? JsonObject
    val text = (pending.params["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val content = if (text.isNotEmpty()) JsonObject(base.orEmpty() + ("body" to JsonPrimitive(text))) else base
    ListItem(
        supportingContent = {
            Column {
                Text(whenLine(pending.sendAt, inThread = false))
                Text(
                    pending.error?.let { stringResource(R.string.scheduled_failed, it) }
                        ?: stringResource(R.string.scheduled_scheduling),
                    color =
                        if (pending.error != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        leadingContent = {
            Icon(painterResource(if (pending.error != null) R.drawable.ic_error else R.drawable.ic_clock), null)
        },
        trailingContent =
            if (pending.error != null) {
                {
                    Row {
                        IconButton(onClick = { actions.retry(pending.localId) }) {
                            Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.scheduled_retry))
                        }
                        IconButton(onClick = { actions.discard(pending.localId) }) {
                            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.scheduled_discard))
                        }
                    }
                }
            } else {
                null
            },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) {
        Text(
            scheduledSummary(content ?: JsonObject(mapOf("body" to JsonPrimitive(text))), sticker = false),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** "Tue 30 Dec 2026, 14:35 · in 2 h 5 min", and whether it goes into a thread. */
@Composable
private fun whenLine(
    sendAt: Long,
    inThread: Boolean,
): String {
    val at =
        Instant
            .ofEpochMilli(sendAt)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
    val left = sendAt - System.currentTimeMillis()
    val timing =
        if (left > 0) {
            stringResource(R.string.scheduled_at_in, at, SchedulePresets.untilLabel(left))
        } else {
            stringResource(R.string.scheduled_at_due, at)
        }
    return if (inThread) stringResource(R.string.scheduled_in_thread, timing) else timing
}

private fun inThread(content: JsonObject?): Boolean =
    ((content?.get("m.relates_to") as? JsonObject)?.get("rel_type") as? JsonPrimitive)?.contentOrNull == "m.thread"

/** What a scheduled message is, in a line: its text, or what kind of file and its caption. */
@Composable
internal fun scheduledSummary(
    content: JsonObject?,
    sticker: Boolean,
): String {
    if (content == null) return stringResource(R.string.scheduled_unreadable)

    fun str(key: String) = (content[key] as? JsonPrimitive)?.contentOrNull
    val body = str("body").orEmpty()
    val filename = str("filename")
    // A file's body is its caption only when there's a filename beside it.
    val caption = body.takeIf { filename != null && it != filename && it.isNotBlank() }
    return when {
        sticker || str("msgtype") == "m.sticker" -> {
            body.ifBlank { stringResource(R.string.scheduled_sticker) }
        }

        else -> {
            when (str("msgtype")) {
                "m.image" -> caption ?: stringResource(R.string.summary_image)
                "m.video" -> caption ?: stringResource(R.string.summary_video)
                "m.audio" -> caption ?: stringResource(R.string.summary_audio)
                "m.file" -> caption ?: filename ?: body
                "m.emote" -> "* $body"
                else -> body
            }
        }
    }
}

/**
 * The room menu's way to the list; none for a null [scheduling] (a preview). Without scheduling
 * here, it stays, dimmed, and says why.
 */
@Composable
internal fun ScheduledMenuItem(
    scheduling: Scheduling?,
    onShow: () -> Unit,
) {
    if (scheduling == null) return
    val context = LocalContext.current
    val why =
        when (scheduling) {
            Scheduling.NoGomuks -> R.string.schedule_no_gomuks
            Scheduling.NoServer -> R.string.schedule_no_server
            else -> null
        }
    DropdownMenuItem(
        text = { Text(stringResource(R.string.scheduled_messages)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_clock), null) },
        modifier = Modifier.alpha(if (why == null) 1f else DISABLED_ALPHA),
        onClick = { if (why == null) onShow() else Toast.makeText(context, why, Toast.LENGTH_LONG).show() },
    )
}

/** The list, while it's open (never in a preview). */
@Composable
internal fun ScheduledSheetHost(
    overlays: OverlayState,
    schedule: ScheduleUi,
) {
    val actions = schedule.actions ?: return
    if (overlays.scheduledShown) ScheduledSheet(schedule.schedule, actions) { overlays.scheduledShown = false }
}
