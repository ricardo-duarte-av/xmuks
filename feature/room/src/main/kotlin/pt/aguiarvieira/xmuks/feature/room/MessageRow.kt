package pt.aguiarvieira.xmuks.feature.room

import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import pt.aguiarvieira.xmuks.core.data.timeline.Change
import pt.aguiarvieira.xmuks.core.data.timeline.Media
import pt.aguiarvieira.xmuks.core.data.timeline.MessageContent
import pt.aguiarvieira.xmuks.core.data.timeline.Reaction
import pt.aguiarvieira.xmuks.core.data.timeline.ReplyKind
import pt.aguiarvieira.xmuks.core.data.timeline.ReplyPreview
import pt.aguiarvieira.xmuks.core.data.timeline.SendState
import pt.aguiarvieira.xmuks.core.data.timeline.SenderLabel
import pt.aguiarvieira.xmuks.core.data.timeline.TextKind
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineItem
import pt.aguiarvieira.xmuks.core.designsystem.component.RoomAvatar
import pt.aguiarvieira.xmuks.core.designsystem.component.SharedKeys
import pt.aguiarvieira.xmuks.core.designsystem.component.ViewerMedia
import pt.aguiarvieira.xmuks.core.designsystem.component.sharedElement
import pt.aguiarvieira.xmuks.core.designsystem.theme.senderColor
import pt.aguiarvieira.xmuks.core.designsystem.util.Blurhash
import pt.aguiarvieira.xmuks.core.richtext.HtmlContent
import pt.aguiarvieira.xmuks.core.richtext.HtmlSnippet
import pt.aguiarvieira.xmuks.core.richtext.LastLine
import pt.aguiarvieira.xmuks.core.richtext.LocalMessageHold
import pt.aguiarvieira.xmuks.core.richtext.LocalPillColors
import pt.aguiarvieira.xmuks.core.richtext.PillColors
import pt.aguiarvieira.xmuks.core.richtext.PlainContent
import java.text.DateFormat
import java.util.Date

@Composable
fun MessageRow(
    message: TimelineItem.Message,
    resolver: MediaResolver,
    actions: TimelineActions,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
) {
    if (message.isEmote) {
        EmoteRow(message, resolver, actions, modifier, highlighted)
        return
    }
    if (compactInThread(message, actions, modifier.highlight(highlighted))) return
    val mine = message.fromMe
    // Others' groups open with a header (avatar + name); their bubbles then start at the left
    // margin, using the width an avatar gutter would waste on every message.
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                // Halfway into the gap before the next bubble: clear of this one's edge and of that one's.
                .highlight(highlighted, below = MESSAGE_GAP / 2)
                .padding(horizontal = EDGE, vertical = 0.dp)
                .padding(top = if (message.firstInGroup) GROUP_GAP else MESSAGE_GAP),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (!mine && message.firstInGroup) Header(message, resolver, actions)
        // Ours carry no header, except to say which per-message profile they went out as.
        if (mine && message.firstInGroup && message.label.profileName != null) OwnProfileHeader(message, resolver)
        val open = {
            media: Media,
            kind: ViewerMedia.Kind,
            ->
            actions.openMedia(viewerMedia(message, media, kind, resolver))
        }
        CompositionLocalProvider(LocalMessageHold provides { actions.onMessageMenu(message) }) {
            ThreadDecorations(message, actions) {
                // Sent messages only: one still in our outbox has nothing to answer yet.
                val swipeReply = actions.onSwipeReply?.takeIf { message.localId == null }
                SwipeToReply(enabled = swipeReply != null, onReply = { swipeReply?.invoke(message) }) {
                    BubbleRow(message, resolver, actions, open)
                }
            }
        }
        if (message.reactions.isNotEmpty()) {
            Reactions(
                message.reactions,
                resolver,
                Modifier.maxWidthFraction(BUBBLE_FRACTION).padding(top = 4.dp),
                onToggle = { actions.onReaction(message, it) },
                onHold = { actions.showReactions(message.eventId, it) },
            )
        }
    }
}

