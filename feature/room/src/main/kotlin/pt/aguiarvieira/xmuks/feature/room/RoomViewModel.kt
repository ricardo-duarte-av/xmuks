package pt.aguiarvieira.xmuks.feature.room

import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.datasource.DataSource
import coil3.ImageLoader
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.account.AccountRegistry
import pt.aguiarvieira.xmuks.core.data.account.AccountGraph
import pt.aguiarvieira.xmuks.core.data.calls.RoomCall
import pt.aguiarvieira.xmuks.core.data.calls.RoomCalls
import pt.aguiarvieira.xmuks.core.data.commands.BotCommand
import pt.aguiarvieira.xmuks.core.data.commands.CommandParser
import pt.aguiarvieira.xmuks.core.data.media.LinkPreviewFetcher
import pt.aguiarvieira.xmuks.core.data.media.MediaPreparer
import pt.aguiarvieira.xmuks.core.data.media.MediaSender
import pt.aguiarvieira.xmuks.core.data.media.MediaUrls
import pt.aguiarvieira.xmuks.core.data.media.UPLOAD_PREFIX
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope
import pt.aguiarvieira.xmuks.core.data.prefs.PreferenceStore
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.profile.ProfileRepository
import pt.aguiarvieira.xmuks.core.data.push.OpenRoom
import pt.aguiarvieira.xmuks.core.data.roominfo.RoomPermissions
import pt.aguiarvieira.xmuks.core.data.roominfo.SendBlock
import pt.aguiarvieira.xmuks.core.data.rooms.MentionTargets
import pt.aguiarvieira.xmuks.core.data.rooms.RoomListRepository
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import pt.aguiarvieira.xmuks.core.data.scheduled.ScheduledMessages
import pt.aguiarvieira.xmuks.core.data.timeline.BridgeInfo
import pt.aguiarvieira.xmuks.core.data.timeline.CodeThemes
import pt.aguiarvieira.xmuks.core.data.timeline.DraftStore
import pt.aguiarvieira.xmuks.core.data.timeline.Limit
import pt.aguiarvieira.xmuks.core.data.timeline.PinBarStore
import pt.aguiarvieira.xmuks.core.data.timeline.ReplyTarget
import pt.aguiarvieira.xmuks.core.data.timeline.RoomFeatures
import pt.aguiarvieira.xmuks.core.data.timeline.RoomSessions
import pt.aguiarvieira.xmuks.core.data.timeline.RoomWidget
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineItem
import pt.aguiarvieira.xmuks.core.data.timeline.Typist
import pt.aguiarvieira.xmuks.core.data.timeline.currentContent
import pt.aguiarvieira.xmuks.core.data.wallpaper.Wallpapers
import javax.inject.Named

