package pt.aguiarvieira.xmuks.core.data.sync

import androidx.room3.withWriteTransaction
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import pt.aguiarvieira.xmuks.core.account.AccountScoped
import pt.aguiarvieira.xmuks.core.data.timeline.galleryPreview
import pt.aguiarvieira.xmuks.core.data.timeline.previewHtmlOf
import pt.aguiarvieira.xmuks.core.database.AccountDataEntity
import pt.aguiarvieira.xmuks.core.database.CallMemberEntity
import pt.aguiarvieira.xmuks.core.database.EventEntity
import pt.aguiarvieira.xmuks.core.database.InvitedRoomEntity
import pt.aguiarvieira.xmuks.core.database.RoomEntity
import pt.aguiarvieira.xmuks.core.database.RoomStateEntity
import pt.aguiarvieira.xmuks.core.database.SpaceEdgeEntity
import pt.aguiarvieira.xmuks.core.database.SyncDao
import pt.aguiarvieira.xmuks.core.database.SyncMetaEntity
import pt.aguiarvieira.xmuks.core.database.TopLevelSpaceEntity
import pt.aguiarvieira.xmuks.core.database.XmuksDatabase
import pt.aguiarvieira.xmuks.core.network.ResumePoint
import pt.aguiarvieira.xmuks.core.network.ResumeStore
import pt.aguiarvieira.xmuks.core.network.ResyncRequired
import pt.aguiarvieira.xmuks.core.protocol.AccountData
import pt.aguiarvieira.xmuks.core.protocol.Event
import pt.aguiarvieira.xmuks.core.protocol.GomuksEvent
import pt.aguiarvieira.xmuks.core.protocol.GomuksFrame
import pt.aguiarvieira.xmuks.core.protocol.InvitedRoom
import pt.aguiarvieira.xmuks.core.protocol.Room
import pt.aguiarvieira.xmuks.core.protocol.SyncComplete
import pt.aguiarvieira.xmuks.core.protocol.SyncRoom
import pt.aguiarvieira.xmuks.core.protocol.rtc.CallMemberships
import pt.aguiarvieira.xmuks.core.protocol.rtc.RtcTypes

/**
 * Applies the stream to the database — one write transaction per frame — and is the stream's
 * [ResumeStore], so where-we-are and what-we-have can never disagree.
 *
 * Freshness rules, because the cache must never show what no longer exists:
 * - Room metadata, account data content and space child lists are replaced whole, never merged.
 * - Left rooms are deleted with everything that references them.
 * - A full sync (`clear_state`) is mark-and-sweep: every row it delivers is stamped with a new
 *   generation, and at `init_complete` all older rows are deleted. Until then the catch-up timestamp
 *   stays 0, so an interrupted full sync is redone in full rather than "caught up" with holes.
 * - The data belongs to one Matrix user on one gomuks device; if the backend reports a different
 *   one, everything is wiped and a full sync forced.
 * - A full sync older than [fullResyncAfterMs] is redone anyway, as a backstop for anything a
 *   catch-up can miss.
 */
