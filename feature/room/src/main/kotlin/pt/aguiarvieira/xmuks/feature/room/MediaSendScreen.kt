package pt.aguiarvieira.xmuks.feature.room

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import pt.aguiarvieira.xmuks.core.data.media.ImageSize
import pt.aguiarvieira.xmuks.core.data.media.MediaKind
import pt.aguiarvieira.xmuks.core.data.rooms.MentionTarget
import pt.aguiarvieira.xmuks.core.data.scheduled.Scheduling
import pt.aguiarvieira.xmuks.core.data.timeline.Limit
import pt.aguiarvieira.xmuks.core.data.timeline.MediaIssue
import pt.aguiarvieira.xmuks.core.designsystem.theme.XmuksTheme

/**
 * Before an attachment goes: what it is, for images the size to send it at (each with what it
 * would weigh), and a caption. Sending hands it to the uploads and closes this.
 */
@Composable
internal fun MediaSendScreen(
    draft: MediaDraft,
    onChoose: (ImageSize) -> Unit,
    onSend: (caption: String, spoiler: Boolean, mentionRoom: Boolean) -> Unit,
    onDismiss: () -> Unit,
    /** The bridged network's name, for what it would make of the file. */
    network: String? = null,
    /** Send tapped for a file the network won't take. */
    onLimit: (Limit) -> Unit = {},
    /** Completing @people and #rooms in the caption, as in the composer; null for none. */
    mentions: CaptionMentions? = null,
    /** Holding send schedules it (MSC4140). */
    schedule: ScheduleUi = ScheduleUi(),
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // Dark whatever the app's theme: media reads best on black, and the controls must too.
        XmuksTheme(
            darkTheme = true
        ) { MediaSendContent(draft, onChoose, onSend, onDismiss, network, onLimit, mentions, schedule) }
    }
}

@Composable
private fun MediaSendContent(
    draft: MediaDraft,
    onChoose: (ImageSize) -> Unit,
    onSend: (caption: String, spoiler: Boolean, mentionRoom: Boolean) -> Unit,
    onDismiss: () -> Unit,
    network: String?,
    onLimit: (Limit) -> Unit,
    mentions: CaptionMentions?,
    schedule: ScheduleUi,
) {
    val caption = rememberTextFieldState(draft.replacing?.caption.orEmpty())
    val scope = rememberCoroutineScope()
    // Once per caption box: a new one would fetch the members again.
    val completing = remember(caption) { mentions?.start?.invoke(caption, scope) }
    val pinging = remember(caption) { mentions?.ping?.invoke(caption, scope) }
    val ping by (pinging?.state ?: NO_PING).collectAsStateWithLifecycle()
    val hints by (completing?.suggestions ?: NO_HINTS).collectAsStateWithLifecycle()
    val emojiHints by (completing?.emoji ?: NO_EMOJI).collectAsStateWithLifecycle()
    var spoiler by rememberSaveable { mutableStateOf(draft.replacing?.spoiler == true) }
    Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.cancel), tint = Color.White)
                }
                Text(
                    if (draft.replacing !=
                        null
                    ) {
                        stringResource(R.string.replacing_file, draft.file.name)
                    } else {
                        draft.file.name
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { Preview(draft) }
            if (draft.options.size > 1) SizeChoice(draft, onChoose)
            // Pictures and videos only: MSC4193 hides those, and a file or audio shows nothing to hide.
            if (draft.file.kind == MediaKind.Image || draft.file.kind == MediaKind.Video) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .toggleable(spoiler, role = Role.Checkbox, onValueChange = { spoiler = it })
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = spoiler, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                    Text(stringResource(R.string.send_as_spoiler), color = Color.White)
                }
            }
            NetworkNotes(draft, caption.text.length, network)
            draft.error?.let {
                Text(
                    stringResource(R.string.attach_failed, it),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            if (completing != null && mentions != null) {
                MentionHints(
                    MentionHintsUi(hints, mentions.avatar, completing::pick, emojiHints, completing::pickEmoji)
                )
            }
            if (pinging != null) RoomPingChip(RoomPingUi(ping, pinging::toggle), Modifier.padding(horizontal = 12.dp))
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    state = caption,
                    placeholder = { Text(stringResource(R.string.caption_hint)) },
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f),
                )
                MediaSendButton(draft, schedule.availability, onLimit) { at ->
                    val text = caption.text.toString()
                    val ping = pinging?.take(text) == true
                    if (at == null) onSend(text, spoiler, ping) else schedule.onScheduleMedia(text, spoiler, ping, at)
                }
            }
        }
    }
}

