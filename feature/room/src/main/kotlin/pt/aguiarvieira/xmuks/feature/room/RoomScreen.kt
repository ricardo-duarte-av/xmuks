package pt.aguiarvieira.xmuks.feature.room

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.data.calls.RoomCall
import pt.aguiarvieira.xmuks.core.data.commands.BotCommand
import pt.aguiarvieira.xmuks.core.data.emoji.ImagePack
import pt.aguiarvieira.xmuks.core.data.emoji.PackImage
import pt.aguiarvieira.xmuks.core.data.links.LinkResolver
import pt.aguiarvieira.xmuks.core.data.media.ImageSize
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.roominfo.RoomPermissions
import pt.aguiarvieira.xmuks.core.data.roominfo.SendBlock
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import pt.aguiarvieira.xmuks.core.data.scheduled.Scheduling
import pt.aguiarvieira.xmuks.core.data.timeline.BridgeInfo
import pt.aguiarvieira.xmuks.core.data.timeline.Limit
import pt.aguiarvieira.xmuks.core.data.timeline.Media
import pt.aguiarvieira.xmuks.core.data.timeline.MessageContent
import pt.aguiarvieira.xmuks.core.data.timeline.RoomFeatures
import pt.aguiarvieira.xmuks.core.data.timeline.RoomWidget
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineItem
import pt.aguiarvieira.xmuks.core.data.timeline.Typist
import pt.aguiarvieira.xmuks.core.data.timeline.softFailed
import pt.aguiarvieira.xmuks.core.designsystem.component.HeaderTitle
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenBody
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCards
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenHeader
import pt.aguiarvieira.xmuks.core.designsystem.component.ViewerMedia
import pt.aguiarvieira.xmuks.core.richtext.CodeTheme
import pt.aguiarvieira.xmuks.core.richtext.LocalMxcLinks
import pt.aguiarvieira.xmuks.core.richtext.LocalRichTextOptions
import pt.aguiarvieira.xmuks.core.richtext.RichTextOptions
import pt.aguiarvieira.xmuks.core.richtext.SafeUriHandler