class SyncIngestor(
    private val db: XmuksDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val fullResyncAfterMs: Long = DAY_MS,
) : ResumeStore,
    AccountScoped {
    private val dao: SyncDao = db.syncDao()

    private val _stateChanged = MutableSharedFlow<String>(extraBufferCapacity = STATE_BUFFER)

    /**
     * Rooms whose state (any type, not just what we cache) a sync changed: a room info screen
     * reloads from gomuks when its room passes by.
     */
    val stateChanged: SharedFlow<String> = _stateChanged.asSharedFlow()

    suspend fun apply(frame: GomuksFrame) {
        when (val event = frame.event) {
            is GomuksEvent.ClientState -> checkIdentity(event)
            is GomuksEvent.Sync -> db.withWriteTransaction { applySync(event.sync) }
            GomuksEvent.InitComplete -> db.withWriteTransaction { finishFullSync() }
            is GomuksEvent.EventsDecrypted -> db.withWriteTransaction { applyDecrypted(event) }
            else -> Unit
        }
    }

    /**
     * The three ways to (re)connect, chosen by what we send:
     * - **Full** (A): no `last_received_event`, no `last_server_ts` — after login, an empty or
     *   interrupted cache, an identity change, pull-to-refresh, or a day since the last one.
     * - **Catch-up** (C): `last_server_ts` only — first connection of a session (cold start, back
     *   from the background). Only changed rooms are sent, however long we were away.
     * - **Resume** (B): also `last_received_event` — a stream that dropped while in the foreground.
     *   gomuks replays its buffer, or falls back to C/A by itself when it can't.
     * `run_id` and `prev_listener_id` always go along: they let gomuks release our old listener.
     */
    override suspend fun load(reconnect: Boolean): ResumePoint {
        val meta = dao.meta() ?: return ResumePoint()
        val fullSyncDue =
            meta.fullSyncInProgress || meta.lastServerTs == 0L || clock() - meta.lastFullSyncAt > fullResyncAfterMs
        return when {
            fullSyncDue -> ResumePoint(runId = meta.runId, listenerId = meta.listenerId)
            !reconnect -> ResumePoint(meta.runId, lastRequestId = 0, meta.listenerId, meta.lastServerTs)
            else -> ResumePoint(meta.runId, meta.lastRequestId, meta.listenerId, meta.lastServerTs)
        }
    }

    override suspend fun save(point: ResumePoint) {
        db.withWriteTransaction {
            if (dao.meta() == null) dao.saveMeta(SyncMetaEntity())
            dao.updateStreamPosition(point.runId, point.listenerId, point.lastRequestId)
        }
    }

    /** Our profile as the homeserver has it now (from `get_profile`). */
    suspend fun updateOwnProfile(
        userId: String,
        displayName: String?,
        avatar: String?,
    ) = dao.updateOwnProfile(userId, displayName?.takeIf { it.isNotBlank() }, avatar?.takeIf { it.isNotBlank() })

    suspend fun allAvatars(): List<String> = dao.allAvatars()

    /** The next connection will take a full snapshot and sweep (see [load]). */
    suspend fun requestFullResync() = dao.markFullSyncDue()

    override suspend fun clearAccountData() {
        db.withWriteTransaction { wipe() }
    }

    private suspend fun wipe() {
        dao.wipeRooms()
        dao.wipeSpaceEdges()
        dao.wipeTopLevelSpaces()
        dao.wipeEvents()
        dao.wipeRoomState()
        dao.wipeAccountData()
        dao.wipeInvites()
        dao.wipeBridges()
        dao.wipeCallMembers()
        dao.wipeMeta()
    }

    // --- Identity -------------------------------------------------------------------------------

    private suspend fun checkIdentity(state: GomuksEvent.ClientState) {
        val userId = state.userId ?: return
        val mismatch =
            db.withWriteTransaction {
                val meta = dao.meta() ?: SyncMetaEntity()
                val known = meta.userId != null
                val same = meta.userId == userId && meta.deviceId == state.deviceId
                val profile = { m: SyncMetaEntity ->
                    m.copy(
                        displayName =
                            state.displayname?.takeIf {
                                it.isNotBlank()
                            },
                        avatar = state.avatarUrl?.takeIf { it.isNotBlank() }
                    )
                }
                if (known && !same) {
                    wipe()
                    dao.saveMeta(profile(SyncMetaEntity(userId = userId, deviceId = state.deviceId)))
                } else {
                    dao.saveMeta(profile(meta.copy(userId = userId, deviceId = state.deviceId)))
                }
                known && !same
            }
        if (mismatch) throw ResyncRequired("gomuks now serves $userId/${state.deviceId}; cached data discarded")
    }

    // --- Sync -----------------------------------------------------------------------------------

    private suspend fun applySync(sync: SyncComplete) {
        var meta = dao.meta() ?: SyncMetaEntity()
        if (sync.clearState) {
            meta =
                meta.copy(
                    generation = meta.generation + 1,
                    fullSyncInProgress = true,
                    lastServerTs = 0,
                    pendingServerTs = 0
                )
        }
        val generation = meta.generation

        sync.topLevelSpaces?.let { ids ->
            dao.clearTopLevelSpaces()
            dao.insertTopLevelSpaces(ids.mapIndexed { i, id -> TopLevelSpaceEntity(id, i) })
        }
        dao.upsertAccountData(sync.accountData.values.map { it.toEntity(roomId = "", generation) })
        dao.upsertInvites(sync.invitedRooms.map { it.toEntity(generation) })
        sync.rooms.forEach { (roomId, room) -> applyRoom(roomId, room, generation) }
        sync.spaceEdges.forEach { (spaceId, edges) ->
            dao.clearSpaceEdges(spaceId)
            dao.insertSpaceEdges(
                edges.map { SpaceEdgeEntity(spaceId, it.childId, it.order, it.suggested, it.canonical) },
            )
        }
        if (sync.leftRooms.isNotEmpty()) deleteRooms(sync.leftRooms)
        dao.pruneEvents()

        meta =
            if (meta.fullSyncInProgress) {
                meta.copy(pendingServerTs = maxOf(meta.pendingServerTs, sync.serverTimestamp))
            } else {
                meta.copy(lastServerTs = maxOf(meta.lastServerTs, sync.serverTimestamp))
            }
        dao.saveMeta(meta)
    }

    private suspend fun applyRoom(
        roomId: String,
        room: SyncRoom,
        generation: Long,
    ) {
        val meta = room.meta
        if (meta != null) {
            dao.upsertRooms(listOf(meta.toEntity(generation)))
            dao.deleteInvite(roomId) // joined (here or elsewhere): no longer an invite
        } else if (!dao.roomExists(roomId)) {
            return // e.g. catch-up account data for a room we don't have; nothing to hang it on
        }
        // Persist only what the room list reads after a restart: the preview event, the member
        // events of senders (per-room names), and newer copies of events we already hold (e.g. an
        // edited or redacted preview). Timelines stay in memory (TimelineStore); receipts too.
        if (room.state.isNotEmpty()) _stateChanged.tryEmit(roomId)
        // A bridge came, went or changed: the room is checked again (the scan picks it up).
        if (room.state.keys.any { it in BRIDGE_TYPES }) dao.forgetBridge(roomId)
        val members = room.state[MEMBER].orEmpty()
        val wanted =
            buildSet {
                meta?.previewEventRowId?.takeIf { it != 0L }?.let(::add)
                addAll(members.values)
                addAll(dao.existingEvents(room.events.map { it.rowId }))
            }
        dao.upsertEvents(room.events.filter { it.rowId in wanted }.map { it.toEntity() })
        dao.upsertState(members.map { (userId, rowId) -> RoomStateEntity(roomId, MEMBER, userId, rowId) })
        dao.upsertAccountData(room.accountData.values.map { it.toEntity(roomId, generation) })
        applyCallMembers(roomId, room)
    }

    /** Call memberships: legacy ones when the sync says they're current state, sticky ones as they come. */
    private suspend fun applyCallMembers(
        roomId: String,
        room: SyncRoom,
    ) {
        val currentLegacy =
            room.state[RtcTypes.LEGACY_MEMBER]
                ?.values
                ?.toSet()
                .orEmpty()
        for (event in room.events) {
            val type = event.effectiveType
            val relevant =
                (type == RtcTypes.LEGACY_MEMBER && event.rowId in currentLegacy) || type == RtcTypes.STICKY_MEMBER
            if (relevant) recordCallMember(dao, roomId, event)
        }
    }

    private suspend fun applyDecrypted(event: GomuksEvent.EventsDecrypted) {
        if (!dao.roomExists(event.roomId)) return
        if (event.previewEventRowId !=
            0L
        ) {
            dao.updatePreview(event.roomId, event.previewEventRowId, event.sortingTimestamp)
        }
        val wanted = dao.existingEvents(event.events.map { it.rowId }).toSet() + event.previewEventRowId
        dao.upsertEvents(event.events.filter { it.rowId in wanted }.map { it.toEntity() })
        dao.pruneEvents()
    }

    /** At init_complete of a full sync: delete everything the snapshot didn't contain. */
    private suspend fun finishFullSync() {
        val meta = dao.meta() ?: return
        if (!meta.fullSyncInProgress) return
        val stale = dao.roomsOlderThan(meta.generation)
        if (stale.isNotEmpty()) deleteRooms(stale)
        dao.sweepGlobalAccountData(meta.generation)
        dao.sweepInvites(meta.generation)
        dao.saveMeta(
            meta.copy(
                fullSyncInProgress = false,
                lastServerTs = meta.pendingServerTs,
                pendingServerTs = 0,
                lastFullSyncAt = clock(),
            ),
        )
    }

    private suspend fun deleteRooms(roomIds: List<String>) {
        roomIds.chunked(SQL_VARIABLE_CHUNK).forEach { ids ->
            dao.deleteEventsOf(ids)
            dao.deleteStateOf(ids)
            dao.deleteCallMembersOf(ids)
            dao.deleteAccountDataOf(ids)
            dao.deleteInvites(ids)
            dao.deleteEdgesFrom(ids)
            dao.deleteTopLevel(ids)
            dao.deleteRooms(ids)
        }
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val STATE_BUFFER = 64
        const val MEMBER = "m.room.member"

        /** Stay well under SQLite's bound-parameter limit. */
        const val SQL_VARIABLE_CHUNK = 500
    }
}