@HiltViewModel(assistedFactory = RoomViewModel.Factory::class)
class RoomViewModel
    @AssistedInject
    constructor(
        @Assisted("room") val roomId: String,
        /** One of the room's threads, shown instead of its main timeline. */
        @Assisted("thread") val threadRoot: String?,
        /** Only looking: nothing is marked read, and the room's notifications are left as they are. */
        @Assisted("preview") val preview: Boolean,
        rooms: RoomListRepository,
        private val sessions: RoomSessions,
        drafts: DraftStore,
        pinBars: PinBarStore,
        profiles: ProfileRepository,
        preparer: MediaPreparer,
        private val uploads: MediaSender,
        @Named("player") playerSource: DataSource.Factory,
        /** Timeline pictures' own cache tier. */
        @Named("media") val mediaImages: ImageLoader,
        @ApplicationContext context: Context,
        private val openRoom: OpenRoom,
        val media: MediaUrls,
        linkPreviews: LinkPreviewFetcher,
        private val mentionTargets: MentionTargets,
        private val roomCalls: RoomCalls,
        private val preferences: PreferenceStore,
        wallpapers: Wallpapers,
        scheduledMessages: ScheduledMessages,
        /** Code blocks' colours, as gomuks serves them for its `code_block_theme`. */
        val codeThemes: CodeThemes,
        /** The account this room is seen (and written in) as. */
        graph: AccountGraph,
        registry: AccountRegistry,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(
                @Assisted("room") roomId: String,
                @Assisted("thread") threadRoot: String?,
                @Assisted("preview") preview: Boolean,
            ): RoomViewModel
        }

        private val session = sessions.open(roomId)

        /** The thread, when that's what's shown. */
        private val thread = threadRoot?.let(session::thread)

        /** Where what's shown comes from: the room's timeline, or the thread's. */
        private val timeline = thread?.snapshot ?: session.snapshot

        val room: StateFlow<RoomSummary?> = rooms.room(roomId).stateIn(viewModelScope, WHILE_VISIBLE, null)

        private val marker = MutableStateFlow<UnreadMarker?>(null)

        /** Where reading stopped when the room was opened (null when nothing was unread). */
        val unread: StateFlow<UnreadMarker?> =
            combine(marker, timeline) { m, snapshot ->
                m?.copy(timestamp = snapshot.events.firstOrNull { it.eventId == m.eventId }?.timestamp)
            }.stateIn(viewModelScope, WHILE_VISIBLE, null)

        /** Newest first, for a bottom-anchored (reversed) list. Null until the first page is in. */
        val items: StateFlow<List<TimelineItem>?> =
            combine(thread?.let { session.itemsOf(it.snapshot) } ?: session.items, unread) { items, u ->
                items.asReversed().withUnreadSeparator(u?.timestamp)
            }.stateIn(viewModelScope, WHILE_VISIBLE, null)

        /** Starting a call tells the room (groups): the one setting, as Settings shows it. */
        val setCallNotifyRoom: (Boolean) -> Unit = { on ->
            viewModelScope.launch { preferences.set(Prefs.callNotifyRoom, PrefScope.Device, on) }
        }

        /** Whether we may be in a call here (the room's power levels). */
        val canCall: StateFlow<Boolean> = session.canCall.stateIn(viewModelScope, WHILE_VISIBLE, true)

        /** The room's widgets (web pages it offers), by name. */
        val widgets: StateFlow<List<RoomWidget>> = session.widgets.stateIn(viewModelScope, WHILE_VISIBLE, emptyList())

        /** What our power level lets us do here, action by action. */
        val permissions: StateFlow<RoomPermissions> =
            session.permissions.stateIn(viewModelScope, WHILE_VISIBLE, RoomPermissions.Unknown)

        /** What keeps us from posting here (the room replaced, or our power level); null when nothing. */
        val sendBlock: StateFlow<SendBlock?> = session.sendBlock.stateIn(viewModelScope, WHILE_VISIBLE, null)

        /** The room's call, while there is one. */
        val call: StateFlow<RoomCall?> = roomCalls.of(roomId).stateIn(viewModelScope, WHILE_VISIBLE, null)

        /**
         * The account messages here go as, while there's more than one to tell apart: a badge on
         * the room's avatar. Null with one account.
         */
        val account: StateFlow<SendingAccount?> =
            combine(rooms.ownProfile(), registry.ids) { me, ids ->
                if (ids.size < 2) return@combine null
                val login =
                    graph.store
                        .credentials()
                        ?.username
                        .orEmpty()
                SendingAccount(graph.id, me?.displayName ?: login, me?.userId ?: login, me?.avatarUrl)
            }.stateIn(viewModelScope, WHILE_VISIBLE, null)

        /** What this room is bridged to, if it is. */
        val bridge: StateFlow<BridgeInfo?> = session.bridge.stateIn(viewModelScope, WHILE_VISIBLE, null)

        /** What the bridged network here can do; null when the room isn't bridged (nothing is limited). */
        val features: StateFlow<RoomFeatures?> = session.features.stateIn(viewModelScope, WHILE_VISIBLE, null)

        /** Something the network here doesn't allow was tried: said in a toast. */
        val limited = OneShot<Limit>()

        /**
         * The newest event someone else sent, shown or not (a bridge's delivery report is hidden, but
         * reading up to it is still reading everything): where the read marker goes.
         */
        val newestEvent: StateFlow<String?> =
            combine(timeline, rooms.ownProfile()) { snapshot, me ->
                snapshot.events
                    .lastOrNull {
                        it.eventId.startsWith("$") && it.sender != me?.userId && it.sender != BotCommand.GOMUKS
                    }?.eventId
            }.stateIn(viewModelScope, WHILE_VISIBLE, null)

        val loadingOlder: StateFlow<Boolean> =
            timeline
                .map {
                    it.loadingOlder
                }.stateIn(viewModelScope, WHILE_VISIBLE, false)
        val hasMoreBefore: StateFlow<Boolean> =
            timeline
                .map {
                    it.hasMoreBefore
                }.stateIn(viewModelScope, WHILE_VISIBLE, true)

        /** Who's typing here; none in a thread, since typing is room-wide. */
        val typing: StateFlow<List<Typist>> =
            (if (thread == null) session.typing else flowOf(emptyList()))
                .stateIn(viewModelScope, WHILE_VISIBLE, emptyList())

        /** Raw events loaded (shown or not): changes with every page, even one of only hidden events. */
        val loadedEvents: StateFlow<Int> =
            timeline.map { it.events.size }.stateIn(viewModelScope, WHILE_VISIBLE, 0)

        /** What's shown came from memory and the newest messages are being fetched. */
        val refreshing: StateFlow<Boolean> =
            timeline.map { it.refreshing }.distinctUntilChanged().stateIn(viewModelScope, WHILE_VISIBLE, false)

        private val contextTarget = MutableStateFlow<String?>(null)

        /** A window around an older event we jumped to; null while the live timeline is shown. */
        @OptIn(ExperimentalCoroutinesApi::class)
        val context: StateFlow<ContextView?> =
            contextTarget
                .flatMapLatest { eventId ->
                    if (eventId == null) {
                        flowOf<ContextView?>(null)
                    } else {
                        flow<ContextView?> {
                            emit(ContextView(eventId, items = null))
                            val snapshot = session.eventContext(eventId)
                            if (snapshot == null) {
                                emit(ContextView(eventId, items = null, failed = true))
                            } else {
                                val markerTs =
                                    marker.value?.let { m ->
                                        snapshot.events.firstOrNull { it.eventId == m.eventId }?.timestamp
                                    }
                                emitAll(
                                    session.itemsOf(flowOf(snapshot)).map<List<TimelineItem>, ContextView?> {
                                        ContextView(eventId, it.asReversed().withUnreadSeparator(markerTs))
                                    },
                                )
                            }
                        }
                    }
                }.stateIn(viewModelScope, WHILE_VISIBLE, null)

        /** What's being written; kept per room when the room is left, and across restarts. */
        val draft = TextFieldState()

        /** gomuks' preferences as they apply here. */
        val prefs: StateFlow<PrefLayers> =
            session.preferences.stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                PrefLayers.EMPTY
            )

        /** The picture behind the messages, ready to load; null for none. */
        val wallpaper: StateFlow<String?> =
            session.preferences
                .map { wallpapers.url(it.get(Prefs.wallpaper)) }
                .stateIn(viewModelScope, SharingStarted.Eagerly, null)

        /** A command refused before it was sent (hide fingerprint: no bot commands). */
        val refusal = OneShot<Int>()

        /** Messages scheduled here (MSC4140): listing, cancelling, moving them. */
        val scheduled = ScheduleActions(viewModelScope, roomId, scheduledMessages, WHILE_VISIBLE)

        /** Our per-message profiles here, and which one messages go out as. */
        val personas = PersonaActions(viewModelScope, roomId, profiles, rooms.ownProfile(), WHILE_VISIBLE)

        /** Voice messages, audio and videos playing in their bubbles. */
        val player = InlinePlayer(context, playerSource, viewModelScope)

        /** Attachments: the preview step, then the upload. */
        val attach =
            MediaActions(
                viewModelScope,
                roomId,
                preparer,
                uploads,
                encrypted = { room.value?.encrypted == true },
                replyTo = { target.reply() },
                onSent = { if (modes.mode.value is ComposeMode.Reply) modes.cancel() },
                showDialog = { prefs.value.get(Prefs.uploadDialog) },
                features = { features.value },
                onLimit = limited::show,
            )

        /** Pinned messages: which, the list, pinning and unpinning. */
        val pins = PinActions(viewModelScope, session, pinBars, WHILE_VISIBLE)

        /** The room's threads, listed (the room menu's "Threads"). */
        val threads = ThreadActions(viewModelScope, session.threads)

        val polls = pollActions(viewModelScope, session.polls)

        /** Message buttons (MSC4604): pressing them, and the presses on their way. */
        val buttons = ButtonPresses(viewModelScope, session.buttons, WHILE_VISIBLE)

        /** Reacting, stickers, recent emoji and pack subscriptions. */
        val emoji =
            EmojiActions(
                viewModelScope,
                session,
                WHILE_VISIBLE,
                { features.value },
                limited::show,
                permissions = { permissions.value },
                replyTo = { target.reply() },
                onSent = { if (modes.mode.value is ComposeMode.Reply) modes.cancel() },
            )

        /** Whether the next send is a new message, a reply or an edit. */
        val modes = ComposeModes(draft)

        /** Our custom emoji usable here, for completing `:shortcode`s. */
        private val customEmoji =
            emoji.packs.map { packs -> packs.flatMap { it.emojis } }.stateIn(viewModelScope, WHILE_VISIBLE, emptyList())

        /** The skin tone emoji take when a `:shortcode` is completed. */
        private val skinTone =
            prefs.map { it.get(Prefs.skinTone) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

        /** Whether typed smileys become emoji (xmuks' setting). */
        private val smileys =
            prefs.map { it.get(Prefs.replaceSmileys) }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

        /** People, rooms and emoji offered as a mention or `:shortcode` is typed. */
        internal val mentions =
            ComposerMentions(viewModelScope, draft, roomId, mentionTargets, customEmoji, skinTone, smileys)

        /** The same, in another box (a media caption's), for as long as [scope] lasts. */
        val mentionsIn: (TextFieldState, CoroutineScope) -> ComposerMentions =
            { field, scope -> ComposerMentions(scope, field, roomId, mentionTargets, customEmoji, skinTone, smileys) }

        /** An @room in the draft, and whether it pings everyone. */
        internal val roomPing = RoomPing(viewModelScope, draft, session.roomMention)

        /** The same, in another box (a media caption's), for as long as [scope] lasts. */
        val pingIn: (TextFieldState, CoroutineScope) -> RoomPing =
            { field, scope -> RoomPing(scope, field, session.roomMention) }

        /** Previews offered for the links being written, bundled when sent. */
        internal val linkPreviews =
            ComposerPreviews(
                viewModelScope,
                draft,
                combine(prefs, modes.mode) { p, mode ->
                    // gomuks web leaves them out with the fingerprint hidden; edits don't take them.
                    p.get(Prefs.sendBundledUrlPreviews) && !p.get(Prefs.hideFingerprint) && mode !is ComposeMode.Edit
                },
                { room.value?.encrypted == true },
                linkPreviews,
            )

        /** Where what's sent goes: replies, and into the thread when that's what's shown. */
        private val target = SendTarget(modes, threadRoot) { items.value }

        /** A thread keeps its own draft, apart from the room's. */
        private val draftKeeper =
            DraftKeeper(
                viewModelScope,
                threadRoot?.let { "$roomId#$it" } ?: roomId,
                draft,
                { modes.draftText },
                drafts,
                modes,
                items,
            )

        /** Slash commands usable in this room (gomuks' built-ins, text prefixes, the room's bots). */
        val commands: StateFlow<List<BotCommand>> = session.commands.stateIn(viewModelScope, WHILE_VISIBLE, emptyList())

        /**
         * Hands the draft to the outbox (it survives the app dying) and clears the field; with
         * [sendAt], the homeserver sends it then (MSC4140).
         */
        fun send(sendAt: Long? = null) {
            mentions.swapLastSmiley()
            val text = draft.text.toString().trim()
            val mode = modes.mode.value
            // A caption may go: an empty one is an edit too.
            val captioned = mode.editsCaption
            if ((text.isEmpty() && !captioned) || refusal.refusesSchedule(sendAt, mode, text, commands.value)) return
            if (sendCommand(text)) return
            features.value?.limitOf(mode, text)?.let {
                limited.show(it)
                return
            }
            val outgoing = emoji.expandShortcodes(text)
            // Taken before the reply mode ends with the send.
            val replyTo = target.reply()
            val previews = linkPreviews.take()
            val mentionRoom = roomPing.take(outgoing)
            modes.sent()
            stopTyping()
            viewModelScope.launch {
                when (mode) {
                    ComposeMode.New, is ComposeMode.Reply -> {
                        session.writer.send(
                            outgoing,
                            replyTo = replyTo,
                            previews = previews,
                            mentionRoom = mentionRoom,
                            sendAt = sendAt,
                        )
                    }

                    is ComposeMode.Edit -> {
                        val id = mode.message.eventId
                        val current = if (captioned) timeline.first().currentContent(id) else null
                        if (current != null) {
                            session.writer.editCaption(id, current, outgoing, mentionRoom)
                        } else {
                            session.writer.send(outgoing, editing = id, mentionRoom = mentionRoom)
                        }
                    }
                }
            }
        }

        /**
         * A structured command (a gomuks built-in, or a room bot's): sent with typed arguments to
         * whoever runs it. Text prefixes (`/me`, `/rainbow`…) and unknown commands go as text, for
         * gomuks to handle or refuse.
         */
        private fun sendCommand(text: String): Boolean {
            if (!text.startsWith("/") || text.startsWith("//")) return false
            val command = CommandParser.match(text, commands.value)?.takeUnless { it.textPrefix } ?: return false
            // As gomuks: with hide fingerprint on, bots' commands aren't sent at all (built-ins are).
            if (command.source != BotCommand.GOMUKS && prefs.value.get(Prefs.hideFingerprint)) {
                refusal.show(R.string.command_fingerprint)
                return true
            }
            val arguments = CommandParser.parse(command, text) ?: return false
            modes.sent()
            stopTyping()
            viewModelScope.launch { session.writer.sendCommand(command, arguments, text) }
            return true
        }

        private val historyLoader = HistoryLoader(viewModelScope, session)

        /** A message's edit history, or a deleted message's content, being shown. */
        val history: StateFlow<HistoryView?> = historyLoader.shown

        fun showHistory(message: TimelineItem.Message) = historyLoader.show(message)

        fun hideHistory() = historyLoader.hide()

        /** Who reacted to a message with what, being shown. */
        val reactions = ReactionsLoader(viewModelScope, session)

        /** An event's source (its JSON), being shown. */
        val source = SourceLoader(viewModelScope, session)

        fun delete(message: TimelineItem.Message) {
            viewModelScope.launch { session.writer.redact(message.eventId) }
        }

        private var lastMarked: String? = null

        /** The newest message was on screen: mark the room read up to it (once per event). */
        fun markRead(eventId: String) {
            if (preview || thread != null || eventId == lastMarked) return
            lastMarked = eventId
            viewModelScope.launch { session.writer.markRead(eventId) }
        }

        private val typingNotifier = TypingNotifier(viewModelScope, draft, session.writer::setTyping)

        private fun stopTyping() = typingNotifier.stop()

        fun sendLocation(location: PickedLocation) {
            val reply = target.reply()
            if (modes.mode.value is ComposeMode.Reply) modes.cancel()
            viewModelScope.launch {
                session.writer.sendLocation(
                    location.latitude,
                    location.longitude,
                    location.accuracy,
                    location.self,
                    reply
                )
            }
        }

        fun resend(localId: String) {
            if (localId.startsWith(UPLOAD_PREFIX)) return uploads.retry(localId.removePrefix(UPLOAD_PREFIX))
            viewModelScope.launch { session.writer.resend(localId) }
        }

        fun discard(localId: String) {
            if (localId.startsWith(UPLOAD_PREFIX)) return uploads.discard(localId.removePrefix(UPLOAD_PREFIX))
            viewModelScope.launch { session.writer.discard(localId) }
        }

        fun showContext(eventId: String) {
            contextTarget.value = eventId
        }

        fun leaveContext() {
            contextTarget.value = null
        }

        /** Opening the room at an event: in the live timeline when it's within reach, else a window around it. */
        val jump =
            EventJump(
                viewModelScope,
                timeline,
                loadOlder = { thread?.loadOlder() ?: session.loadOlder() },
                showContext = ::showContext,
                fetch = { session.events.fetch(roomId, it) },
            )

        init {
            viewModelScope.launch { session.open() }
            // gomuks doesn't say when a scheduled message goes out: ask on each open.
            if (!preview) scheduled.refresh()
            // Sync only reports call changes: a call already going on is found by looking.
            if (thread == null) viewModelScope.launch { roomCalls.load(roomId) }
            thread?.let { viewModelScope.launch { it.open() } }
            // Taken once, before reading at the bottom moves the marker on.
            viewModelScope.launch {
                val count =
                    rooms
                        .room(roomId)
                        .first()
                        ?.unread
                        ?.messages ?: 0
                if (count > 0 && thread == null) session.readMarker()?.let { marker.value = UnreadMarker(it, count) }
            }
        }

        private var shown = false

        /** The in-room blip for others' new messages (while the room is on screen). */
        private val blip = NewMessageSound(context, viewModelScope, items) { shown }

        /** On screen (the app in front) or not: while it is, its messages don't notify, and its notification goes. */
        fun onScreen(shown: Boolean) {
            // A preview isn't the room being read: it neither silences nor clears anything.
            if (preview) return
            this.shown = shown
            if (shown) openRoom.opened(roomId) else openRoom.closed(roomId)
        }

        fun loadOlder() {
            viewModelScope.launch { thread?.loadOlder() ?: session.loadOlder() }
        }

        override fun onCleared() {
            player.release()
            blip.release()
            draftKeeper.flush()
            // Leaving the room: we're not typing any more. (The session's scope outlives this one.)
            if (typingNotifier.active) sessions.stopTyping(roomId)
        }

        private companion object {
            val WHILE_VISIBLE = SharingStarted.WhileSubscribed(5_000)
        }
    }

/** Why the network won't take [text] (sent as [mode]), if it won't: the draft stays. */
private fun RoomFeatures.limitOf(
    mode: ComposeMode,
    text: String,
): Limit? {
    val edit = (mode as? ComposeMode.Edit)?.let { editBlock(it.message.timestamp, System.currentTimeMillis()) }
    return edit ?: textBlock(text.length)
}

/** A detached window of the timeline around [eventId] (newest first); [items] null while loading. */
data class ContextView(
    val eventId: String,
    val items: List<TimelineItem>?,
    val failed: Boolean = false,
)

/** Says why the draft can't be scheduled for [sendAt] (an edit, a structured command), if it can't. */
private fun OneShot<Int>.refusesSchedule(
    sendAt: Long?,
    mode: ComposeMode,
    text: String,
    commands: List<BotCommand>,
): Boolean {
    if (sendAt == null) return false
    val why =
        when {
            mode is ComposeMode.Edit -> R.string.schedule_no_edit

            text.startsWith("/") && !text.startsWith("//") &&
                CommandParser
                    .match(
                        text,
                        commands
                    )?.takeUnless { it.textPrefix } != null -> R.string.schedule_no_command

            else -> return false
        }
    show(why)
    return true
}