/** Send: a tap sends now ([send] with null), holding asks when. A file the network won't take says why. */
@Composable
private fun MediaSendButton(
    draft: MediaDraft,
    availability: Scheduling,
    onLimit: (Limit) -> Unit,
    send: (sendAt: Long?) -> Unit,
) {
    val blocked = draft.blocked?.let(Limit::Media)
    ScheduleSend(
        onSchedule = { at -> if (blocked != null) onLimit(blocked) else send(at) },
        availability = availability,
        // A new file for one of ours is an edit.
        refusal = if (draft.replacing != null) R.string.schedule_no_edit else null,
    ) { hold ->
        FilledIconButton(
            onClick = hold.click { if (blocked != null) onLimit(blocked) else send(null) },
            enabled = !draft.sending,
            modifier = Modifier.size(56.dp).limited(blocked).then(hold.modifier),
            interactionSource = hold.interactionSource,
        ) {
            if (draft.sending) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Icon(painterResource(R.drawable.ic_send), stringResource(R.string.send))
            }
        }
    }
}

/** What the bridged network would make of the file and its caption ([captionLength] long), if anything. */
@Composable
private fun NetworkNotes(
    draft: MediaDraft,
    captionLength: Int,
    network: String?,
) {
    val context = LocalContext.current
    val caption =
        when {
            captionLength == 0 -> null
            draft.captionDropped -> MediaIssue.CaptionDropped
            draft.maxCaption != null && captionLength > draft.maxCaption -> MediaIssue.CaptionTooLong(draft.maxCaption)
            else -> null
        }
    val issues = draft.issues + listOfNotNull(caption)
    if (issues.isEmpty()) return
    Column(Modifier.padding(horizontal = 16.dp)) {
        issues.forEach { issue -> NetworkNote(mediaText(context, issue, network), issue) }
    }
}

@Composable
private fun NetworkNote(
    text: String,
    issue: MediaIssue,
) {
    Text(
        text,
        color =
            when {
                issue.blocks -> MaterialTheme.colorScheme.error
                issue == MediaIssue.Converted -> Color.White.copy(alpha = 0.7f)
                else -> MaterialTheme.colorScheme.tertiary
            },
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = 2.dp),
    )
}

@Composable
private fun Preview(draft: MediaDraft) {
    val preview = draft.preview
    if (preview != null) {
        Box(contentAlignment = Alignment.Center) {
            AsyncImage(preview, draft.file.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            if (draft.file.kind == MediaKind.Video) {
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.5f)) {
                    Icon(
                        painterResource(R.drawable.ic_play),
                        null,
                        tint = Color.White,
                        modifier = Modifier.padding(16.dp).size(36.dp)
                    )
                }
            }
        }
    } else {
        val context = LocalContext.current
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val icon = if (draft.file.kind == MediaKind.Audio) R.drawable.ic_audio else R.drawable.ic_file
            Box(
                Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(icon),
                    null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(48.dp)
                )
            }
            Text(draft.file.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
            if (draft.file.size >=
                0
            ) {
                Text(
                    Formatter.formatShortFileSize(context, draft.file.size),
                    color = Color.White.copy(alpha = 0.7f)
                )
            }
        }
    }
}

/** Original and the smaller sizes, each with its pixels and (once worked out) its weight. */
@Composable
private fun SizeChoice(
    draft: MediaDraft,
    onChoose: (ImageSize) -> Unit,
) {
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            draft.options.forEach { option ->
                val name = stringResource(sizeName(option.size))
                val weight = option.bytes?.let { Formatter.formatShortFileSize(context, it) } ?: "…"
                FilterChip(
                    selected = draft.chosen == option.size,
                    onClick = { onChoose(option.size) },
                    label = { Text("$name · ${option.width}×${option.height} · $weight") },
                )
            }
        }
        if (draft.chosen == ImageSize.Original) {
            Text(
                stringResource(R.string.size_original_note),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f),
            )
        }
    }
}

private fun sizeName(size: ImageSize) =
    when (size) {
        ImageSize.Original -> R.string.size_original
        ImageSize.Large -> R.string.size_large
        ImageSize.Medium -> R.string.size_medium
        ImageSize.Small -> R.string.size_small
    }

/** Mentions in a caption: how to start completing them in a box, and the people's avatars. */
class CaptionMentions(
    val start: (TextFieldState, CoroutineScope) -> ComposerMentions,
    val avatar: (String?) -> String?,
    /** The @room switch for a box, as the composer's; null where there's none. */
    val ping: ((TextFieldState, CoroutineScope) -> RoomPing)? = null,
)

private val NO_HINTS = MutableStateFlow(emptyList<MentionTarget>())
private val NO_EMOJI = MutableStateFlow(emptyList<EmojiHint>())
private val NO_PING = MutableStateFlow<RoomPingState?>(null)