@Composable
fun RoomRoute(
    roomId: String,
    sharedScope: String,
    onBack: () -> Unit,
    onOpenMedia: (ViewerMedia) -> Unit,
    onOpenUser: (userId: String) -> Unit,
    modifier: Modifier = Modifier,
    /** An event to show once the room is open (a link to a message). */
    jumpTo: String? = null,
    onOpenLink: (uri: String) -> Unit = {},
    onOpenRoomInfo: () -> Unit = {},
    onSearch: () -> Unit = {},
    /** Past mentions of us in this room. */
    onMentions: () -> Unit = {},
    /** Starts (or joins) the room's call; null where calls aren't offered. */
    onCall: ((video: Boolean) -> Unit)? = null,
    /** Files to send with a caption each (the share screen, for this room). */
    onSendFiles: (List<String>) -> Unit = {},
    /** One of the room's threads, shown in place of its main timeline. */
    threadRoot: String? = null,
    /** Opens a thread, from its root. */
    onOpenThread: (rootId: String) -> Unit = {},
    /** A message (by its event ID), to forward to another room as it is. */
    onForward: (eventId: String) -> Unit = {},
    /** Only looking (from the room list): read-only, and nothing is marked read. */
    preview: Boolean = false,
    /** From a preview: the room (or thread) opened for real. */
    onOpenFully: () -> Unit = {},
    viewModel: RoomViewModel =
        hiltViewModel<RoomViewModel, RoomViewModel.Factory>(
            key = roomId + threadRoot.orEmpty() + if (preview) ":preview" else "",
        ) {
            it.create(roomId, threadRoot, preview)
        },
) {
    val room by viewModel.room.collectAsStateWithLifecycle()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val typing by viewModel.typing.collectAsStateWithLifecycle()
    val loadingOlder by viewModel.loadingOlder.collectAsStateWithLifecycle()
    val hasMoreBefore by viewModel.hasMoreBefore.collectAsStateWithLifecycle()
    val linkPreviews by viewModel.linkPreviews.previews.collectAsStateWithLifecycle()
    val roomPing by viewModel.roomPing.state.collectAsStateWithLifecycle()
    val bridge by viewModel.bridge.collectAsStateWithLifecycle()
    val account by viewModel.account.collectAsStateWithLifecycle()
    val features by viewModel.features.collectAsStateWithLifecycle()
    val limited by viewModel.limited.value.collectAsStateWithLifecycle()
    val call by viewModel.call.collectAsStateWithLifecycle()
    val canCall by viewModel.canCall.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val sendBlock by viewModel.sendBlock.collectAsStateWithLifecycle()
    // Kept, so the timeline's actions (keyed on it) aren't rebuilt on every recomposition.
    val openRoom =
        remember(onOpenLink) { { id: String, via: List<String> -> onOpenLink(LinkResolver.roomUri(id, via = via)) } }
    val newestEvent by viewModel.newestEvent.collectAsStateWithLifecycle()
    val mentionHints by viewModel.mentions.suggestions.collectAsStateWithLifecycle()
    val emojiHints by viewModel.mentions.emoji.collectAsStateWithLifecycle()
    val loadedEvents by viewModel.loadedEvents.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val unread by viewModel.unread.collectAsStateWithLifecycle()
    val context by viewModel.context.collectAsStateWithLifecycle()
    val mode by viewModel.modes.current.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val reactions by viewModel.reactions.shown.collectAsStateWithLifecycle()
    val source by viewModel.source.shown.collectAsStateWithLifecycle()
    val commands by viewModel.commands.collectAsStateWithLifecycle()
    val packs by viewModel.emoji.packs.collectAsStateWithLifecycle()
    val recent by viewModel.emoji.recent.collectAsStateWithLifecycle()
    val personas by viewModel.personas.personas.collectAsStateWithLifecycle()
    val mediaDraft by viewModel.attach.draft.collectAsStateWithLifecycle()
    val gifChoice by viewModel.attach.gifChoice.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val wallpaper by viewModel.wallpaper.collectAsStateWithLifecycle()
    val pins by viewModel.pins.pins.collectAsStateWithLifecycle()
    val pinnedItems by viewModel.pins.items.collectAsStateWithLifecycle()
    val pinBarShown by viewModel.pins.barShown.collectAsStateWithLifecycle()
    val threads by viewModel.threads.state.collectAsStateWithLifecycle()
    val widgets by viewModel.widgets.collectAsStateWithLifecycle()
    val refusal by viewModel.refusal.value.collectAsStateWithLifecycle()
    val schedule by viewModel.scheduled.schedule.collectAsStateWithLifecycle()
    val scheduling by viewModel.scheduled.availability.collectAsStateWithLifecycle()
    val scheduleProblem by viewModel.scheduled.problem.value
        .collectAsStateWithLifecycle()
    val buttonPresses by viewModel.buttons.presses.collectAsStateWithLifecycle()
    val resolver =
        remember(viewModel) { MediaResolver(viewModel.media::avatar, viewModel.media::media, viewModel.mediaImages) }
    val androidContext = LocalContext.current
    val uriHandler = remember(androidContext, onOpenLink) { SafeUriHandler(androidContext, onOpenLink) }
    val focus by viewModel.jump.focus.collectAsStateWithLifecycle()
    LaunchedEffect(jumpTo) { jumpTo?.let(viewModel.jump::reach) }
    if (gifChoice != null) {
        GifChoiceDialog(
            onGif = { viewModel.attach.sendGif(asSticker = false) },
            onSticker = { viewModel.attach.sendGif(asSticker = true) },
            onDismiss = viewModel.attach::dismissGif,
        )
    }
    LaunchedEffect(refusal) {
        refusal?.let {
            Toast.makeText(androidContext, it, Toast.LENGTH_LONG).show()
            viewModel.refusal.shown()
        }
    }
    LaunchedEffect(scheduleProblem) {
        scheduleProblem?.let {
            Toast.makeText(androidContext, it, Toast.LENGTH_LONG).show()
            viewModel.scheduled.problem.shown()
        }
    }
    LaunchedEffect(limited) {
        limited?.let {
            Toast.makeText(androidContext, limitText(androidContext, it, bridge?.protocol), Toast.LENGTH_LONG).show()
            viewModel.limited.shown()
        }
    }
    LifecycleResumeEffect(viewModel) {
        viewModel.onScreen(true)
        onPauseOrDispose { viewModel.onScreen(false) }
    }
    val dark = MaterialTheme.colorScheme.surface.luminance() < HALF
    val codeThemeName = CodeTheme.name(prefs.get(Prefs.codeBlockTheme), dark)
    val codeTheme by produceState<CodeTheme?>(null, codeThemeName) {
        value = viewModel.codeThemes.css(codeThemeName)?.let(CodeTheme::parse)
    }
    val saveMedia = rememberMediaSaver()
    val mxcLinks = rememberMxcLinks(resolver, onOpenMedia, saveMedia)
    val translations = rememberTranslations(auto = prefs.get(Prefs.autoTranslate))
    CompositionLocalProvider(
        LocalUriHandler provides uriHandler,
        LocalMxcLinks provides mxcLinks,
        LocalRichTextOptions provides
            RichTextOptions(
                inlineImages = prefs.get(Prefs.showInlineImages),
                codeTheme = codeTheme,
            ),
        LocalMediaDisplay provides MediaDisplay.of(prefs),
    ) {
        RoomScreen(
            roomId = roomId,
            sharedScope = sharedScope,
            room = room,
            timeline =
                TimelineState(items, loadingOlder, hasMoreBefore, loadedEvents, unread, newestEvent, refreshing),
            bridge = bridge,
            account = account,
            context = context,
            typing = typing,
            resolver = resolver,
            onBack = onBack,
            onLoadOlder = viewModel::loadOlder,
            onOpenMedia = onOpenMedia,
            onOpenUser = onOpenUser,
            onOpenRoom = openRoom,
            onOpenRoomInfo = onOpenRoomInfo,
            onSearch = onSearch,
            onMentions = onMentions,
            // Bridged rooms (DM or group) get no calls: the bridges don't carry Matrix calls.
            onCall =
                onCall.takeIf { threadRoot == null && bridge == null }?.let { start ->
                    { video: Boolean ->
                        if (preview) {
                            // Joining writes our call membership into the room: not from a preview.
                            viewModel.limited.show(Limit.Preview)
                        } else if (canCall) {
                            start(video)
                        } else {
                            Toast.makeText(androidContext, R.string.call_not_allowed, Toast.LENGTH_LONG).show()
                        }
                    }
                },
            callAllowed = canCall && !preview,
            call = call,
            callNotifyRoom = prefs.get(Prefs.callNotifyRoom),
            onCallNotifyRoom = viewModel.setCallNotifyRoom,
            player = viewModel.player,
            translations = translations,
            wallpaper = wallpaper,
            onSaveMedia = saveMedia,
            onShareMessage = rememberMessageSharer(),
            onForwardMessage = onForward.takeUnless { preview },
            onOpenThread = if (threadRoot == null) onOpenThread else null,
            inThread = threadRoot != null,
            pins =
                PinsUi(
                    pins,
                    pinnedItems,
                    { id -> if (preview) viewModel.limited.show(Limit.Preview) else viewModel.pins.toggle(id) },
                    viewModel.pins::load,
                    pinBarShown,
                    viewModel.pins::closeBar,
                ),
            threads = ThreadsUi(threads, viewModel.threads::load, viewModel.threads::loadMore),
            widgets = widgets,
            onShowContext = viewModel::showContext,
            onLeaveContext = viewModel::leaveContext,
            focusEvent = focus,
            onFocusConsume = viewModel.jump::done,
            composer =
                ComposerActions(
                    draft = viewModel.draft,
                    onSend = viewModel::send,
                    onResend = viewModel::resend,
                    onDiscard = viewModel::discard,
                    mode = mode,
                    onReply = viewModel.modes::reply,
                    onEdit = viewModel.modes::edit,
                    onCancelMode = viewModel.modes::cancel,
                    onMarkRead = viewModel::markRead,
                    history = history,
                    onShowHistory = viewModel::showHistory,
                    onHideHistory = viewModel::hideHistory,
                    reactions = reactions,
                    onShowReactions = viewModel.reactions::show,
                    onHideReactions = viewModel.reactions::hide,
                    source = source,
                    onShowSource = viewModel.source::show,
                    onHideSource = viewModel.source::hide,
                    onDelete = viewModel::delete,
                    commands = commands,
                    emoji =
                        EmojiState(
                            packs = packs,
                            recent = recent,
                            onReact = viewModel.emoji::react,
                            onToggle = viewModel.emoji::toggle,
                            onSticker = viewModel.emoji::sendSticker,
                            onUsed = viewModel.emoji::used,
                            onSubscribe = viewModel.emoji::setSubscribed,
                            skinTone = prefs.get(Prefs.skinTone),
                        ),
                    personas = personas,
                    onChoosePersona = viewModel.personas::choose,
                    // A poll starts in the room, never in a thread.
                    attachments =
                        if (threadRoot ==
                            null
                        ) {
                            SUPPORTED_ATTACHMENTS
                        } else {
                            SUPPORTED_ATTACHMENTS - Attachment.Poll
                        },
                    mediaDraft = mediaDraft,
                    onPickMedia = viewModel.attach::pick,
                    onPickReplacement = viewModel.attach::pickReplacement,
                    onPickMany = { uris -> onSendFiles(uris.map { it.toString() }) },
                    onSendNow = viewModel.attach::sendNow,
                    onChooseSize = viewModel.attach::choose,
                    // Our custom emoji's `:shortcode:`s expanded in the caption, as in a message.
                    onSendMedia = { caption, spoiler, mentionRoom ->
                        viewModel.attach.send(viewModel.emoji.expandShortcodes(caption), spoiler, mentionRoom)
                    },
                    onCancelMedia = viewModel.attach::cancel,
                    onSendVoice = viewModel.attach::sendVoice,
                    onSendLocation = viewModel::sendLocation,
                    polls = viewModel.polls,
                    buttons = ButtonActions(buttonPresses, viewModel.buttons::press),
                    mentions =
                        MentionHintsUi(
                            mentionHints,
                            viewModel.media::avatar,
                            viewModel.mentions::pick,
                            emojiHints,
                            viewModel.mentions::pickEmoji,
                        ),
                    captionMentions = viewModel.mentionsIn,
                    captionPing = viewModel.pingIn,
                    linkPreviews =
                        LinkPreviewsUi(
                            linkPreviews,
                            viewModel.linkPreviews::load,
                            viewModel.linkPreviews::dismiss,
                        ),
                    roomPing = RoomPingUi(roomPing, viewModel.roomPing::toggle),
                    features = features,
                    network = bridge?.protocol,
                    onLimit = viewModel.limited::show,
                    readOnly = preview,
                    sendBlock = sendBlock,
                    permissions = permissions,
                    stickerButton = prefs.get(Prefs.stickerButton),
                    schedule =
                        ScheduleUi(
                            availability = scheduling,
                            onSchedule = viewModel::send,
                            onScheduleMedia = { caption, spoiler, mentionRoom, sendAt ->
                                viewModel.attach.send(
                                    viewModel.emoji.expandShortcodes(caption),
                                    spoiler,
                                    mentionRoom,
                                    sendAt,
                                )
                            },
                            onScheduleVoice = viewModel.attach::sendVoice,
                            schedule = schedule,
                            actions = viewModel.scheduled.takeUnless { preview },
                        ),
                ),
            onOpenFully = onOpenFully.takeIf { preview },
            modifier = modifier,
        )
    }
}