/**
 * Records one call membership event (join or leave) for [roomId]. Legacy state always applies; a
 * sticky event only when it's no older than what its key holds (they can arrive out of order).
 */
internal suspend fun recordCallMember(
    dao: SyncDao,
    roomId: String,
    event: Event,
) {
    val key = CallMemberships.keyOf(event) ?: return
    val sticky = event.effectiveType == RtcTypes.STICKY_MEMBER
    if (sticky && (dao.callMemberTs(roomId, key) ?: Long.MIN_VALUE) > event.timestamp) return
    val membership = if (CallMemberships.isLeave(event)) null else CallMemberships.parse(event)
    if (membership == null) {
        dao.deleteCallMember(roomId, key)
        return
    }
    dao.upsertCallMember(
        CallMemberEntity(
            roomId = roomId,
            key = key,
            userId = membership.userId,
            deviceId = membership.deviceId,
            eventId = membership.eventId,
            intent = membership.intent,
            sticky = sticky,
            createdTs = membership.createdTs,
            expiresAt = membership.expiresAt,
            eventTs = event.timestamp,
        ),
    )
}

private fun Room.toEntity(generation: Long) =
    RoomEntity(
        roomId = roomId,
        name = name?.takeIf { it.isNotEmpty() },
        nameQuality = nameQuality,
        avatar = avatar?.takeIf { it.isNotEmpty() },
        explicitAvatar = explicitAvatar,
        topic = topic?.takeIf { it.isNotEmpty() },
        canonicalAlias = canonicalAlias?.takeIf { it.isNotEmpty() },
        dmUserId = dmUserId,
        roomType = roomType,
        isSpace = isSpace,
        encrypted = encryptionEvent != null,
        replacementRoom = tombstone?.string("replacement_room"),
        heroes = lazyLoadSummary?.heroes.orEmpty().joinToString("\n"),
        joinedMembers = lazyLoadSummary?.joinedMemberCount,
        invitedMembers = lazyLoadSummary?.invitedMemberCount,
        hasMemberList = hasMemberList,
        previewEventRowId = previewEventRowId,
        sortingTs = sortingTimestamp,
        unreadHighlights = unreadHighlights,
        unreadNotifications = unreadNotifications,
        unreadMessages = unreadMessages,
        markedUnread = markedUnread == true,
        generation = generation,
    )

