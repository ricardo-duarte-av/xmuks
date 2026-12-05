package pt.aguiarvieira.xmuks.feature.roomlist

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pt.aguiarvieira.xmuks.core.data.rooms.CallBadge
import pt.aguiarvieira.xmuks.core.data.rooms.Preview
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import pt.aguiarvieira.xmuks.core.data.rooms.Unread
import pt.aguiarvieira.xmuks.core.designsystem.component.NetworkBadge
import pt.aguiarvieira.xmuks.core.designsystem.component.RoomAvatar
import pt.aguiarvieira.xmuks.core.designsystem.component.SharedKeys
import pt.aguiarvieira.xmuks.core.designsystem.component.UnreadBadge
import pt.aguiarvieira.xmuks.core.designsystem.component.UnreadLevel
import pt.aguiarvieira.xmuks.core.designsystem.component.sharedElement
import pt.aguiarvieira.xmuks.core.designsystem.util.ListTimestamps
import pt.aguiarvieira.xmuks.core.richtext.rememberHtmlSnippet
import pt.aguiarvieira.xmuks.core.richtext.rememberPills
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

@Composable
fun RoomListItem(
    room: RoomSummary,
    now: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    is24Hour: Boolean = true,
    sharedScope: String = SharedScopes.CHATS,
    /** A long press: the room's menu. */
    onLongClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val display = LocalRoomListDisplay.current
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 16.dp, vertical = display.verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            RoomAvatar(
                name = room.name,
                id = room.roomId,
                avatarUrl = room.avatarUrl,
                size = display.avatar,
                modifier = Modifier.sharedElement(SharedKeys.avatar(room.roomId, sharedScope)),
            )
            // A call going on: a badge top right, where it can't be mistaken for the bridge's.
            room.call?.let { call ->
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = BADGE_OFFSET, y = -BADGE_OFFSET)
                        .size(display.avatar * BADGE_FRACTION)
                        .background(colors.primary, CircleShape)
                        .border(2.dp, colors.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(if (call == CallBadge.Video) R.drawable.ic_videocam else R.drawable.ic_call),
                        contentDescription = stringResource(R.string.call_in_progress),
                        tint = colors.onPrimary,
                        modifier = Modifier.fillMaxSize().padding(3.dp),
                    )
                }
            }
            // Bridged elsewhere: that network's logo, bottom right.
            room.bridgeProtocol?.let { protocol ->
                NetworkBadge(
                    protocol,
                    room.bridgeAvatarUrl,
                    size = display.avatar * BADGE_FRACTION,
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = BADGE_OFFSET, y = BADGE_OFFSET)
                            .sharedElement(SharedKeys.bridge(room.roomId, sharedScope)),
                )
            }
        }
        val time = ListTimestamps.format(room.timestamp, now, is24Hour = is24Hour)
        if (display.threeLines) {
            ThreeLines(room, time, sharedScope, Modifier.weight(1f))
        } else {
            TwoLines(room, time, is24Hour, sharedScope, Modifier.weight(1f))
        }
    }
}

/** The name with the time, the marks beside it; a one-line preview with the badge. */
@Composable
private fun TwoLines(
    room: RoomSummary,
    time: String,
    is24Hour: Boolean,
    sharedScope: String,
    modifier: Modifier = Modifier,
) {
    val unread = room.unread.any
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RoomName(room, sharedScope, Modifier.weight(1f))
            Marks(room)
            // As wide as the widest time or date can be, so the marks beside it stay in one column.
            val style = MaterialTheme.typography.labelMedium
            Text(
                text = time,
                style = style,
                color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier.widthIn(min = rememberTimestampSlot(is24Hour, style)),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PreviewText(room, lines = 1, MaterialTheme.typography.bodyMedium, Modifier.weight(1f))
            Badges(room)
        }
    }
}

/**
 * The name above a two-line preview; on the right, the time level with the name, the badge level with the
 * preview's first line and the marks with its second, each edge-aligned so the marks keep one column.
 */