@Composable
private fun BubbleContent(
    message: TimelineItem.Message,
    resolver: MediaResolver,
    color: Color,
    open: (Media, ViewerMedia.Kind) -> Unit,
    actions: TimelineActions,
) {
    Column(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = BUBBLE_PADDING_V),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        message.reply?.let { reply -> Reply(reply, color, onClick = { actions.jumpTo(reply.eventId) }) }
        // Text-like content shares its last line with the time when there's room; media (which
        // never reports a last line) keeps the time below.
        val lastLine = remember(message.content) { LastLine() }
        ContentWithFooter(lastLine, footer = { Footer(message, color.copy(alpha = FOOTER_ALPHA)) }) {
            Content(message, resolver, color, open, actions, lastLine)
        }
        message.linkPreviews.forEach { LinkPreviewCard(it, resolver, color, message.eventId) }
    }
}

/**
 * The bubble (or bare content) with its read receipts: they share its row, level with its bottom
 * edge — at the far right for others' messages, just left of the bubble for ours.
 */
@Composable
private fun BubbleRow(
    message: TimelineItem.Message,
    resolver: MediaResolver,
    actions: TimelineActions,
    open: (Media, ViewerMedia.Kind) -> Unit,
) {
    val mine = message.fromMe
    val receipts = message.readBy
    // Ours that didn't go out: tap to resend or discard.
    val stuck =
        message.localId != null && (message.sendState == SendState.Failed || message.sendState == SendState.Unknown)
    BubbleWithReceipts(
        mine = mine,
        fraction = BUBBLE_FRACTION,
        modifier =
            Modifier.fillMaxWidth().combinedClickable(
                interactionSource = null,
                indication = null,
                onClick = { if (stuck) actions.onUnsent(message) },
                onLongClick = { actions.onMessageMenu(message) },
            ),
        // Always there, even with no receipts: the last to leave still animates out.
        receipts = {
            val gap = if (mine) Modifier.padding(end = RECEIPT_GAP) else Modifier.padding(start = RECEIPT_GAP)
            ReadReceipts(receipts, resolver, actions.openUser, gap)
        },
    ) {
        WithButtons(message, resolver, actions) {
            Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                if (message.content.isBare()) {
                    message.reply?.let { reply -> BareReply(reply) { actions.jumpTo(reply.eventId) } }
                    Content(message, resolver, MaterialTheme.colorScheme.onSurface, open, actions)
                    Footer(
                        message,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        Modifier.padding(horizontal = 4.dp).wallpaperPill(),
                    )
                } else {
                    Bubble(message) { color -> BubbleContent(message, resolver, color, open, actions) }
                }
            }
        }
    }
}

/**
 * What a sticker or big emoji answers: with no bubble to sit in, the quote gets a tonal card of
 * its own, the colour of others' bubbles, just above.
 */
@Composable
private fun BareReply(
    reply: ReplyPreview,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(BARE_REPLY_RADIUS),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.padding(bottom = 4.dp),
    ) {
        Box(Modifier.padding(4.dp)) { Reply(reply, MaterialTheme.colorScheme.onSurface, onClick) }
    }
}

/** Big emoji and stickers stand on their own, without a bubble. */
private fun MessageContent.isBare() = (this is MessageContent.Text && bigEmoji) || this is MessageContent.Sticker

