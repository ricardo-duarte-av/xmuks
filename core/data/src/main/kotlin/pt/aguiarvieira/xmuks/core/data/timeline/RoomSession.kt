package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import pt.aguiarvieira.xmuks.core.data.commands.BotCommand
import pt.aguiarvieira.xmuks.core.data.emoji.RoomEmoji
import pt.aguiarvieira.xmuks.core.data.media.MediaSender
import pt.aguiarvieira.xmuks.core.data.media.toTimelineItem
import pt.aguiarvieira.xmuks.core.data.outbox.Outbox
import pt.aguiarvieira.xmuks.core.data.outbox.toTimelineItems
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.PreferenceStore
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.roominfo.RoomInfo
import pt.aguiarvieira.xmuks.core.data.roominfo.RoomPermissions
import pt.aguiarvieira.xmuks.core.data.roominfo.SendBlock
import pt.aguiarvieira.xmuks.core.data.roominfo.Threshold
import pt.aguiarvieira.xmuks.core.data.sync.MemberStore
import pt.aguiarvieira.xmuks.core.database.XmuksDatabase
import pt.aguiarvieira.xmuks.core.network.ExecClient
import pt.aguiarvieira.xmuks.core.network.ExecMode
import pt.aguiarvieira.xmuks.core.network.ExecResult
import pt.aguiarvieira.xmuks.core.protocol.Event
import pt.aguiarvieira.xmuks.core.protocol.EventContextResponse
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson

/**
 * One open room: its timeline (from [TimelineStore]), its state (fetched fresh on every open, not
 * persisted, members excluded) and the per-room profiles of the people in view — resolved lazily
 * with batched `get_specific_room_state`, seeded from the member events already in the database.
 */
