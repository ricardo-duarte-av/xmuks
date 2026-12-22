package pt.aguiarvieira.xmuks.core.database

import androidx.room3.Dao
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

data class CacheCounts(
    val rooms: Int,
    val spaces: Int,
    val dms: Int,
    val topLevelSpaces: Int,
    val invites: Int,
)

/** A room as the room list shows it: metadata plus its preview event and the preview sender's name. */
data class RoomSummaryRow(
    val roomId: String,
    val name: String?,
    val avatar: String?,
    val dmUserId: String?,
    val isSpace: Boolean,
    val encrypted: Boolean,
    /** The room it was upgraded to, if it has been (tombstoned). */
    val replacementRoom: String? = null,
    val sortingTs: Long,
    val unreadMessages: Int,
    val unreadNotifications: Int,
    val unreadHighlights: Int,
    val markedUnread: Boolean,
    val previewText: String?,
    val previewHtml: String? = null,
    val previewType: String?,
    val previewSender: String?,
    /** The sender's current display name in this room, from member state (so renames apply at once). */
    val previewSenderName: String?,
    val previewTs: Long?,
    /** The network the room is bridged to, and its logo (`mxc://`); null when not (or not known). */
    val bridgeProtocol: String? = null,
    val bridgeAvatar: String? = null,
    /** Tagged `m.lowpriority`: with gomuks' mute_low_priority, its plain unread count doesn't show. */
    val lowPriority: Boolean = false,
    /** Tagged `m.favourite`: its tag's `order` (0 without one, as gomuks web takes it); null when not a favourite. */
    val favouriteOrder: Double? = null,
    /** How [name] came to be (gomuks' name quality): 0 none, 1 from the members, 2 an alias, 3 the room's own. */
    val nameQuality: Int = 0,
    /** [avatar] is the room's own, not taken from the other person in a DM. */
    val explicitAvatar: Boolean = false,
)

/**
 * A space with unread totals over every room below it (subspaces included, each room counted once).
 * The totals are *room counts*: rooms with any unread, rooms needing attention (notifying or
 * mentioning), and rooms with a mention.
 */
data class SpaceSummaryRow(
    val roomId: String,
    val name: String?,
    val avatar: String?,
    val rooms: Int,
    val unreadRooms: Int,
    val unreadNotifications: Int,
    val unreadHighlights: Int,
)

/** Unread room counts for one bottom-bar tab (same meaning as [SpaceSummaryRow]'s totals). */
data class TabUnreadRow(
    val unreadRooms: Int,
    val notifyingRooms: Int,
    val mentionRooms: Int,
)

data class OwnProfileRow(
    val userId: String?,
    val displayName: String?,
    val avatar: String?,
)

/** A member event we hold for a room (display name / avatar are in [content]). */
data class MemberRow(
    val userId: String,
    val content: String,
)

/** Read side. Everything is a Flow: screens re-render whenever a sync transaction commits. */
@Dao
interface RoomListDao {
    @Query(
        """
        SELECT
            (SELECT COUNT(*) FROM rooms WHERE isSpace = 0) AS rooms,
            (SELECT COUNT(*) FROM rooms WHERE isSpace = 1) AS spaces,
            (SELECT COUNT(*) FROM rooms WHERE dmUserId IS NOT NULL) AS dms,
            (SELECT COUNT(*) FROM top_level_spaces) AS topLevelSpaces,
            (SELECT COUNT(*) FROM invited_rooms) AS invites
        """,
    )
    fun counts(): Flow<CacheCounts>

    @Query("SELECT * FROM invited_rooms ORDER BY createdAt DESC")
    fun invites(): Flow<List<InvitedRoomEntity>>

    @Query("SELECT * FROM invited_rooms WHERE roomId = :roomId")
    fun invite(roomId: String): Flow<InvitedRoomEntity?>

    @Query("SELECT * FROM sync_meta WHERE id = 0")
    fun meta(): Flow<SyncMetaEntity?>