/** The composer's text and what sending, resending and discarding do. */
class ComposerActions(
    val draft: TextFieldState,
    val onSend: () -> Unit,
    val onResend: (localId: String) -> Unit,
    val onDiscard: (localId: String) -> Unit,
    val mode: ComposeMode = ComposeMode.New,
    val onReply: (TimelineItem.Message) -> Unit = {},
    val onEdit: (TimelineItem.Message) -> Unit = {},
    val onCancelMode: () -> Unit = {},
    /** The newest message is on screen: the room can be marked read up to it. */
    val onMarkRead: (eventId: String) -> Unit = {},
    val history: HistoryView? = null,
    val onShowHistory: (TimelineItem.Message) -> Unit = {},
    val onHideHistory: () -> Unit = {},
    /** Who reacted to a message with what, being shown. */
    val reactions: ReactionsView? = null,
    val onShowReactions: (eventId: String, key: String?) -> Unit = { _, _ -> },
    val onHideReactions: () -> Unit = {},
    /** An event's source (its JSON), being shown. */
    val source: SourceView? = null,
    val onShowSource: (eventId: String) -> Unit = {},
    val onHideSource: () -> Unit = {},
    val onDelete: (TimelineItem.Message) -> Unit = {},
    val commands: List<BotCommand> = emptyList(),
    val emoji: EmojiState = EmojiState(),
    val personas: Personas = Personas(),
    val onChoosePersona: (String?) -> Unit = {},
    /** What the + sheet offers, and picking one. */
    val attachments: List<Attachment> = emptyList(),
    val onAttach: (Attachment) -> Unit = {},
    /** A picked attachment waiting on its preview screen. */
    val mediaDraft: MediaDraft? = null,
    val onPickMedia: (android.net.Uri) -> Unit = {},
    /** A new file for one of our messages, to preview and send as its edit. */
    val onPickReplacement: (android.net.Uri, Replacing) -> Unit = { _, _ -> },
    /** Several picked together: on to the share screen, one caption each. */
    val onPickMany: (List<android.net.Uri>) -> Unit = {},
    /** From the keyboard (or pasted, dropped): straight to the timeline, no preview. */
    val onSendNow: (android.net.Uri, fromKeyboard: Boolean) -> Unit = { _, _ -> },
    val onChooseSize: (ImageSize) -> Unit = {},
    val onSendMedia: (caption: String, spoiler: Boolean, mentionRoom: Boolean) -> Unit = { _, _, _ -> },
    val onCancelMedia: () -> Unit = {},
    val onSendVoice: (java.io.File) -> Unit = {},
    val onSendLocation: (PickedLocation) -> Unit = {},
    val polls: PollActions = PollActions(),
    /** Message buttons (MSC4604): our presses on their way, and pressing. */
    val buttons: ButtonActions = ButtonActions(),
    val linkPreviews: LinkPreviewsUi = LinkPreviewsUi(),
    /** The draft says @room: whether that pings everyone. */
    val roomPing: RoomPingUi = RoomPingUi(),
    val mentions: MentionHintsUi = MentionHintsUi(),
    /** Mentions completed in a media caption's box, as in the composer's; null where there are none. */
    val captionMentions: ((TextFieldState, CoroutineScope) -> ComposerMentions)? = null,
    /** The @room switch in a media caption's box, as in the composer's. */
    val captionPing: ((TextFieldState, CoroutineScope) -> RoomPing)? = null,
    /** What the bridged network here can do; null when the room isn't bridged (nothing is limited). */
    val features: RoomFeatures? = null,
    /** The bridged network's name, for saying what it won't do. */
    val network: String? = null,
    /** Something dimmed was tapped: say why. */
    val onLimit: (Limit) -> Unit = {},
    /** A preview: there's no composer, and all that would send is dimmed ([Limit.Preview]). */
    val readOnly: Boolean = false,
    /** Why we can't post here (the room was replaced, or our power level): a bar stands in for the composer. */
    val sendBlock: SendBlock? = null,
    /** What our power level lets us do here: what it doesn't stays, dimmed, and says why. */
    val permissions: RoomPermissions = RoomPermissions.Unknown,
    /** Stickers get a button of their own beside the emoji one (xmuks' setting). */
    val stickerButton: Boolean = false,
    /** Holding send schedules (MSC4140), and what's scheduled here. */
    val schedule: ScheduleUi = ScheduleUi(),
) {
    /** [action], unless this is a preview: then it says why it can't. */
    fun <A, B> unlessReadOnly(action: (A, B) -> Unit): (A, B) -> Unit = unless({ null }, action)

    /** [action], unless this is a preview or [limit] holds it back for its first argument: then it says why. */
    fun <A, B> unless(
        limit: (A) -> Limit?,
        action: (A, B) -> Unit,
    ): (A, B) -> Unit =
        { a, b ->
            val why = if (readOnly) Limit.Preview else limit(a)
            if (why != null) onLimit(why) else action(a, b)
        }

    /** Why a sticker can't go here (a preview, or our power level), if it can't. */
    val stickerLimit: Limit? get() = if (readOnly) Limit.Preview else permissions.sticker

    /** Opens the stickers ([open]), unless they can't go here: then it says why. */
    fun stickersOrSayWhy(open: () -> Unit) {
        val limit = stickerLimit
        if (limit != null) onLimit(limit) else open()
    }

    /** Votes [picks] in [message]'s poll, unless this is a preview or our power level can't: then it says why. */
    fun voteOrSayWhy(
        message: TimelineItem.Message,
        picks: List<String>,
    ) {
        val poll = (message.content as? MessageContent.Poll)?.poll
        unless(
            { _: TimelineItem.Message -> poll?.let { permissions.pollVote(it.stable) } },
            polls.onVote
        )(message, picks)
    }
}