@Composable
private fun Bubble(
    message: TimelineItem.Message,
    content: @Composable (Color) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val mine = message.fromMe
    val big = BUBBLE_RADIUS
    val small = GROUPED_RADIUS
    // Corners on the sender's side tighten where the group continues, so a run reads as one unit.
    val shape =
        if (mine) {
            RoundedCornerShape(
                big,
                if (message.firstInGroup) big else small,
                if (message.lastInGroup) big else small,
                big
            )
        } else {
            RoundedCornerShape(
                if (message.firstInGroup) big else small,
                big,
                big,
                if (message.lastInGroup) big else small
            )
        }
    // Mentions of us stand out in the theme's own hue (tertiary would swap it, amber to lime), with a pulse.
    val mention = message.mentionsMe
    val container =
        when {
            mine -> colors.primaryContainer
            mention -> colors.secondaryContainer
            else -> colors.surfaceContainerHigh
        }
    val onContainer =
        when {
            mine -> colors.onPrimaryContainer
            mention -> colors.onSecondaryContainer
            else -> colors.onSurface
        }
    // Mention pills: tertiary on ours; on everyone else's a primary tint over whatever is beneath
    // (the bubble, or a quote inside it), so it stands apart from any neutral or mention bubble in
    // either theme, where a neutral one tone up was barely visible in the dark.
    val pills =
        if (mine) {
            PillColors(colors.tertiaryContainer, colors.onTertiaryContainer)
        } else {
            PillColors(colors.primary.copy(alpha = PILL_TINT), colors.primary)
        }
    Surface(
        shape = shape,
        color = container,
        modifier = if (mention) Modifier.mentionPulse(shape) else Modifier,
    ) { CompositionLocalProvider(LocalPillColors provides pills) { content(onContainer) } }
}

@Composable
private fun Content(
    message: TimelineItem.Message,
    resolver: MediaResolver,
    color: Color,
    onOpen: (Media, ViewerMedia.Kind) -> Unit,
    actions: TimelineActions,
    lastLine: LastLine? = null,
) {
    val style = MaterialTheme.typography.bodyLarge
    when (val c = message.content) {
        is MessageContent.Text -> {
            TextContent(c, color, resolver, lastLine) { mxc, alt ->
                resolver.image(mxc, alt, message.senderName)?.let(actions.openMedia)
            }
        }

        is MessageContent.Image -> {
            MediaImage(
                c.media,
                resolver,
                c.caption,
                c.html,
                color,
                message.eventId,
                ViewerMedia.Kind.Image,
                message.uploadProgress,
            ) {
                onOpen(c.media, ViewerMedia.Kind.Image)
            }
        }

        is MessageContent.Sticker -> {
            AsyncImage(
                model = resolver.file(c.media),
                contentDescription = c.body.ifBlank { stringResource(R.string.sticker) },
                modifier = Modifier.size(STICKER_SIZE).tapOrHold { onOpen(c.media, ViewerMedia.Kind.Image) },
            )
        }

        is MessageContent.Video -> {
            VideoContent(message, c, resolver, color, actions, onOpen)
        }

        is MessageContent.Audio -> {
            PlayableAudio(message, c, color, resolver, actions)
        }

        is MessageContent.Gallery -> {
            GalleryContent(message, c, resolver, color, actions, lastLine)
        }

        is MessageContent.File, is MessageContent.Location, is MessageContent.Poll -> {
            CardContent(message, c, color, actions, resolver, onOpen)
        }

        MessageContent.Redacted -> {
            Quiet(stringResource(R.string.redacted), color, lastLine)
        }

        is MessageContent.Undecryptable -> {
            Quiet(stringResource(R.string.undecryptable), color, lastLine)
        }

        is MessageContent.Unsupported -> {
            c.body?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = color, style = style, onTextLayout = { layout -> lastLine?.update(layout) })
            } ?: Quiet(stringResource(R.string.unsupported, c.type), color, lastLine)
        }
    }
}

/** Content drawn as a card in the bubble: a file, a place, a poll. */
@Composable
private fun CardContent(
    message: TimelineItem.Message,
    c: MessageContent,
    color: Color,
    actions: TimelineActions,
    resolver: MediaResolver,
    onOpen: (Media, ViewerMedia.Kind) -> Unit,
) {
    when (c) {
        is MessageContent.File -> {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (c.media.isPdf && message.uploadProgress == null) {
                    // A PDF opens in the viewer (where it can be saved too).
                    PdfCard(c, color, resolver) { onOpen(c.media, ViewerMedia.Kind.Pdf) }
                } else {
                    Box(contentAlignment = Alignment.Center) {
                        FileCard(
                            R.drawable.ic_file,
                            c.name,
                            c.media.size,
                            color,
                            Modifier.tapOrHold(enabled = message.uploadProgress == null) { actions.saveMedia(c.media) },
                        )
                        message.uploadProgress?.let { UploadProgress(it) }
                    }
                }
                c.caption?.let { Caption(it, c.html, color, resolver) }
            }
        }

        is MessageContent.Location -> {
            LocationCard(c, color)
        }

        is MessageContent.Poll -> {
            PollCard(c, color, { picks -> actions.onVote(message, picks) })
        }

        else -> {}
    }
}