    @Query("SELECT userId, displayName, avatar FROM sync_meta WHERE id = 0")
    fun ownProfile(): Flow<OwnProfileRow?>

    @Query("SELECT * FROM rooms WHERE roomId = :roomId")
    fun room(roomId: String): Flow<RoomEntity?>

    @Query("SELECT * FROM rooms ORDER BY sortingTs DESC")
    fun roomsByRecency(): Flow<List<RoomEntity>>

    @Query("SELECT r.* FROM top_level_spaces t JOIN rooms r ON r.roomId = t.roomId ORDER BY t.position")
    fun topLevelSpaces(): Flow<List<RoomEntity>>

    /** A space's joined children, in the space's own order (`order`, then room ID, as per the spec). */
    @Query(
        """
        SELECT r.* FROM space_edges e JOIN rooms r ON r.roomId = e.childId
        WHERE e.spaceId = :spaceId
        ORDER BY CASE WHEN e."order" = '' THEN 1 ELSE 0 END, e."order", r.roomId
        """,
    )
    fun spaceChildren(spaceId: String): Flow<List<RoomEntity>>

    /** Every space's children, as gomuks last sent them (rooms we're not in included). */
    @Query("SELECT * FROM space_edges")
    fun spaceEdges(): Flow<List<SpaceEdgeEntity>>

    /** Every joined non-space room, DMs included, most recent first. */
    @Query(
        """
        SELECT r.roomId, r.name, r.avatar, r.dmUserId, r.isSpace, r.encrypted, r.replacementRoom, r.sortingTs,
            r.nameQuality, r.explicitAvatar,
            r.unreadMessages, r.unreadNotifications, r.unreadHighlights, r.markedUnread,
            e.previewText AS previewText, e.previewHtml AS previewHtml,
            e.type AS previewType, e.sender AS previewSender, e.timestamp AS previewTs,
            (SELECT json_extract(m.content, '$.displayname') FROM room_state s JOIN events m ON m.rowId = s.eventRowId
             WHERE s.roomId = r.roomId AND s.type = 'm.room.member' AND s.stateKey = e.sender) AS previewSenderName,
            b.protocol AS bridgeProtocol, b.avatar AS bridgeAvatar, $LOW_PRIORITY AS lowPriority,
            $FAVOURITE_ORDER AS favouriteOrder
        FROM rooms r LEFT JOIN events e ON e.rowId = r.previewEventRowId
            LEFT JOIN room_bridges b ON b.roomId = r.roomId
        WHERE r.isSpace = 0
        ORDER BY r.sortingTs DESC
        """
    )
    fun chats(): Flow<List<RoomSummaryRow>>

    @Query(
        """
        SELECT r.roomId, r.name, r.avatar, r.dmUserId, r.isSpace, r.encrypted, r.replacementRoom, r.sortingTs,
            r.nameQuality, r.explicitAvatar,
            r.unreadMessages, r.unreadNotifications, r.unreadHighlights, r.markedUnread,
            e.previewText AS previewText, e.previewHtml AS previewHtml,
            e.type AS previewType, e.sender AS previewSender, e.timestamp AS previewTs,
            (SELECT json_extract(m.content, '$.displayname') FROM room_state s JOIN events m ON m.rowId = s.eventRowId
             WHERE s.roomId = r.roomId AND s.type = 'm.room.member' AND s.stateKey = e.sender) AS previewSenderName,
            b.protocol AS bridgeProtocol, b.avatar AS bridgeAvatar, $LOW_PRIORITY AS lowPriority,
            $FAVOURITE_ORDER AS favouriteOrder
        FROM rooms r LEFT JOIN events e ON e.rowId = r.previewEventRowId
            LEFT JOIN room_bridges b ON b.roomId = r.roomId
        WHERE r.dmUserId IS NOT NULL AND r.isSpace = 0
        ORDER BY r.sortingTs DESC
        """
    )
    fun directMessages(): Flow<List<RoomSummaryRow>>