/** What the emoji/sticker pickers show, and what picking does. */
class EmojiState(
    val packs: List<ImagePack> = emptyList(),
    val recent: List<String> = emptyList(),
    val onReact: (TimelineItem.Message, Picked) -> Unit = { _, _ -> },
    val onToggle: (TimelineItem.Message, String) -> Unit = { _, _ -> },
    val onSticker: (PackImage) -> Unit = {},
    val onUsed: (Picked) -> Unit = {},
    val onSubscribe: (ImagePack, Boolean) -> Unit = { _, _ -> },
    /** The tone emoji with skin tones are offered in (xmuks' setting; [EmojiCatalog.withTone]). */
    val skinTone: String? = null,
)

/** The live timeline as the screen needs it; [items] newest first, null until the first page. */
data class TimelineState(
    val items: List<TimelineItem>?,
    val loadingOlder: Boolean = false,
    val hasMoreBefore: Boolean = true,
    /** Raw events loaded, shown or not: moves with every page. */
    val loadedEvents: Int = 0,
    /** Where reading stopped when the room opened, for "New messages" and the jump to it. */
    val unread: UnreadMarker? = null,
    /** The newest event from someone else, shown or not: what reading to the bottom marks read. */
    val newestEvent: String? = null,
    /** Shown from memory while the newest messages are fetched. */
    val refreshing: Boolean = false,
)

/**
 * The room as three cards on a tinted ground: the header, the timeline and (from M5) the composer.
 * Jumping to an event scrolls to it when it's loaded, or opens a window around it
 * (`get_event_context`) with a way back to the live timeline.
 */