@Composable
private fun TextContent(
    c: MessageContent.Text,
    color: Color,
    resolver: MediaResolver,
    lastLine: LastLine? = null,
    onOpenImage: (mxc: String, alt: String) -> Unit,
) {
    val style = if (c.bigEmoji) MaterialTheme.typography.displaySmall else MaterialTheme.typography.bodyLarge
    val tint = if (c.kind == TextKind.Notice) color.copy(alpha = NOTICE_ALPHA) else color
    val html = c.html
    if (html != null) {
        HtmlContent(
            html,
            tint,
            style,
            { resolver.media(it, false) },
            lastLine = lastLine,
            preserveWhitespace = c.plainText,
            onOpenImage = onOpenImage,
        )
    } else {
        PlainContent(c.body, tint, style, lastLine = lastLine)
    }
}

/** A video: plays in place when it can (not while it uploads); fullscreen is the viewer. */
@Composable
private fun VideoContent(
    message: TimelineItem.Message,
    c: MessageContent.Video,
    resolver: MediaResolver,
    color: Color,
    actions: TimelineActions,
    onOpen: (Media, ViewerMedia.Kind) -> Unit,
) {
    val player = actions.player
    val url = resolver.file(c.media)
    val inline =
        if (player != null && url != null && message.uploadProgress == null) {
            InlineVideo(player, message.eventId) {
                player.pause(message.eventId)
                // Fullscreen carries on from where it is here.
                val startMs = player.position(message.eventId)
                val media = viewerMedia(message, c.media, ViewerMedia.Kind.Video, resolver)
                actions.openMedia(media.copy(startMs = startMs))
            }
        } else {
            null
        }
    MediaImage(
        c.media,
        resolver,
        c.caption,
        c.html,
        color,
        message.eventId,
        ViewerMedia.Kind.Video,
        message.uploadProgress,
        inline,
    ) {
        if (inline != null &&
            url != null
        ) {
            inline.player.toggle(message.eventId, url)
        } else {
            onOpen(c.media, ViewerMedia.Kind.Video)
        }
    }
}