    /**
     * Rooms anywhere below [spaceId] (through subspaces, cycle-safe via UNION), most recent first.
     * Only joined rooms appear: edges to rooms we're not in join to nothing.
     */
    @Query(
        """
        WITH RECURSIVE tree(id) AS (
            SELECT childId FROM space_edges WHERE spaceId = :spaceId
            UNION
            SELECT e.childId FROM space_edges e JOIN tree t ON e.spaceId = t.id
        )
        SELECT r.roomId, r.name, r.avatar, r.dmUserId, r.isSpace, r.encrypted, r.replacementRoom, r.sortingTs,
            r.nameQuality, r.explicitAvatar,
            r.unreadMessages, r.unreadNotifications, r.unreadHighlights, r.markedUnread,
            e.previewText AS previewText, e.previewHtml AS previewHtml,
            e.type AS previewType, e.sender AS previewSender, e.timestamp AS previewTs,
            (SELECT json_extract(m.content, '$.displayname') FROM room_state s JOIN events m ON m.rowId = s.eventRowId
             WHERE s.roomId = r.roomId AND s.type = 'm.room.member' AND s.stateKey = e.sender) AS previewSenderName,
            b.protocol AS bridgeProtocol, b.avatar AS bridgeAvatar, $LOW_PRIORITY AS lowPriority,
            $FAVOURITE_ORDER AS favouriteOrder
        FROM rooms r LEFT JOIN events e ON e.rowId = r.previewEventRowId
            LEFT JOIN room_bridges b ON b.roomId = r.roomId
        WHERE r.isSpace = 0 AND r.roomId IN (SELECT id FROM tree)
        ORDER BY r.sortingTs DESC
        """
    )
    fun roomsInSpace(spaceId: String): Flow<List<RoomSummaryRow>>

    /** Joined subspaces directly under [spaceId], in the space's order. */
    @Query(
        """
        SELECT r.* FROM space_edges e JOIN rooms r ON r.roomId = e.childId
        WHERE e.spaceId = :spaceId AND r.isSpace = 1
        ORDER BY CASE WHEN e."order" = '' THEN 1 ELSE 0 END, e."order", r.roomId
        """
    )
    fun subspaces(spaceId: String): Flow<List<RoomEntity>>

    /** Top-level spaces in gomuks' order, each with unread totals over all rooms below it. */
    @Query(
        """
        WITH RECURSIVE tree(root, id) AS (
            SELECT roomId, roomId FROM top_level_spaces
            UNION
            SELECT t.root, e.childId FROM tree t JOIN space_edges e ON e.spaceId = t.id
        ),
        totals AS (
            SELECT t.root AS root,
                COUNT(r.roomId) AS rooms,
                SUM(CASE WHEN $UNREAD THEN 1 ELSE 0 END) AS unreadRooms,
                SUM(CASE WHEN r.unreadNotifications > 0 OR r.unreadHighlights > 0 OR $DM_MENTION THEN 1 ELSE 0 END) AS unreadNotifications,
                SUM(CASE WHEN r.unreadHighlights > 0 OR $DM_MENTION THEN 1 ELSE 0 END) AS unreadHighlights
            FROM tree t JOIN rooms r ON r.roomId = t.id AND r.isSpace = 0
            GROUP BY t.root
        )
        SELECT s.roomId, s.name, s.avatar,
            COALESCE(x.rooms, 0) AS rooms, COALESCE(x.unreadRooms, 0) AS unreadRooms,
            COALESCE(x.unreadNotifications, 0) AS unreadNotifications,
            COALESCE(x.unreadHighlights, 0) AS unreadHighlights
        FROM top_level_spaces p JOIN rooms s ON s.roomId = p.roomId LEFT JOIN totals x ON x.root = p.roomId
        ORDER BY p.position
        """
    )
    fun topLevelSpaceSummaries(
        muteLowPriority: Boolean,
        dmMentions: Boolean,
    ): Flow<List<SpaceSummaryRow>>