internal fun Event.toEntity() =
    EventEntity(
        rowId = rowId,
        roomId = roomId,
        eventId = eventId,
        sender = sender,
        type = effectiveType,
        stateKey = stateKey,
        timestamp = timestamp,
        content = effectiveContent.toString(),
        unsigned = unsigned?.toString(),
        previewText = localContent?.previewText?.takeIf { it.isNotBlank() } ?: galleryPreview(effectiveContent),
        previewHtml = previewHtmlOf(effectiveContent, localContent),
        relatesTo = relatesTo,
        relationType = relationType,
        redactedBy = redactedBy,
        reactions = reactions?.let { r -> JsonObject(r.mapValues { JsonPrimitive(it.value) }).toString() },
        lastEditRowId = lastEditRowId?.takeIf { it != 0L },
        transactionId = transactionId,
        sendError = sendError,
        decryptionError = decryptionError,
    )

private fun AccountData.toEntity(
    roomId: String,
    generation: Long,
) = AccountDataEntity(roomId, type, content.toString(), generation)

/** Pulls display bits out of the stripped invite state. */
private fun InvitedRoom.toEntity(generation: Long): InvitedRoomEntity {
    fun stateOf(type: String) = inviteState.firstOrNull { it.string("type") == type }?.get("content")?.jsonObject
    val member =
        inviteState.lastOrNull {
            it.string("type") == "m.room.member" &&
                it.content()?.string("membership") == "invite"
        }
    return InvitedRoomEntity(
        roomId = roomId,
        createdAt = createdAt,
        name = stateOf("m.room.name")?.string("name"),
        avatar = stateOf("m.room.avatar")?.string("url"),
        inviter = member?.string("sender"),
        isDirect = (member?.content()?.get("is_direct") as? JsonPrimitive)?.booleanOrNull == true,
        inviteState = inviteState.toString(),
        generation = generation,
    )
}

private fun JsonObject.content() = get("content") as? JsonObject

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }

/** State event types a bridge describes itself with. */
private val BRIDGE_TYPES = setOf("m.bridge", "uk.half-shot.bridge")