class RoomSession(
    val roomId: String,
    private val store: TimelineStore,
    private val exec: ExecClient,
    private val database: XmuksDatabase,
    private val outbox: Outbox,
    private val uploads: MediaSender,
    private val scope: CoroutineScope,
    prefs: PreferenceStore? = null,
    /** Rooms whose state a sync changed: this room's is fetched again when it's among them. */
    private val stateChanges: Flow<String> = emptyFlow(),
    /** Bridged users' networks from their global profiles, shared by every room. */
    private val bridgedUsers: BridgedUsers = BridgedUsers(exec, scope),
    /** Events fetched one by one, held across rooms and opens. */
    val events: EventCache = EventCache(exec),
    /** Where fetched member events are written back, so the room list and the next open see them. */
    private val memberStore: MemberStore? = null,
    /** The names and avatars we gave people, shown instead of theirs. */
    private val overrides: Flow<ProfileOverrides> = flowOf(ProfileOverrides.NONE),
) {
    private val dao = database.roomListDao()

    /** gomuks' preferences as they apply in this room. */
    val preferences: Flow<PrefLayers> = prefs?.layers(roomId) ?: flowOf(PrefLayers.EMPTY)
    private val profiles = MutableStateFlow<Map<String, MemberProfile>>(emptyMap())
    private val requested = HashSet<String>()

    /**
     * Profiles seeded from our database and not yet checked with gomuks: a catch-up sync only
     * brings the preview sender's member event, so the rest can be out of date.
     */
    @Volatile private var unconfirmed: Set<String> = emptySet()
    private val profileLock = Mutex()

    private val _state = MutableStateFlow<List<Event>>(emptyList())

    /** Current room state events (no members), as of this open. */
    val state: StateFlow<List<Event>> = _state.asStateFlow()

    /** What this room is bridged to, if it is. */
    val bridge: Flow<BridgeInfo?> = state.map(::bridgeOf).distinctUntilChanged()

    /** What the bridged network(s) here can do; null when nothing says (not bridged). */
    val features: Flow<RoomFeatures?> = state.map(::roomFeaturesOf).distinctUntilChanged()

    /** Polls here: their votes, and starting, answering and ending them. */
    val polls = RoomPolls(roomId, exec, outbox, scope)

    /** Pressing message buttons (MSC4604). */
    val buttons = RoomButtons(roomId, outbox)

    val snapshot: Flow<TimelineSnapshot> =
        polls.withVotes(
            flow {
                // Watched again (the screen back on): what's held may have been dropped or gone stale
                // meanwhile — a no-op when it's current.
                scope.launch { store.open(roomId) }
                emitAll(store.observe(roomId))
            },
        )

    /**
     * What the timeline shows; rebuilt off the main thread whenever the timeline or a profile
     * changes. Messages still in our outbox come last: they're newer than anything gomuks has.
     */
    val items: Flow<List<TimelineItem>> =
        combine(
            itemsOf(snapshot),
            outbox.observe(roomId),
            uploads.observe(roomId),
            dao.meta()
        ) { live, unsent, uploading, meta ->
            val me = meta?.userId
            if ((unsent.isEmpty() && uploading.isEmpty()) || me == null) {
                live
            } else {
                val name = meta.displayName ?: localpart(me)
                // Uploads first: they started before the messages their outbox entries became.
                live + uploading.map { it.toTimelineItem(me, name) } + unsent.toTimelineItems(me, name)
            }
        }

    /**
     * The commands usable here: gomuks' built-ins, the text prefixes it understands, and those
     * the room's bots publish in state (refreshed with the room state on every open).
     */
    val commands: Flow<List<BotCommand>> =
        state.map { events ->
            val bots =
                events
                    .filter { it.type == BotCommand.STATE_TYPE && it.redactedBy == null }
                    .mapNotNull { BotCommand.parse(it.content, it.sender) }
            BUILT_IN_COMMANDS + bots
        }

    /** Everything this session sends: messages, deletions, receipts, typing. */
    val writer = RoomWriter(roomId, exec, outbox, preferences)

    /** Emoji and sticker packs usable here, recent emoji, reacting. */
    val emoji =
        RoomEmoji(
            roomId,
            state,
            dao,
            exec,
            writer,
            preferences.map { it.get(Prefs.showRoomEmojiPacks) }.distinctUntilChanged()
        )

    /** A message's versions, or a deleted one's content, as the timeline would show them. */
    val history =
        MessageHistory(roomId, ::getEvent, ::relatedEvents, snapshot) { itemsOf(flowOf(it)).first() }

    /** Events' sources, as gomuks has them. */
    val sources = EventSources(roomId, exec)

    /**
     * Who reacted to [eventId] with what (gomuks' m.annotation relations), by reaction. Names are
     * this room's; anyone not known yet is looked up first. Null when gomuks can't answer.
     */
    suspend fun reactions(eventId: String): List<ReactionGroup>? {
        val events = relatedEvents(eventId, "m.annotation") ?: return null
        val unknown = events.map { it.sender }.toSet() - profiles.value.keys
        if (unknown.isNotEmpty()) fetchMembers(unknown)
        return reactionGroups(events, overrides.first().applyTo(profiles.value))
    }

    private suspend fun relatedEvents(
        eventId: String,
        relationType: String,
    ): List<Event>? {
        val params =
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("event_id", JsonPrimitive(eventId))
                put("relation_type", JsonPrimitive(relationType))
            }
        val result = exec.exec("get_related_events", params, ExecMode.Read) as? ExecResult.Ok ?: return null
        return decodeEvents(result)
    }

    private suspend fun getEvent(
        eventId: String,
        unredact: Boolean,
    ): Event? = events.fetch(roomId, eventId, unredact)

    /** Items for any snapshot of this room (the live one, or an event context), with its profiles. */
    fun itemsOf(snapshots: Flow<TimelineSnapshot>): Flow<List<TimelineItem>> =
        combine(
            snapshots,
            combine(profiles, bridgedUsers.networks, ::withNetworks),
            dao.meta().map { it?.userId }.distinctUntilChanged(),
            combine(preferences.map(TimelineOptions::of).distinctUntilChanged(), overrides, ::Pair),
            state.map { networksOf(it) to serviceMembersOf(it) }.distinctUntilChanged(),
        ) { snap, known, me, (options, renamed), (networks, serviceMembers) ->
            resolveMissing(snap, known)
            // In a bridged room, a sender's member event may not say what network they're on.
            if (networks.isNotEmpty()) bridgedUsers.request(snap.events.map { it.sender }, known, me)
            TimelineItemBuilder(me, options).build(snap, known, networks, serviceMembers, renamed)
        }.flowOn(Dispatchers.Default)

    /** Our read marker here (`m.fully_read`): the last event read; gomuks' mark_read moves it. */
    suspend fun readMarker(): String? =
        dao
            .accountData(roomId, "m.fully_read")
            .first()
            ?.let { runCatching { GomuksJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?.str("event_id")

    /**
     * A detached window around [eventId] (`get_event_context`) for jumping to something older than
     * the loaded timeline. Not live and not kept; null when gomuks can't get it.
     */
    suspend fun eventContext(eventId: String): TimelineSnapshot? {
        val params =
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("event_id", JsonPrimitive(eventId))
                put("limit", JsonPrimitive(CONTEXT_LIMIT))
            }
        val result = exec.exec("get_event_context", params, ExecMode.Read) as? ExecResult.Ok ?: return null
        val response =
            runCatching { GomuksJson.decodeFromJsonElement(EventContextResponse.serializer(), result.data) }.getOrNull()
        val target = response?.event ?: return null
        // Events gomuks hasn't stored carry rowid 0: give them unique stand-ins so they can be keyed.
        var standIn = -1L
        val keyed = { e: Event -> if (e.rowId != 0L) e else e.copy(rowId = standIn--) }
        val events = (response.before.asReversed() + target + response.after).map(keyed)
        val related = response.relatedEvents.map(keyed)
        return TimelineSnapshot(
            roomId = roomId,
            events = events,
            eventsByRowId = (related + events).associateBy { it.rowId },
            hasMoreBefore = false,
            loaded = true,
        )
    }

    /** What's pinned here (`m.room.pinned_events`), and whether we may change it. */
    val pins: Flow<Pins> =
        combine(state, dao.meta().map { it?.userId }.distinctUntilChanged()) { events, me ->
            val pinned =
                events.firstOrNull { it.type == Pins.TYPE && it.stateKey == "" }?.content?.get("pinned") as? JsonArray
            val ids = pinned.orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val levels = RoomInfo.parse(roomId, events).powerLevels
            Pins(ids, me != null && levels.canSetState(me, Pins.TYPE))
        }.distinctUntilChanged()

    /** The room's widgets, by name, each with what fills in its page's address for us. */
    val widgets: Flow<List<RoomWidget>> =
        combine(state.map(Widget::of).distinctUntilChanged(), dao.meta()) { widgets, meta ->
            widgets.map { RoomWidget(it, roomId, meta?.userId, meta?.displayName, meta?.avatar) }
        }.distinctUntilChanged()

    /** Whether we may be in a call here (true until the room's state says otherwise). */
    val canCall: Flow<Boolean> =
        combine(state, dao.meta().map { it?.userId }.distinctUntilChanged()) { events, me ->
            me == null || events.isEmpty() || RoomInfo.parse(roomId, events).powerLevels.canCall(me)
        }.distinctUntilChanged()

    /** What our power level lets us do here, action by action (all of it until the state is in). */
    val permissions: Flow<RoomPermissions> =
        combine(state, dao.meta().map { it?.userId }.distinctUntilChanged()) { events, me ->
            RoomPermissions.of(roomId, events, me)
        }.distinctUntilChanged()

    /** What keeps us from posting here (the room replaced, or the power levels); null when nothing. */
    val sendBlock: Flow<SendBlock?> =
        combine(state, permissions) { events, permissions ->
            SendBlock.replaced(events) ?: SendBlock.of(permissions)
        }.distinctUntilChanged()

    /**
     * The level an @room needs here (`notifications.room`), and whether we have it; null until
     * the room's state is in (assumed allowed till then).
     */
    val roomMention: Flow<RoomMentionPower?> =
        combine(state, dao.meta().map { it?.userId }.distinctUntilChanged()) { events, me ->
            if (me == null || events.isEmpty()) return@combine null
            val levels = RoomInfo.parse(roomId, events).powerLevels
            val needed = levels.of(Threshold.RoomNotification)
            RoomMentionPower(levels.of(me) >= needed, needed)
        }.distinctUntilChanged()

    /** Pinning and unpinning, and the pinned messages themselves. */
    val pinning =
        RoomPinning(
            roomId,
            exec,
            pins,
            { events.cached(roomId, it) },
            { events.fetch(roomId, it) },
            { itemsOf(flowOf(it)).first() },
        )

    /** The room's threads, listed from the homeserver. */
    val threads = RoomThreads(roomId, exec) { itemsOf(flowOf(it)).first() }

    /** One of this room's threads, from its root. */
    fun thread(rootId: String) = ThreadTimeline(roomId, rootId, exec, snapshot, events)

    /** Whoever is typing here (not us), with the names and avatars they have in this room. */
    val typing: Flow<List<Typist>> =
        combine(
            store.typing.map { it[roomId].orEmpty() }.distinctUntilChanged(),
            combine(profiles, overrides) { known, renamed -> renamed.applyTo(known) },
            dao.meta()
        ) { users, known, meta ->
            users.filter { it != meta?.userId }.map {
                Typist(it, known[it]?.displayName ?: localpart(it), known[it]?.avatarMxc)
            }
        }.distinctUntilChanged()

    suspend fun open() {
        seedProfiles()
        scope.launch { store.open(roomId) }
        scope.launch { loadState() }
        scope.launch { stateChanges.filter { it == roomId }.collect { loadState() } }
    }

    suspend fun loadOlder() = store.loadOlder(roomId)

    private suspend fun seedProfiles() {
        val seed =
            dao.memberEvents(roomId).associate { row ->
                row.userId to
                    parseMember(GomuksJson.parseToJsonElement(row.content).jsonObject)
            }
        unconfirmed = seed.keys
        profiles.value = seed + profiles.value
    }

    /**
     * The room's state fetched, without opening its timeline: what a caption written for it
     * elsewhere (a share) needs, such as the room's emoji packs.
     */
    suspend fun loadState() {
        val params =
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("include_members", JsonPrimitive(false))
                put("fetch_members", JsonPrimitive(false))
                put("refetch", JsonPrimitive(false))
            }
        val result = exec.exec("get_room_state", params, ExecMode.Read) as? ExecResult.Ok ?: return
        _state.value = decodeEvents(result) ?: return
    }

    /** Senders, reply authors and readers we have no name for yet: one batched request. */
    private fun resolveMissing(
        snap: TimelineSnapshot,
        known: Map<String, MemberProfile>,
    ) {
        val wanted =
            buildSet {
                snap.eventsByRowId.values.forEach { add(it.sender) }
                snap.receiptsByEventId.values
                    .flatten()
                    .forEach { add(it.userId) }
            }.filterTo(HashSet()) { it !in known || it in unconfirmed }
        if (wanted.isEmpty()) return
        scope.launch {
            val batch = profileLock.withLock { (wanted - requested).also { requested.addAll(it) } }
            if (batch.isNotEmpty()) fetchMembers(batch)
        }
    }

    private suspend fun fetchMembers(userIds: Set<String>) {
        userIds.chunked(MEMBER_BATCH).forEach { chunk ->
            val keys =
                JsonArray(
                    chunk.map { user ->
                        buildJsonObject {
                            put("room_id", JsonPrimitive(roomId))
                            put("type", JsonPrimitive("m.room.member"))
                            put("state_key", JsonPrimitive(user))
                        }
                    },
                )
            val result =
                exec.exec(
                    "get_specific_room_state",
                    buildJsonObject {
                        put("keys", keys)
                    },
                    ExecMode.Read
                ) as? ExecResult.Ok
            val members = result?.let(::decodeEvents).orEmpty()
            memberStore?.store(roomId, members)
            val found =
                members.mapNotNull { e ->
                    e.stateKey?.let {
                        it to
                            parseMember(e.content)
                    }
                }
            // Unknown users stay unresolved (localpart); they're in `requested`, so not asked again.
            // A seeded one gomuks has nothing for keeps its seed.
            if (found.isNotEmpty()) profiles.value = profiles.value + found
        }
    }

    private fun decodeEvents(result: ExecResult.Ok): List<Event>? =
        runCatching { GomuksJson.decodeFromJsonElement(ListSerializer(Event.serializer()), result.data) }.getOrNull()

    private fun parseMember(content: JsonObject) =
        MemberProfile(
            displayName = (content["displayname"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() },
            avatarMxc = (content["avatar_url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("mxc://") },
            network = bridgeNetworkOf(content),
        )

    private companion object {
        const val MEMBER_BATCH = 50
        const val CONTEXT_LIMIT = 30
        val BUILT_IN_COMMANDS by lazy { BotCommand.builtIns() + BotCommand.textPrefixes }
    }
}

/** What a reply points at: the original's event ID and who wrote it (they get mentioned). */
data class ReplyTarget(
    val eventId: String,
    val sender: String,
    /** Sent into this thread (MSC3440): [eventId] is then the message answered in it. */
    val threadRoot: String? = null,
    /**
     * In a thread without answering anything in particular: [eventId] is its latest message, a
     * reply only for clients without threads (and nobody is pinged).
     */
    val fallback: Boolean = false,
)

/** Creates sessions for rooms being opened. */
class RoomSessions(
    private val store: TimelineStore,
    private val exec: ExecClient,
    private val database: XmuksDatabase,
    private val outbox: Outbox,
    private val uploads: MediaSender,
    private val scope: CoroutineScope,
    private val prefs: PreferenceStore? = null,
    private val stateChanges: Flow<String> = emptyFlow(),
    private val events: EventCache = EventCache(exec),
    private val memberStore: MemberStore? = null,
    private val overrides: Flow<ProfileOverrides> = flowOf(ProfileOverrides.NONE),
) {
    private val bridgedUsers = BridgedUsers(exec, scope)

    fun open(roomId: String) =
        RoomSession(
            roomId,
            store,
            exec,
            database,
            outbox,
            uploads,
            scope,
            prefs,
            stateChanges,
            bridgedUsers,
            events,
            memberStore,
            overrides,
        )

    /** Stops our typing notification in [roomId], outliving whoever asked. */
    fun stopTyping(roomId: String) {
        scope.launch { RoomWriter(roomId, exec, outbox).setTyping(0) }
    }
}

/** Whether we may ping everyone with @room here, and the power level that takes. */
data class RoomMentionPower(
    val allowed: Boolean,
    val needed: Long,
)