    @Query(
        """
        SELECT r.roomId, r.name, r.avatar, r.dmUserId, r.isSpace, r.encrypted, r.replacementRoom, r.sortingTs,
            r.nameQuality, r.explicitAvatar,
            r.unreadMessages, r.unreadNotifications, r.unreadHighlights, r.markedUnread,
            e.previewText AS previewText, e.previewHtml AS previewHtml,
            e.type AS previewType, e.sender AS previewSender, e.timestamp AS previewTs,
            (SELECT json_extract(m.content, '$.displayname') FROM room_state s JOIN events m ON m.rowId = s.eventRowId
             WHERE s.roomId = r.roomId AND s.type = 'm.room.member' AND s.stateKey = e.sender) AS previewSenderName,
            b.protocol AS bridgeProtocol, b.avatar AS bridgeAvatar, $LOW_PRIORITY AS lowPriority,
            $FAVOURITE_ORDER AS favouriteOrder
        FROM rooms r LEFT JOIN events e ON e.rowId = r.previewEventRowId
            LEFT JOIN room_bridges b ON b.roomId = r.roomId
        WHERE r.roomId = :roomId
        """
    )
    fun roomSummary(roomId: String): Flow<RoomSummaryRow?>

    /** Those of [roomIds] we're in, most recently active first. */
    @Query(
        """
        SELECT r.roomId, r.name, r.avatar, r.dmUserId, r.isSpace, r.encrypted, r.replacementRoom, r.sortingTs,
            r.nameQuality, r.explicitAvatar,
            r.unreadMessages, r.unreadNotifications, r.unreadHighlights, r.markedUnread,
            e.previewText AS previewText, e.previewHtml AS previewHtml,
            e.type AS previewType, e.sender AS previewSender, e.timestamp AS previewTs,
            (SELECT json_extract(m.content, '$.displayname') FROM room_state s JOIN events m ON m.rowId = s.eventRowId
             WHERE s.roomId = r.roomId AND s.type = 'm.room.member' AND s.stateKey = e.sender) AS previewSenderName,
            b.protocol AS bridgeProtocol, b.avatar AS bridgeAvatar, $LOW_PRIORITY AS lowPriority,
            $FAVOURITE_ORDER AS favouriteOrder
        FROM rooms r LEFT JOIN events e ON e.rowId = r.previewEventRowId
            LEFT JOIN room_bridges b ON b.roomId = r.roomId
        WHERE r.roomId IN (:roomIds)
        ORDER BY r.sortingTs DESC
        """
    )
    suspend fun roomSummaries(roomIds: List<String>): List<RoomSummaryRow>

    @Query(
        """
        SELECT
            COALESCE(SUM(CASE WHEN $UNREAD THEN 1 ELSE 0 END), 0) AS unreadRooms,
            COALESCE(SUM(CASE WHEN unreadNotifications > 0 OR unreadHighlights > 0 OR $DM_MENTION THEN 1 ELSE 0 END), 0) AS notifyingRooms,
            COALESCE(SUM(CASE WHEN unreadHighlights > 0 OR $DM_MENTION THEN 1 ELSE 0 END), 0) AS mentionRooms
        FROM rooms r WHERE isSpace = 0 AND (:dmsOnly = 0 OR dmUserId IS NOT NULL)
        """
    )
    fun tabUnread(
        dmsOnly: Boolean,
        muteLowPriority: Boolean,
        dmMentions: Boolean,
    ): Flow<TabUnreadRow>

    /** Unread room counts over every room reachable from a top-level space, each counted once. */
    @Query(
        """
        WITH RECURSIVE tree(id) AS (
            SELECT roomId FROM top_level_spaces
            UNION
            SELECT e.childId FROM space_edges e JOIN tree t ON e.spaceId = t.id
        )
        SELECT
            COALESCE(SUM(CASE WHEN $UNREAD THEN 1 ELSE 0 END), 0) AS unreadRooms,
            COALESCE(SUM(CASE WHEN unreadNotifications > 0 OR unreadHighlights > 0 OR $DM_MENTION THEN 1 ELSE 0 END), 0) AS notifyingRooms,
            COALESCE(SUM(CASE WHEN unreadHighlights > 0 OR $DM_MENTION THEN 1 ELSE 0 END), 0) AS mentionRooms
        FROM rooms r WHERE isSpace = 0 AND roomId IN (SELECT id FROM tree)
        """
    )
    fun spacesTabUnread(
        muteLowPriority: Boolean,
        dmMentions: Boolean,
    ): Flow<TabUnreadRow>