@Composable
private fun ThreeLines(
    room: RoomSummary,
    time: String,
    sharedScope: String,
    modifier: Modifier = Modifier,
) {
    val unread = room.unread.any
    Row(modifier = modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            RoomName(room, sharedScope, Modifier.fillMaxWidth())
            // A shade tighter than body text, so three lines stay close to two in height.
            val body = MaterialTheme.typography.bodyMedium
            PreviewText(room, lines = 2, body.copy(lineHeight = PREVIEW_LINE_HEIGHT), Modifier.fillMaxWidth())
        }
        Column(
            modifier = Modifier.fillMaxHeight(),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = time,
                style = MaterialTheme.typography.labelMedium,
                color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Badges(room)
            }
            // Holds its line even empty, so the badge stays on the middle one.
            Box(Modifier.heightIn(min = markSize()), contentAlignment = Alignment.CenterEnd) { Marks(room) }
        }
    }
}

@Composable
private fun RoomName(
    room: RoomSummary,
    sharedScope: String,
    modifier: Modifier = Modifier,
) {
    Text(
        // A replaced room keeps its place, marked as a grave: talk has moved on.
        text = if (room.replaced) "$TOMBSTONE ${room.name}" else room.name,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = if (room.unread.any) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.sharedElement(SharedKeys.title(room.roomId, sharedScope)),
    )
}

/** The last message; with [lines] > 1 it always takes them all, so every row is the same height. */
@Composable
private fun PreviewText(
    room: RoomSummary,
    lines: Int,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val display = LocalRoomListDisplay.current
    val line = if (display.showPreview) previewLine(room) else AnnotatedString("")
    // Mentions in the preview are drawn as the timeline draws them.
    val pills = rememberPills(line)
    Text(
        text = line,
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        minLines = lines,
        maxLines = lines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { pills.layout = it },
        modifier = modifier.then(pills.modifier),
    )
}

/** A call going on, then the unread badge. */
@Composable
private fun Badges(room: RoomSummary) {
    val display = LocalRoomListDisplay.current
    room.call?.let { CallPulse(it) }
    val (level, count) = room.unread.level(display.unreadCount)
    UnreadBadge(level, count, mentionAt = display.mentionAt)
}

/** Pinned and muted, the pin first: the bell, when there is one, keeps the edge. */
@Composable
private fun Marks(room: RoomSummary) {
    val pin = LocalRoomListDisplay.current.pinOf(room)
    // Nothing at all when there's no mark: an empty slot would still take its share of the row's spacing.
    if (pin == null && !room.muted) return
    val size = markSize()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MARK_GAP)) {
        pin?.let { PinMark(it, size) }
        if (room.muted) MutedMark(size)
    }
}

/** As tall as the timestamp's text, so a row is no taller for its marks. */
@Composable
private fun markSize(): Dp =
    with(LocalDensity.current) {
        MaterialTheme.typography.labelMedium.fontSize
            .toDp()
    }

/** The widest [ListTimestamps] text in [style] (bold, as unread rows draw it), worked out once per look. */
@Composable
private fun rememberTimestampSlot(
    is24Hour: Boolean,
    style: TextStyle,
): Dp {
    val density = LocalDensity.current
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val key = SlotKey(locale, is24Hour, style, density.density, density.fontScale)
    return remember(key) {
        slots.getOrPut(key) {
            val bold = style.copy(fontWeight = FontWeight.Bold)
            val widest =
                ListTimestamps.samples(locale, is24Hour).maxOfOrNull {
                    measurer.measure(it, bold, maxLines = 1, softWrap = false).size.width
                } ?: 0
            with(density) { widest.toDp() }
        }
    }
}

private data class SlotKey(
    val locale: Locale,
    val is24Hour: Boolean,
    val style: TextStyle,
    val density: Float,
    val fontScale: Float,
)

/** Shared by every row: each one entering the list would otherwise measure some twenty strings. */
private val slots = ConcurrentHashMap<SlotKey, Dp>()

private val PREVIEW_LINE_HEIGHT = 18.sp
private val MARK_GAP = 4.dp