@Composable
private fun MediaImage(
    media: Media,
    resolver: MediaResolver,
    caption: String?,
    /** The caption's HTML, when the sender formatted it. */
    captionHtml: String?,
    color: Color,
    eventId: String,
    kind: ViewerMedia.Kind,
    /** Still uploading: how far along. */
    uploadProgress: Float?,
    /** A video that plays in place (its controls go over the thumbnail). */
    inline: InlineVideo? = null,
    onClick: () -> Unit,
) {
    val ratio = media.aspectRatio() ?: DEFAULT_RATIO
    val placeholder = remember(media.blurhash) { media.blurhash?.let { Blurhash.decode(it)?.asImageBitmap() } }
    val display = LocalMediaDisplay.current
    val reveal = rememberReveal(eventId, media, uploadProgress != null)
    val revealed = reveal.revealed
    val animate = reveal.animate
    val source = if (revealed) timelineSource(media, kind, resolver, animate) else null
    val click = reveal.onTap ?: onClick
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier =
                Modifier
                    .sharedElement(SharedKeys.media(eventId))
                    .widthIn(max = display.maxWidth)
                    .heightIn(max = display.maxHeight)
                    .aspectRatio(ratio.coerceIn(MIN_RATIO, MAX_RATIO))
                    .clip(RoundedCornerShape(12.dp))
                    .tapOrHold(enabled = uploadProgress == null, onClick = click),
            contentAlignment = Alignment.Center,
        ) {
            if (placeholder != null) {
                Image(placeholder, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else if (!revealed) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest))
            }
            if (source != null) {
                val loader = resolver.images
                if (loader != null) {
                    AsyncImage(source, caption, loader, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    AsyncImage(source, caption, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            when {
                !revealed && media.spoiler -> SpoilerBadge(media.spoilerReason)
                !revealed -> TapToShow()
                media.animated && !animate -> GifBadge()
                uploadProgress != null -> UploadProgress(uploadProgress)
                inline != null -> InlineVideoLayer(inline)
                kind == ViewerMedia.Kind.Video -> PlayBadge()
            }
        }
        caption?.let { Caption(it, captionHtml, color, resolver) }
    }
}

internal fun Media.aspectRatio(): Float? {
    val w = width?.takeIf { it > 0 } ?: return null
    val h = height?.takeIf { it > 0 } ?: return null
    return w.toFloat() / h
}

@Composable
internal fun FileCard(
    icon: Int,
    name: String,
    size: Long?,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(painterResource(icon), null, tint = color)
        Column {
            Text(
                name,
                color = color,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            size?.let {
                Text(
                    Formatter.formatShortFileSize(context, it),
                    color = color.copy(alpha = FOOTER_ALPHA),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

@Composable
private fun Quiet(
    text: String,
    color: Color,
    lastLine: LastLine? = null,
) = Text(
    text,
    color = color.copy(alpha = NOTICE_ALPHA),
    style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
    onTextLayout = { lastLine?.update(it) },
)

@Composable
internal fun Reply(
    reply: ReplyPreview,
    color: Color,
    onClick: () -> Unit = {},
) {
    Row(
        modifier =
            Modifier
                .height(IntrinsicSize.Min)
                .clip(RoundedCornerShape(8.dp))
                .tapOrHold(onClick = onClick)
                .background(color.copy(alpha = REPLY_BG_ALPHA)),
    ) {
        val sender = reply.sender
        val bar = sender?.let { senderColor(it.profileId ?: it.senderId) } ?: color.copy(alpha = NOTICE_ALPHA)
        Box(Modifier.width(3.dp).fillMaxHeight().background(bar))
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            if (sender == null) {
                Quiet(stringResource(R.string.reply_unavailable), color)
            } else {
                SenderName(sender, MaterialTheme.typography.labelMedium)
                val html = reply.html
                val kind = reply.kind
                if (kind != null) {
                    // Not a message: what it was ("Joined", "Reacted with 👍").
                    Quiet(replyKindLabel(kind), color)
                } else if (html != null) {
                    HtmlSnippet(html, color, MaterialTheme.typography.bodyMedium, maxLines = REPLY_LINES)
                } else {
                    Text(
                        reply.text.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = color,
                        maxLines = REPLY_LINES,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private const val REPLY_LINES = 2

/** Screen edge to bubble, both sides. */
private val EDGE = 12.dp
private val RECEIPT_GAP = 6.dp
private val GROUP_GAP = 8.dp
private val MESSAGE_GAP = 4.dp
private val BUBBLE_PADDING_V = 6.dp
private val BARE_REPLY_RADIUS = 12.dp

/** Bubbles leave the far side free, so whose message it is stays obvious. */
private const val BUBBLE_FRACTION = 0.86f

private val BUBBLE_RADIUS = 20.dp
private val GROUPED_RADIUS = 6.dp
private val STICKER_SIZE = 140.dp
private const val DEFAULT_RATIO = 4f / 3f
private const val MIN_RATIO = 0.5f
private const val MAX_RATIO = 3f
private const val FOOTER_ALPHA = 0.7f
private const val NOTICE_ALPHA = 0.75f
private const val REPLY_BG_ALPHA = 0.08f

/** Others' mention pills: primary over the bubble, a touch stronger than M3's dragged state layer (16%). */
private const val PILL_TINT = 0.2f