    /** Member events we already hold for [roomId] (preview senders): the seed for sender names. */
    @Query(
        """
        SELECT s.stateKey AS userId, e.content AS content FROM room_state s JOIN events e ON e.rowId = s.eventRowId
        WHERE s.roomId = :roomId AND s.type = 'm.room.member'
        """,
    )
    suspend fun memberEvents(roomId: String): List<MemberRow>

    /** The most recently active of [roomIds] that we're in. */
    @Query("SELECT roomId FROM rooms WHERE roomId IN (:roomIds) ORDER BY sortingTs DESC LIMIT 1")
    suspend fun latestJoined(roomIds: List<String>): String?

    /** A room gomuks considers our DM with [userId], most recent first. */
    @Query("SELECT roomId FROM rooms WHERE dmUserId = :userId ORDER BY sortingTs DESC LIMIT 1")
    suspend fun dmWith(userId: String): String?

    @Query("SELECT content FROM account_data WHERE roomId = :roomId AND type = 'm.fully_read'")
    fun fullyRead(roomId: String): Flow<String?>

    /** The event the room list previews (its newest shown one): what "mark read" marks read up to. */
    @Query("SELECT e.eventId FROM rooms r JOIN events e ON e.rowId = r.previewEventRowId WHERE r.roomId = :roomId")
    suspend fun previewEventId(roomId: String): String?

    /** One account data event's content ([roomId] "" = global), live. */
    @Query("SELECT content FROM account_data WHERE roomId = :roomId AND type = :type")
    fun accountData(
        roomId: String,
        type: String,
    ): Flow<String?>

    /** Every live call member, everywhere (expiry is the caller's to apply: it moves with time). */
    @Query("SELECT * FROM call_members")
    fun callMembers(): Flow<List<CallMemberEntity>>

    @Query("SELECT * FROM call_members WHERE roomId = :roomId")
    fun callMembers(roomId: String): Flow<List<CallMemberEntity>>
}

/** Room `r` is tagged low priority (its `m.tag` room account data). */
private const val LOW_PRIORITY =
    "EXISTS (SELECT 1 FROM account_data a WHERE a.roomId = r.roomId AND a.type = 'm.tag'" +
        " AND json_extract(a.content, '\$.tags.\"m.lowpriority\"') IS NOT NULL)"

/**
 * Room `r`'s `m.favourite` tag order, NULL when it isn't a favourite. An order missing or not a
 * number counts as 0, as gomuks web's `+order || 0` does.
 */
private const val FAVOURITE_ORDER =
    "(SELECT COALESCE(CAST(json_extract(a.content, '\$.tags.\"m.favourite\".order') AS REAL), 0)" +
        " FROM account_data a WHERE a.roomId = r.roomId AND a.type = 'm.tag'" +
        " AND json_extract(a.content, '\$.tags.\"m.favourite\"') IS NOT NULL)"

/**
 * Room `r` counts as unread in totals: unread messages (not in a low-priority room while the query's
 * `:muteLowPriority` is set, as gomuks web does), anything notifying or mentioning (whatever the
 * room's priority), or marked unread.
 */
private const val UNREAD =
    "((r.unreadMessages > 0 AND NOT (:muteLowPriority AND $LOW_PRIORITY))" +
        " OR r.unreadNotifications > 0 OR r.unreadHighlights > 0 OR r.markedUnread)"

/** Room `r` is a DM with unread messages while the query's `:dmMentions` is set: it counts as a mention. */
private const val DM_MENTION =
    "(:dmMentions AND r.dmUserId IS NOT NULL AND r.unreadMessages > 0 AND NOT (:muteLowPriority AND $LOW_PRIORITY))"