@Composable
fun RoomScreen(
    roomId: String,
    sharedScope: String,
    room: RoomSummary?,
    timeline: TimelineState,
    context: ContextView?,
    typing: List<Typist>,
    resolver: MediaResolver,
    onBack: () -> Unit,
    onLoadOlder: () -> Unit,
    onOpenMedia: (ViewerMedia) -> Unit,
    onOpenUser: (userId: String) -> Unit,
    onShowContext: (String) -> Unit,
    onLeaveContext: () -> Unit,
    composer: ComposerActions,
    modifier: Modifier = Modifier,
    /** Another room (a tombstone's successor), joined through [via] if we're not in it. */
    onOpenRoom: (roomId: String, via: List<String>) -> Unit = { _, _ -> },
    onOpenRoomInfo: () -> Unit = {},
    onSearch: () -> Unit = {},
    onMentions: () -> Unit = {},
    /** An event to land on in the live timeline (the room was opened at it); [onFocusConsume] once there. */
    focusEvent: String? = null,
    onFocusConsume: () -> Unit = {},
    onCall: ((video: Boolean) -> Unit)? = null,
    /** The room's call, while there is one. */
    call: RoomCall? = null,
    /** Our power level lets us be in a call (else the call button shows, dimmed, and says why). */
    callAllowed: Boolean = true,
    callNotifyRoom: Boolean = true,
    onCallNotifyRoom: (Boolean) -> Unit = {},
    player: InlinePlayer? = null,
    onSaveMedia: (Media) -> Unit = {},
    /** A message's file or text to another app; null where it isn't offered. */
    onShareMessage: ((TimelineItem.Message) -> Unit)? = null,
    /** Forwarding a message (by its event ID); null where it isn't offered. */
    onForwardMessage: ((String) -> Unit)? = null,
    /** Opening threads; null when this is one. */
    onOpenThread: ((String) -> Unit)? = null,
    /** Shown in a thread: the header says so. */
    inThread: Boolean = false,
    pins: PinsUi = PinsUi(),
    /** The room's threads, listed from the menu (not in a thread). */
    threads: ThreadsUi = ThreadsUi(),
    /** The room's widgets: the menu lists them, and one opens in place of the timeline. */
    widgets: List<RoomWidget> = emptyList(),
    /** What the room is bridged to: the composer and header say so. */
    bridge: BridgeInfo? = null,
    /** The account it's written in as, while there are several: a badge on the room's avatar. */
    account: SendingAccount? = null,
    /** Set in a preview: opening the room for real, from the bar that stands in for the composer. */
    onOpenFully: (() -> Unit)? = null,
    /** Messages translated in place. */
    translations: TranslationsUi = TranslationsUi.None,
    /** The picture behind the messages; null for the plain surface. */
    wallpaper: String? = null,
) {
    val scope = rememberCoroutineScope()
    val overlays = remember { OverlayState() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    // After we send, the timeline follows to our message wherever it was scrolled.
    val followNext = remember { FollowRequest() }
    // The "N new messages" chip, once used, stays gone for this visit (see UnreadJumpState).
    val unreadJump = remember(timeline.unread?.eventId) { UnreadJumpState() }
    val liveList = rememberLazyListState()
    val contextList = remember(context?.eventId) { LazyListState() }
    var highlighted by remember { mutableStateOf<String?>(null) }
    var limitsShown by remember { mutableStateOf(false) }
    val widgetsState = rememberWidgetsState(widgets)
    val shown by rememberUpdatedState(if (context != null) context.items else timeline.items)
    val list by rememberUpdatedState(if (context != null) contextList else liveList)
    val showContext by rememberUpdatedState(onShowContext)
    val currentComposer by rememberUpdatedState(composer)
    val buttonPrompt = remember { ButtonPromptState() }
    val androidContext = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val actions =
        remember(
            onOpenMedia,
            onOpenUser,
            onOpenRoom,
            player,
            onSaveMedia,
            onOpenThread,
            onCall,
            call != null,
            translations
        ) {
            TimelineActions(
                shown = translations.shown,
                autoTranslation = translations.auto,
                onButton = { message, button ->
                    tapButton(
                        ButtonTap(message.untranslated, button),
                        currentComposer,
                        toast = { Toast.makeText(androidContext, it, Toast.LENGTH_LONG).show() },
                        openMatrixLink = uriHandler::openUri,
                        prompt = { buttonPrompt.tap = it },
                    )
                },
                // Read where the buttons are drawn, so they follow presses as they go out.
                buttonPresses = { currentComposer.buttons.presses },
                onSwipeReply = { currentComposer.replyOrSayWhy(it.untranslated) },
                joinCall = onCall,
                callOngoing = call != null,
                saveMedia = onSaveMedia,
                openThread = onOpenThread,
                openMedia = { onOpenMedia(it.inRoom(roomId)) },
                openUser = onOpenUser,
                openRoom = onOpenRoom,
                player = player,
                onUnsent = { overlays.unsent = it },
                onMessageMenu = { overlays.menuFor = it },
                onReaction = composer.unlessReadOnly(composer.emoji.onToggle),
                showReactions = composer.onShowReactions,
                // Read at the tap: the power levels can change while the room is open.
                onVote = { message, picks -> currentComposer.voteOrSayWhy(message, picks) },
                jumpTo = { eventId ->
                    val index = shown?.indexOfEvent(eventId) ?: -1
                    if (index >= 0) {
                        highlighted = eventId
                        scope.launch { list.animateScrollToItem(index, list.focusOffset()) }
                    } else {
                        showContext(eventId)
                    }
                },
            )
        }
    JumpEffects(context, contextList, onLeaveContext) { highlighted = it }
    FocusEffect(focusEvent, { shown }, liveList, onShowContext, onFocusConsume) { highlighted = it }
    LaunchedEffect(highlighted) {
        if (highlighted != null) {
            delay(HIGHLIGHT_MS)
            highlighted = null
        }
    }
    BackHandler(enabled = context != null, onBack = onLeaveContext)
    // A pinned message opened from the list: back goes back to the list (out of the message's
    // context first, if it was shown in one), not to wherever the timeline was.
    BackHandler(enabled = overlays.backToPins && !overlays.pinsShown) {
        overlays.backToPins = false
        if (context != null) onLeaveContext()
        overlays.pinsShown = true
    }
    WidgetsOverlays(widgetsState)
    ButtonDialogs(buttonPrompt, composer.buttons.onPress)
    RoomOverlays(
        overlays,
        composer,
        resolver,
        actions,
        onSaveMedia,
        onOpenThread,
        pins,
        onForwardMessage,
        onShareMessage,
        translations.onToggle,
    )
    composer.features?.takeIf { limitsShown }?.let { features ->
        NetworkLimitsSheet(features, composer.network) { limitsShown = false }
    }
    ScheduledSheetHost(overlays, composer.schedule)
    ThreadsSheetHost(overlays, threads, resolver, onOpenThread)
    if (overlays.pinsShown) {
        PinnedSheet(pins, resolver, onShow = { eventId ->
            overlays.pinsShown = false
            widgetsState.close()
            overlays.backToPins = true
            actions.jumpTo(eventId)
        }) {
            overlays.pinsShown = false
            overlays.backToPins = false
        }
    }

    Scaffold(
        modifier = modifier,
        containerColor = ScreenCards.ground,
        // Each card handles its own insets: the header the status bar, the composer the
        // navigation bar and the keyboard.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Column {
                HeaderCard(
                    roomId,
                    sharedScope,
                    room,
                    resolver,
                    onBack,
                    onOpenMedia,
                    onOpenRoomInfo,
                    onSearch,
                    onMentions,
                    inThread,
                    bridge,
                    onCall,
                    call,
                    callNotifyRoom,
                    onCallNotifyRoom,
                    callAllowed,
                    onNetworkLimits = composer.features?.let { { limitsShown = true } },
                    pinned = pins.menuCount(inThread),
                    onPins = { overlays.pinsShown = true },
                    onThreads = overlays.threadsOpener(onOpenThread),
                    widgets = widgets.size,
                    onWidgets = widgetsState::showList,
                    account = account,
                    scheduling = composer.schedule.availability.takeIf { composer.schedule.actions != null },
                    onShowSchedule = { overlays.scheduledShown = true },
                )
                UnderHeader(
                    call,
                    onCall,
                    // Over a widget's page, the pins wait until it's back to the room.
                    pinned = widgetsState.unlessOpen(pins.barCount(inThread)),
                    onOpenPins = { overlays.pinsShown = true },
                    onClosePins = pins.onCloseBar,
                    scheduled = widgetsState.unlessOpen(composer.schedule.schedule.count),
                    onOpenSchedule = { overlays.scheduledShown = true },
                )
            }
        },
        bottomBar = {
            // A widget's page takes the composer's place too; the navigation bar stays clear.
            UnlessWidget(
                widgetsState,
                instead = { Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
            ) {
                val block = composer.sendBlock
                if (onOpenFully != null) {
                    PreviewBar(onOpenFully)
                } else if (block != null) {
                    SendBlockBar(block, onOpenRoom)
                } else {
                    ComposerArea(overlays, composer, resolver) {
                        ComposerCard(
                            composer.draft,
                            composer.mode,
                            {
                                followNext.requested = true
                                composer.onSend()
                            },
                            composer.onCancelMode,
                            commands = composer.commands,
                            onEmoji = { openPanel(overlays, PickerMode.Emoji, keyboard, focus) },
                            stickerButton = composer.stickerButton,
                            stickerLimit = composer.stickerLimit,
                            onSticker = {
                                composer.stickersOrSayWhy { openPanel(overlays, PickerMode.Sticker, keyboard, focus) }
                            },
                            onAttach = { overlays.attaching = true },
                            onFocus = overlays::keyboardComing,
                            personas = composer.personas,
                            avatarUrl = resolver.avatar,
                            onChoosePersona = composer.onChoosePersona,
                            onOpenPersonas = { overlays.choosingPersona = true },
                            previews = composer.linkPreviews,
                            roomPing = composer.roomPing,
                            network = bridge?.protocol,
                            mentions = composer.mentions,
                            onSendMedia = composer.onSendNow,
                            maxLength = composer.features?.maxTextLength,
                            schedule = composer.schedule,
                        )
                    }
                }
            }
        },
    ) { padding ->
        // Edge to edge between the header and the composer's bar, as the room list's tabs (or a card).
        ScreenBody(Modifier.padding(padding).fillMaxSize()) {
            UnlessWidget(widgetsState, instead = { WidgetPage(it, onClose = widgetsState::close) }) {
                OnWallpaper(wallpaper) {
                    if (context != null) {
                        ContextTimeline(context, contextList, resolver, actions, highlighted, onLeaveContext)
                    } else {
                        Column {
                            Box(Modifier.weight(1f)) {
                                LiveTimeline(
                                    timeline,
                                    liveList,
                                    followNext,
                                    unreadJump,
                                    resolver,
                                    actions,
                                    highlighted,
                                    onLoadOlder,
                                )
                            }
                            TypingIndicator(typing, resolver)
                        }
                        MarkReadAtBottom(timeline, liveList, composer.onMarkRead)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HeaderCard(
    roomId: String,
    sharedScope: String,
    room: RoomSummary?,
    resolver: MediaResolver,
    onBack: () -> Unit,
    onOpenMedia: (ViewerMedia) -> Unit,
    onRoomInfo: () -> Unit,
    onSearch: () -> Unit,
    onMentions: () -> Unit,
    inThread: Boolean = false,
    bridge: BridgeInfo? = null,
    onCall: ((video: Boolean) -> Unit)? = null,
    call: RoomCall? = null,
    callNotifyRoom: Boolean = true,
    onCallNotifyRoom: (Boolean) -> Unit = {},
    callAllowed: Boolean = true,
    /** What the bridged network supports, in a sheet; null when the room isn't bridged or its bridge doesn't say. */
    onNetworkLimits: (() -> Unit)? = null,
    /** How many messages are pinned: the menu lists them when there are any. */
    pinned: Int = 0,
    onPins: () -> Unit = {},
    /** The room's threads, listed; null in a thread. */
    onThreads: (() -> Unit)? = null,
    /** How many widgets the room has: the menu's entry for them is greyed out without any. */
    widgets: Int = 0,
    onWidgets: () -> Unit = {},
    account: SendingAccount? = null,
    /** Whether this account can schedule messages; null where there's no list (previews). */
    scheduling: Scheduling? = null,
    onShowSchedule: () -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    var startSheet by remember { mutableStateOf(false) }
    if (startSheet && onCall != null) {
        CallStartSheet(room?.isDirect != true, callNotifyRoom, onCallNotifyRoom, onCall = { video ->
            startSheet = false
            onCall(video)
        }) { startSheet = false }
    }
    ScreenHeader {
        TopAppBar(
            windowInsets = WindowInsets(0),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                }
            },
            title = {
                HeaderTitle(
                    id = roomId,
                    name = room?.name.orEmpty(),
                    avatarUrl = room?.avatarUrl,
                    sharedScope = sharedScope,
                    subtitle = if (inThread) stringResource(R.string.thread) else null,
                    onAvatarClick = { resolver.image(room?.avatarMxc, room?.name)?.let(onOpenMedia) },
                    onTitleClick = onRoomInfo,
                    // A notch under the app bar's usual title: long room names fit better.
                    titleStyle =
                        MaterialTheme.typography.titleLarge.let {
                            it.copy(
                                fontSize = (it.fontSize.value - 2).sp
                            )
                        },
                    avatarBadge = accountBadge(account, sharedScope),
                )
            },
            actions = {
                bridge?.let { BridgeBadge(it, resolver, roomId, sharedScope, onNetworkLimits) }
                if (onCall != null && call != null) {
                    CallPill(call, onCall)
                } else if (onCall != null) {
                    // One button everywhere: voice or video (and, in a group, whether to tell the room) in a sheet.
                    // Not allowed: still there (dimmed), so tapping it can say why.
                    IconButton(onClick = { if (callAllowed) startSheet = true else onCall(false) }) {
                        Icon(
                            painterResource(R.drawable.ic_call),
                            contentDescription = stringResource(R.string.start_call),
                            modifier = Modifier.alpha(if (callAllowed) 1f else DISABLED_ALPHA),
                        )
                    }
                }
                IconButton(onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.room_menu))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.room_info)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_info), null) },
                        onClick = {
                            menu = false
                            onRoomInfo()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.search_room)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                        onClick = {
                            menu = false
                            onSearch()
                        },
                    )
                    if (pinned > 0) {
                        DropdownMenuItem(
                            text = { Text(pluralStringResource(R.plurals.pinned_menu, pinned, pinned)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_pin), null) },
                            onClick = {
                                menu = false
                                onPins()
                            },
                        )
                    }
                    ThreadsMenuItem(onThreads) { menu = false }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.widgets)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_widgets), null) },
                        enabled = widgets > 0,
                        onClick = {
                            menu = false
                            onWidgets()
                        },
                    )
                    ScheduledMenuItem(scheduling) {
                        menu = false
                        onShowSchedule()
                    }
                    if (!inThread) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.room_mentions)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_mention), null) },
                            onClick = {
                                menu = false
                                onMentions()
                            },
                        )
                    }
                    if (onNetworkLimits != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.network_limits)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_tune), null) },
                            onClick = {
                                menu = false
                                onNetworkLimits()
                            },
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun LiveTimeline(
    timeline: TimelineState,
    list: LazyListState,
    followNext: FollowRequest,
    unreadJump: UnreadJumpState,
    resolver: MediaResolver,
    actions: TimelineActions,
    highlighted: String?,
    onLoadOlder: () -> Unit,
) {
    val items = timeline.items
    Box(Modifier.fillMaxSize()) {
        when {
            items == null -> {
                Loading(Modifier.align(Alignment.Center))
            }

            items.isEmpty() && !timeline.hasMoreBefore -> {
                Text(
                    stringResource(R.string.empty_timeline),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).wallpaperPill(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            else -> {
                FollowNewest(items, list, followNext)
                LoadOlderNearTop(list, timeline, onLoadOlder)
                Timeline(items, list, resolver, actions, highlighted, loadingOlder = timeline.loadingOlder)
                ScrollToNewest(list, Modifier.align(Alignment.BottomEnd))
                val scope = rememberCoroutineScope()
                UnreadJump(items, list, timeline.unread, unreadJump) { divider ->
                    if (divider != null) {
                        scope.launch { list.animateScrollToItem(divider, list.focusOffset()) }
                    } else {
                        // Not loaded: a window around the marker.
                        timeline.unread?.let { actions.jumpTo(it.eventId) }
                    }
                }
            }
        }
        // The room came from memory: say its newest messages are on their way, if that takes long
        // enough to notice (a quick refresh that changes nothing shows nothing).
        val slowRefresh by produceState(false, timeline.refreshing) {
            value = false
            if (timeline.refreshing) {
                delay(REFRESH_BAR_DELAY_MS)
                value = true
            }
        }
        if (slowRefresh && items != null) {
            LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 24.dp))
        }
    }
}

