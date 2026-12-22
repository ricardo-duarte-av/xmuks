package pt.aguiarvieira.xmuks.core.data.rooms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import pt.aguiarvieira.xmuks.core.data.media.MediaUrls
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.profile.shownName
import pt.aguiarvieira.xmuks.core.database.RoomEntity
import pt.aguiarvieira.xmuks.core.database.RoomSummaryRow
import pt.aguiarvieira.xmuks.core.database.SpaceSummaryRow
import pt.aguiarvieira.xmuks.core.database.TabUnreadRow
import pt.aguiarvieira.xmuks.core.database.XmuksDatabase

/**
 * Room-list data straight from the database: every emission reflects the last committed sync.
 * With [muteLowPriority] (gomuks' mute_low_priority preference), low-priority rooms' plain unread
 * messages count nowhere (their row, spaces, tabs), as in gomuks web; notifications, mentions and
 * marked-unread still do. With [dmMentions] (xmuks' own), a DM's unread messages count as
 * mentions, there and in spaces and tabs. Visual only: notifications aren't touched.
 */
class RoomListRepository(
    database: XmuksDatabase,
    private val media: MediaUrls,
    muteLowPriority: Flow<Boolean> = flowOf(false),
    dmMentions: Flow<Boolean> = flowOf(false),
    /** The names and avatars we gave people: preview senders, and DMs without their own. */
    private val overrides: Flow<ProfileOverrides> = flowOf(ProfileOverrides.NONE),
) {
    private val dao = database.roomListDao()
    private val rules: Flow<UnreadRules> = combine(muteLowPriority, dmMentions, ::UnreadRules).distinctUntilChanged()
    private val me: Flow<String?> = dao.meta().map { it?.userId }.distinctUntilChanged()

    fun ownProfile(): Flow<OwnProfile?> =
        dao
            .ownProfile()
            .map { row ->
                val userId = row?.userId ?: return@map null
                OwnProfile(
                    userId,
                    row.displayName ?: localpart(userId),
                    media.avatar(row.avatar),
                    media.full(row.avatar)
                )
            }.distinctUntilChanged()

    fun chats(): Flow<List<RoomSummary>> = rooms(dao.chats())

    @OptIn(ExperimentalCoroutinesApi::class)
    fun tabBadges(): Flow<TabBadges> =
        rules
            .flatMapLatest { (mute, dm) ->
                combine(
                    dao.tabUnread(dmsOnly = false, muteLowPriority = mute, dmMentions = dm),
                    dao.tabUnread(dmsOnly = true, muteLowPriority = mute, dmMentions = dm),
                    dao.spacesTabUnread(mute, dm),
                ) { chats, dms, spaces ->
                    TabBadges(chats.toUnread(), dms.toUnread(), spaces.toUnread())
                }
            }.distinctUntilChanged()
            .throttleLatest(UI_THROTTLE_MS)
            .flowOn(Dispatchers.Default)

    private fun TabUnreadRow.toUnread() = Unread(unreadRooms, notifyingRooms, mentionRooms)

    fun directMessages(): Flow<List<RoomSummary>> = rooms(dao.directMessages())

    fun roomsInSpace(spaceId: String): Flow<List<RoomSummary>> = rooms(dao.roomsInSpace(spaceId))

    fun room(roomId: String): Flow<RoomSummary?> =
        combine(
            dao.roomSummary(roomId),
            me,
            callRooms,
            rules,
            overrides,
        ) { row, me, calls, rules, renamed -> row?.toSummary(me, rules, renamed)?.copy(call = calls[roomId]) }

    /** Rooms with a call going on (expiry checked whenever the list changes anyway). */
    private val callRooms: Flow<Map<String, CallBadge>> =
        dao
            .callMembers()
            .map { rows ->
                val now = System.currentTimeMillis()
                rows
                    .filter { it.expiresAt > now }
                    .groupBy { it.roomId }
                    .mapValues { (_, members) ->
                        if (members.any { it.intent == "video" }) CallBadge.Video else CallBadge.Voice
                    }
            }.distinctUntilChanged()

    /** Those of [roomIds] we're in (once, not live), most recently active first. */
    suspend fun rooms(roomIds: List<String>): List<RoomSummary> {
        val ownId = me.first()
        val current = rules.first()
        val renamed = overrides.first()
        // SQLite caps a query's parameters: a long list goes in slices.
        return roomIds
            .chunked(MAX_IDS_PER_QUERY)
            .flatMap { dao.roomSummaries(it) }
            .sortedByDescending { it.sortingTs }
            .map { it.toSummary(ownId, current, renamed) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun topLevelSpaces(): Flow<List<SpaceSummary>> =
        rules.flatMapLatest { (mute, dm) ->
            dao.topLevelSpaceSummaries(mute, dm).map { rows -> rows.map { it.toSummary() } }
        }

    fun subspaces(spaceId: String): Flow<List<SpaceSummary>> =
        dao.subspaces(spaceId).map { rows -> rows.map { it.toSpaceSummary() } }

    fun space(spaceId: String): Flow<SpaceSummary?> = dao.room(spaceId).map { it?.toSpaceSummary() }

    /**
     * Busy accounts commit several syncs a second, each invalidating these queries. Map off the main
     * thread, drop identical results, and emit at most every [UI_THROTTLE_MS] (always the latest).
     */
    private fun rooms(source: Flow<List<RoomSummaryRow>>) =
        combine(source, me, callRooms, rules, overrides) { rows, me, calls, rules, renamed ->
            rows.map { it.toSummary(me, rules, renamed).copy(call = calls[it.roomId]) }
        }.distinctUntilChanged()
            .throttleLatest(UI_THROTTLE_MS)
            .flowOn(Dispatchers.Default)

    private fun RoomSummaryRow.toSummary(
        me: String?,
        rules: UnreadRules,
        overrides: ProfileOverrides,
    ): RoomSummary {
        val shownAvatar = overrides.dmAvatar(dmUserId, avatar, explicitAvatar)
        val messages = if (rules.muteLowPriority && lowPriority) 0 else unreadMessages
        val dmMention = rules.dmMentions && dmUserId != null && messages > 0
        return RoomSummary(
            roomId = roomId,
            name = overrides.dmName(dmUserId, name, nameQuality) ?: roomId,
            avatarUrl = media.avatar(shownAvatar),
            avatarMxc = shownAvatar,
            isDirect = dmUserId != null,
            dmUserId = dmUserId,
            encrypted = encrypted,
            replaced = replacementRoom != null,
            // Without the sender's member state, `@alice:example.org` reads better as `alice`.
            previewSender = previewSender?.let { overrides.shownName(it, previewSenderName) },
            previewFromMe = previewSender != null && previewSender == me,
            preview =
                when {
                    previewType == null -> Preview.None
                    previewType == "m.sticker" -> Preview.Sticker
                    previewType == "m.room.encrypted" -> Preview.Encrypted
                    !previewText.isNullOrBlank() -> Preview.Text(previewText!!, previewHtml)
                    else -> Preview.None
                },
            timestamp = maxOf(sortingTs, previewTs ?: 0),
            unread =
                Unread(
                    messages,
                    unreadNotifications,
                    if (dmMention) maxOf(unreadHighlights, unreadNotifications, messages) else unreadHighlights,
                    markedUnread,
                ),
            bridgeProtocol = bridgeProtocol,
            bridgeAvatarUrl = media.avatar(bridgeAvatar),
            lowPriority = lowPriority,
            favouriteOrder = favouriteOrder,
        )
    }

    private fun SpaceSummaryRow.toSummary() =
        SpaceSummary(
            roomId = roomId,
            name = name ?: roomId,
            avatarUrl = media.avatar(avatar),
            rooms = rooms,
            unread = Unread(unreadRooms, unreadNotifications, unreadHighlights),
        )

    private fun RoomEntity.toSpaceSummary() =
        SpaceSummary(roomId, name ?: roomId, media.avatar(avatar), rooms = 0, unread = Unread())
}

/**
 * What a room with the given [name] is called: a DM that has no name of its own (gomuks made it from
 * its members) goes by what we call the other person. A name someone gave the room stays.
 */
internal fun ProfileOverrides.dmName(
    dmUserId: String?,
    name: String?,
    nameQuality: Int,
): String? =
    if (dmUserId != null && nameQuality <= NAME_FROM_MEMBERS && hasName(dmUserId)) shownName(dmUserId, null) else name

/** A room's avatar, likewise: the one we gave the other person in a DM without its own. */
internal fun ProfileOverrides.dmAvatar(
    dmUserId: String?,
    avatar: String?,
    explicit: Boolean,
): String? = if (dmUserId != null && !explicit) avatar(dmUserId, avatar) else avatar

/** gomuks' name quality for a name made from the members; an alias or a room's own name rank higher. */
private const val NAME_FROM_MEMBERS = 1

/** The preferences that change what counts as unread: see [RoomListRepository]. */
internal data class UnreadRules(
    val muteLowPriority: Boolean,
    val dmMentions: Boolean,
)

private const val UI_THROTTLE_MS = 250L
private const val MAX_IDS_PER_QUERY = 500

/** Emits the first value at once, then at most one (the latest) per [periodMs]. */
internal fun <T> Flow<T>.throttleLatest(periodMs: Long): Flow<T> =
    conflate().transform {
        emit(it)
        delay(periodMs)
    }

/** `@alice:example.org` → `alice`. */
internal fun localpart(userId: String): String = userId.removePrefix("@").substringBefore(':')