/** A call going on: its icon, breathing, beside the unread badge (the preview stays the room's last message). */
@Composable
private fun CallPulse(call: CallBadge) {
    val pulse = rememberInfiniteTransition(label = "call")
    val beat by pulse.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(PULSE_MS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "beat",
    )
    Icon(
        painterResource(if (call == CallBadge.Video) R.drawable.ic_videocam else R.drawable.ic_call),
        contentDescription = stringResource(R.string.call_in_progress),
        tint = MaterialTheme.colorScheme.primary,
        modifier =
            Modifier.size(18.dp).graphicsLayer {
                val scale = PULSE_MIN_SCALE + (1f - PULSE_MIN_SCALE) * beat
                scaleX = scale
                scaleY = scale
                alpha = PULSE_MIN_ALPHA + (1f - PULSE_MIN_ALPHA) * beat
            },
    )
}

/** Held on top (a favourite) or at the bottom (low priority) by the list's pin settings. */
@Composable
private fun PinMark(
    pin: Pin,
    size: Dp,
) {
    Icon(
        painterResource(R.drawable.ic_pin),
        contentDescription =
            stringResource(if (pin == Pin.Top) R.string.room_pinned_top else R.string.room_pinned_bottom),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(size),
    )
}

/** The room doesn't notify for every message (mentions and keywords only, or nothing). */
@Composable
private fun MutedMark(size: Dp) {
    Icon(
        painterResource(R.drawable.ic_notifications_off),
        contentDescription = stringResource(R.string.room_muted),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(size),
    )
}

private const val PULSE_MS = 900
private const val PULSE_MIN_SCALE = 0.8f
private const val PULSE_MIN_ALPHA = 0.45f

@Composable
private fun previewLine(room: RoomSummary): AnnotatedString {
    val body =
        when (val p = room.preview) {
            is Preview.Text -> p.html?.let { rememberHtmlSnippet(it) } ?: AnnotatedString(p.text)
            Preview.Sticker -> AnnotatedString(stringResource(R.string.preview_sticker))
            Preview.Encrypted -> AnnotatedString(stringResource(R.string.preview_encrypted))
            Preview.None -> return AnnotatedString("")
        }
    val sender =
        when {
            room.previewFromMe -> stringResource(R.string.preview_you)

            room.isDirect -> null

            // in a DM the other person is implied
            else -> room.previewSender
        }
    if (sender == null) return body
    // The body keeps its styling: the string only places it beside the sender, drawn in the accent.
    val (before, after) = stringResource(R.string.preview_sender, sender, BODY_MARK).split(BODY_MARK, limit = 2)
    val accent = MaterialTheme.colorScheme.primary
    return if (sender in before) {
        senderColored(before, sender, accent) + body + AnnotatedString(after)
    } else {
        AnnotatedString(before) + body + senderColored(after, sender, accent)
    }
}

/** [text] with [sender] in it drawn in [color]; a translation may put the name after the body. */
private fun senderColored(
    text: String,
    sender: String,
    color: Color,
): AnnotatedString {
    val at = text.indexOf(sender)
    if (at < 0) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        addStyle(SpanStyle(color = color), at, at + sender.length)
    }
}

private const val BODY_MARK = "\u0000"

/**
 * One rule for rooms, spaces and tabs: anything needing attention shows a number (red when it
 * includes a mention); quiet unread shows a dot. With [showCount] the number is always the unread
 * messages: a mention only turns the badge red, it doesn't swap the count for its own.
 */
fun Unread.level(showCount: Boolean = false): Pair<UnreadLevel, Int> {
    val attention = maxOf(notifications, highlights)
    val count = if (showCount) maxOf(messages, attention) else attention
    return when {
        highlights > 0 -> UnreadLevel.Mention to count
        count > 0 -> UnreadLevel.Count to count
        any -> UnreadLevel.Dot to 0
        else -> UnreadLevel.None to 0
    }
}

/** Where a room or space was opened from; see [SharedKeys]. */
object SharedScopes {
    const val CHATS = "chats"
    const val DMS = "dms"
    const val SPACES = "spaces"

    fun space(spaceId: String) = "space:$spaceId"
}

/** The network badge: this share of the avatar, peeking out past its corner. */
private const val BADGE_FRACTION = 0.42f
private val BADGE_OFFSET = 3.dp

/** Before a replaced room's name. */
private const val TOMBSTONE = "\uD83E\uDEA6"
