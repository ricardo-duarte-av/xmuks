package pt.aguiarvieira.xmuks.core.data.rooms

/**
 * How loud a room's unread state is. For aggregates (a space, a tab) the fields count *rooms*:
 * rooms with anything unread, rooms needing attention (notifying or mentioning), rooms mentioning us.
 */
data class Unread(
    val messages: Int = 0,
    val notifications: Int = 0,
    val highlights: Int = 0,
    val marked: Boolean = false,
) {
    val any: Boolean get() = messages > 0 || notifications > 0 || highlights > 0 || marked
}

data class RoomSummary(
    val roomId: String,
    val name: String,
    /** Ready-to-load avatar thumbnail URL, or null for the initials fallback. */
    val avatarUrl: String?,
    val isDirect: Boolean,
    val encrypted: Boolean,
    /** Who sent the preview: a display name, "You" is signalled by [previewFromMe]. */
    val previewSender: String?,
    val previewFromMe: Boolean,
    val preview: Preview,
    /** When the room last had activity (gomuks' sorting timestamp). */
    val timestamp: Long,
    val unread: Unread,
    /** The avatar itself (for the full-size viewer); [avatarUrl] is its thumbnail. */
    val avatarMxc: String? = null,
    /** The network the room is bridged to (null if none, or not known yet)… */
    val bridgeProtocol: String? = null,
    /** …and its logo, ready to load as a thumbnail. */
    val bridgeAvatarUrl: String? = null,
    /** A call is going on in the room. */
    val call: CallBadge? = null,
    /** The other person, in a DM. */
    val dmUserId: String? = null,
    /** The room was upgraded (tombstoned): talk has moved on to another room. */
    val replaced: Boolean = false,
    /** Tagged `m.lowpriority`. */
    val lowPriority: Boolean = false,
    /** Tagged `m.favourite`: its tag's order (0 without one); null when not a favourite. */
    val favouriteOrder: Double? = null,
    /** Set not to notify for every message (`m.push_rules`): filled in by the room lists. */
    val muted: Boolean = false,
)

/** What kind of call a room has going on, for its badge. */
enum class CallBadge { Voice, Video }

/** What the room list shows under the room name. */
sealed interface Preview {
    data class Text(
        val text: String,
        /** [text] as the sender formatted it (sanitised HTML); null when it is plain. */
        val html: String? = null,
    ) : Preview

    data object Sticker : Preview

    data object Encrypted : Preview

    data object None : Preview
}

/** Badges for the bottom bar. */
data class TabBadges(
    val chats: Unread = Unread(),
    val dms: Unread = Unread(),
    val spaces: Unread = Unread(),
)

data class SpaceSummary(
    val roomId: String,
    val name: String,
    val avatarUrl: String?,
    val rooms: Int,
    val unread: Unread,
)

/** The logged-in user as the homeserver describes them. */
data class OwnProfile(
    val userId: String,
    val displayName: String,
    /** The avatar's thumbnail. */
    val avatarUrl: String?,
    /** The avatar's original, for showing it large: thumbnails are still frames of an animated one. */
    val fullAvatarUrl: String? = null,
)