@Composable
private fun ContextTimeline(
    context: ContextView,
    list: LazyListState,
    resolver: MediaResolver,
    actions: TimelineActions,
    highlighted: String?,
    onLeaveContext: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        val items = context.items
        if (items == null) {
            Loading(Modifier.align(Alignment.Center))
        } else {
            Timeline(items, list, resolver, actions, highlighted, loadingOlder = false)
        }
        ExtendedFloatingActionButton(
            onClick = onLeaveContext,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
        ) { Text(stringResource(R.string.jump_to_latest)) }
    }
}

@Composable
private fun Timeline(
    items: List<TimelineItem>,
    list: LazyListState,
    resolver: MediaResolver,
    actions: TimelineActions,
    highlighted: String?,
    loadingOlder: Boolean,
) {
    Box(Modifier.fillMaxSize()) {
        TimelineList(items, list, resolver, actions, highlighted, loadingOlder)
        FloatingDay(items, list, Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun TimelineList(
    items: List<TimelineItem>,
    list: LazyListState,
    resolver: MediaResolver,
    actions: TimelineActions,
    highlighted: String?,
    loadingOlder: Boolean,
) {
    // Newest first + reverseLayout: the list sits on the bottom and new messages push up from there.
    LazyColumn(
        state = list,
        reverseLayout = true,
        contentPadding = PaddingValues(vertical = 8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(items, key = { it.key }, contentType = { it::class }) { item ->
            val lit = item.eventId != null && item.eventId == highlighted
            // Soft-failed: shown (the server's admin let it through), but faded.
            val row = Modifier.animateItem().then(if (item.softFailed) Modifier.alpha(SOFT_FAILED_ALPHA) else Modifier)
            when (item) {
                is TimelineItem.Message -> {
                    AutoTranslateEffect(item, actions.autoTranslation)
                    MessageRow(actions.shown(item), resolver, actions, row, lit)
                }

                is TimelineItem.StateChange -> {
                    StateChangeRow(item, resolver, actions, row, lit)
                }

                is TimelineItem.Hidden -> {
                    HiddenRow(item, resolver, actions, row)
                }

                is TimelineItem.DaySeparator -> {
                    DayRow(item.day, Modifier.animateItem())
                }

                is TimelineItem.Call -> {
                    CallRow(item, actions, Modifier.animateItem(), lit)
                }

                TimelineItem.UnreadSeparator -> {
                    UnreadRow(Modifier.animateItem())
                }
            }
        }
        if (loadingOlder) {
            item(key = "loading-older", contentType = "loading") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { Loading() }
            }
        }
    }
}

/**
 * While the newest items are on screen, the room counts as read up to its newest message that
 * someone else sent and the homeserver has (a real event ID).
 */
@Composable
private fun MarkReadAtBottom(
    timeline: TimelineState,
    list: LazyListState,
    onMarkRead: (String) -> Unit,
) {
    val newest =
        timeline.newestEvent ?: timeline.items
            ?.asSequence()
            ?.filterIsInstance<TimelineItem.Message>()
            ?.firstOrNull { !it.fromMe && it.eventId.startsWith("$") }
            ?.eventId
    val mark by rememberUpdatedState(onMarkRead)
    LaunchedEffect(newest, list) {
        val target = newest ?: return@LaunchedEffect
        snapshotFlow { list.firstVisibleItemIndex <= 1 }.first { it }
        mark(target)
    }
}

/**
 * Bottom right while the list is scrolled away from its newest messages (no longer following
 * them, see [FollowNewest]): back down, following again.
 */
@Composable
private fun ScrollToNewest(
    list: LazyListState,
    modifier: Modifier = Modifier,
) {
    val detached by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 1 } }
    val scope = rememberCoroutineScope()
    AnimatedVisibility(
        detached,
        modifier = modifier.padding(16.dp),
        enter = fadeIn() + scaleIn(),
        exit = fadeOut() + scaleOut(),
    ) {
        SmallFloatingActionButton(
            onClick = {
                scope.launch {
                    // From far up, jump most of the way: animating through every row takes ages.
                    if (list.firstVisibleItemIndex > FAR_FROM_NEWEST) list.scrollToItem(FAR_FROM_NEWEST)
                    list.animateScrollToItem(0)
                }
            },
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ) {
            Icon(painterResource(R.drawable.ic_arrow_down), stringResource(R.string.scroll_to_newest))
        }
    }
}

/** Set when we send: the next new message is ours, so the list follows it wherever it was. */
private class FollowRequest {
    var requested = false
}

/**
 * New messages arrive at index 0 (the bottom). The list keeps its first visible item in place, so
 * on its own it would leave them just out of view: follow them while already at the bottom, and
 * always right after we sent one.
 */
@Composable
private fun FollowNewest(
    items: List<TimelineItem>,
    list: LazyListState,
    followNext: FollowRequest,
) {
    val newest = items.firstOrNull()?.key
    LaunchedEffect(newest) {
        if (followNext.requested || list.firstVisibleItemIndex <= 1) {
            list.animateScrollToItem(0)
            // Only once there: our message changes key twice in quick succession (outbox entry,
            // then gomuks' local echo), and the second change cancels the first scroll.
            followNext.requested = false
        }
    }
}

/**
 * Asks for the previous page while the oldest loaded items are within reach — re-checked after
 * every page (keyed on the raw event count), since a page of only hidden events (reactions,
 * redactions, edits) adds nothing visible and wouldn't otherwise move the list.
 */
@Composable
private fun LoadOlderNearTop(
    list: LazyListState,
    timeline: TimelineState,
    onLoadOlder: () -> Unit,
) {
    val load by rememberUpdatedState(onLoadOlder)
    LaunchedEffect(list, timeline.hasMoreBefore, timeline.loadingOlder, timeline.loadedEvents) {
        if (!timeline.hasMoreBefore || timeline.loadingOlder) return@LaunchedEffect
        snapshotFlow {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow false
            last >= info.totalItemsCount - PREFETCH_DISTANCE
        }.first { it }
        load()
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Loading(modifier: Modifier = Modifier) = LoadingIndicator(modifier)

private const val PREFETCH_DISTANCE = 10
private const val FAR_FROM_NEWEST = 20
private const val HIGHLIGHT_MS = 1_600L
private const val REFRESH_BAR_DELAY_MS = 400L

internal const val DISABLED_ALPHA = 0.38f
private const val HALF = 0.5f
