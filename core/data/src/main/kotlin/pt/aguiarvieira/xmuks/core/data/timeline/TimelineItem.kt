package pt.aguiarvieira.xmuks.core.data.timeline

import pt.aguiarvieira.xmuks.core.data.roominfo.SendBlock
import java.time.LocalDate

/** A sender's profile in one room (its `m.room.member` state). */
data class MemberProfile(
    val displayName: String?,
    val avatarMxc: String?,
    /** For a bridged user (puppet): their network's protocol ID (see [bridgeNetworkOf]). */
    val network: String? = null,
    /** [displayName] is our own for them (MSC4529): it goes before what any event says. */
    val renamed: Boolean = false,
)

/** The bridged network a sender is on: shown as its logo on their avatar. */
data class SenderNetwork(
    val name: String,
    val logoMxc: String?,
)

/** Someone typing in a room, as the room knows them. */
data class Typist(
    val userId: String,
    val name: String,
    val avatarMxc: String?,
)

/** What the timeline renders, in order. */
sealed interface TimelineItem {
    /** Stable across updates, for lazy-list keys and animations. */
    val key: String

    data class Message(
        override val key: String,
        val eventId: String,
        val sender: String,
        val label: SenderLabel,
        val senderAvatarMxc: String?,
        val fromMe: Boolean,
        val timestamp: Long,
        val content: MessageContent,
        val reply: ReplyPreview?,
        val reactions: List<Reaction>,
        val edited: Boolean,
        /** First/last of a run of messages from the same sender (and per-message profile). */
        val firstInGroup: Boolean,
        val lastInGroup: Boolean,
        /** People whose read receipt sits on this message (not us, not the sender), newest first. */
        val readBy: List<Reader>,
        val sendError: String?,
        /** Our own messages: where the send stands. */
        val sendState: SendState = SendState.Sent,
        /** Set for messages still in our outbox: what resend/discard act on. */
        val localId: String? = null,
        /**
         * For our own text messages: what to put back in the composer to edit it — gomuks' record
         * of what was typed (markdown, `/me` prefix included), else the plain body.
         */
        val editSource: String? = null,
        /** Media still uploading: how far along (0..1). */
        val uploadProgress: Float? = null,
        /** A message in a thread: its root (what it's shown under in the main timeline). */
        val thread: ReplyPreview? = null,
        /** A thread's root: how many messages the thread has. */
        val threadReplies: Int = 0,
        /** Previews of the links in it, as its sender bundled them. */
        val linkPreviews: List<LinkPreview> = emptyList(),
        /** Ours in a bridged room: how far it got on the other network, as the bridge reports. */
        val bridgeDelivery: BridgeDelivery? = null,
        /**
         * Someone else's message that mentions us (`m.mentions`: us by name, or the whole room), or that
         * a push rule highlighted (one of our keywords).
         */
        val mentionsMe: Boolean = false,
        /** The sender is a bridged user: the network they're on. */
        val senderNetwork: SenderNetwork? = null,
        /** The server soft-failed it (see [softFailed]). */
        val softFailed: Boolean = false,
        /** Buttons under it (MSC4604), from its latest version. */
        val buttons: List<MessageButton> = emptyList(),
        /** Being shown translated (on this screen only); null as it was sent. */
        val translation: Translation? = null,
    ) : TimelineItem {
        /** The label as plain text ("profile via sender", or the sender's name). */
        val senderName: String get() = label.text

        /** /me: rendered as an action line, outside the bubbles and their groups. */
        val isEmote: Boolean get() = (content as? MessageContent.Text)?.kind == TextKind.Emote
    }

    /** Membership and room-setting changes, shown as an action line. */
    data class StateChange(
        override val key: String,
        /** Like any event, state changes can be replied to and reacted to. */
        val eventId: String,
        val actor: String,
        val actorName: String,
        val actorAvatarMxc: String?,
        val change: Change,
        val timestamp: Long,
        val reactions: List<Reaction> = emptyList(),
        val readBy: List<Reader> = emptyList(),
        /** The server soft-failed it (see [softFailed]). */
        val softFailed: Boolean = false,
    ) : TimelineItem

    /**
     * An event with nothing to show of its own — a reaction, an edit, a deletion, an unknown type:
     * gomuks' "hidden events", shown (when asked for) as just their type.
     */
    data class Hidden(
        override val key: String,
        val eventId: String,
        val sender: String,
        val senderName: String,
        val type: String,
        val timestamp: Long,
        val senderAvatarMxc: String? = null,
        val fromMe: Boolean = false,
        /** Like any event, it can be reacted to (and replied to, and deleted). */
        val reactions: List<Reaction> = emptyList(),
        /** The server soft-failed it (see [softFailed]). */
        val softFailed: Boolean = false,
    ) : TimelineItem

    data class DaySeparator(
        override val key: String,
        val day: LocalDate,
    ) : TimelineItem

    /** A call: who started it, when, how long it lasted (or that it's still going), who was in it. */
    data class Call(
        override val key: String,
        val eventId: String,
        val starter: String,
        val starterName: String,
        val startedAt: Long,
        /** Null when the loaded timeline hasn't seen it end. */
        val endedAt: Long?,
        val video: Boolean,
        val participants: Int,
    ) : TimelineItem

    /** "New messages": what came after our read marker when the room was opened. */
    data object UnreadSeparator : TimelineItem {
        override val key: String = "unread-separator"
    }
}

/**
 * An event the server soft-failed: it passed the auth checks against its own history, but not
 * against the room's current state. Hidden from clients unless the server's admin lets them through.
 */
val TimelineItem.softFailed: Boolean
    get() =
        when (this) {
            is TimelineItem.Message -> softFailed
            is TimelineItem.StateChange -> softFailed
            is TimelineItem.Hidden -> softFailed
            else -> false
        }

sealed interface Change {
    data object Joined : Change

    data object Left : Change

    data class Invited(
        val target: String,
    ) : Change

    data class Kicked(
        val target: String,
        val reason: String?,
    ) : Change

    data class Banned(
        val target: String,
        val reason: String?,
    ) : Change

    /** A member changed their display name and/or avatar (both can change in one event). */
    data class ProfileChanged(
        val oldName: String?,
        val newName: String?,
        val oldAvatar: String?,
        val newAvatar: String?,
        val nameChanged: Boolean,
        val avatarChanged: Boolean,
    ) : Change

    data class RoomName(
        val name: String?,
    ) : Change

    data class RoomTopic(
        val topic: String?,
    ) : Change

    data object RoomAvatar : Change

    data object RoomCreated : Change

    data object EncryptionEnabled : Change

    /** The room was upgraded (`m.room.tombstone`): [to] is where it went, if it says; [message] its why. */
    data class Replaced(
        val to: SendBlock.Replaced?,
        val message: String?,
    ) : Change
}

sealed interface MessageContent {
    /** m.text / m.notice / m.emote. [html] is gomuks' sanitised HTML, null for plain text. */
    data class Text(
        val body: String,
        val html: String?,
        val kind: TextKind,
        val bigEmoji: Boolean,
        /** [html] is gomuks' linkified plain text: its whitespace and line breaks are meant literally. */
        val plainText: Boolean = false,
    ) : MessageContent

    data class Image(
        val media: Media,
        val caption: String?,
        /** The caption's sanitised HTML, null for plain text. */
        val html: String? = null,
    ) : MessageContent

    data class Video(
        val media: Media,
        val caption: String?,
        /** The caption's sanitised HTML, null for plain text. */
        val html: String? = null,
    ) : MessageContent

    data class Audio(
        val media: Media,
        val durationMs: Long?,
        /** Loudness over time (MSC1767 audio), scaled to 0..1 by the loudest sample; null if none. */
        val waveform: List<Float>? = null,
        /** A voice message (MSC3245), not a music file or the like. */
        val voice: Boolean = false,
        val name: String? = null,
    ) : MessageContent

    data class File(
        val media: Media,
        val name: String,
        val caption: String? = null,
        /** The caption's sanitised HTML, null for plain text. */
        val html: String? = null,
    ) : MessageContent

    data class Sticker(
        val media: Media,
        val body: String,
    ) : MessageContent

    /** An MSC4274 gallery: its [items] ([Image], [Video], [Audio] or [File]) in order, and its caption. */
    data class Gallery(
        val items: List<MessageContent>,
        val caption: String?,
        /** The caption's sanitised HTML, null for plain text. */
        val html: String?,
    ) : MessageContent

    data class Location(
        val body: String,
        val geoUri: String?,
    ) : MessageContent

    /** A poll (MSC3381) and where its voting stands. */
    data class Poll(
        val poll: pt.aguiarvieira.xmuks.core.data.timeline.Poll,
        val tally: PollTally,
    ) : MessageContent

    data object Redacted : MessageContent

    data class Undecryptable(
        val reason: String?,
    ) : MessageContent

    data class Unsupported(
        val type: String,
        val body: String?,
    ) : MessageContent
}

/** Where translating a message for the screen stands. */
sealed interface Translation {
    data object Working : Translation

    /** The message's content is the translation; [original] is what was sent. */
    data class Done(
        val original: MessageContent,
    ) : Translation
}

enum class TextKind { Text, Notice, Emote }

/** An `mxc://` media reference with what the event says about it. */
data class Media(
    val mxc: String,
    val encrypted: Boolean,
    val mimeType: String?,
    val width: Int?,
    val height: Int?,
    val size: Long?,
    val blurhash: String?,
    val thumbnailMxc: String?,
    val thumbnailEncrypted: Boolean,
    /** The file's name (`filename`, else the body when it's not a caption): what to save it as. */
    val name: String? = null,
    /** Hidden until tapped (MSC4193), whatever the preview setting; [spoilerReason] says why. */
    val spoiler: Boolean = false,
    val spoilerReason: String? = null,
    /** The file's and thumbnail's keys, for gomuks to decrypt with when it holds none (MSC4274 items). */
    val keys: FileKeys? = null,
    val thumbnailKeys: FileKeys? = null,
) {
    /** An animated image (a GIF): its thumbnail is a still, the file itself can be large. */
    val animated: Boolean get() = mimeType == "image/gif"

    /** A PDF: by its type, or by its name when the sender gave no useful type. */
    val isPdf: Boolean
        get() =
            mimeType == PDF ||
                (mimeType in VAGUE_TYPES && name?.endsWith(".pdf", ignoreCase = true) == true)

    companion object {
        const val PDF = "application/pdf"
        private val VAGUE_TYPES = setOf(null, "application/octet-stream")
    }
}

/** An encrypted file's key (`key.k`), IV and SHA-256, as the event carries them. */
data class FileKeys(
    val key: String,
    val iv: String,
    val sha256: String,
)

/** A link's preview as the sender bundled it (MSC4095 / Beeper's): what it is, and a picture. */
data class LinkPreview(
    val url: String,
    val title: String?,
    val description: String?,
    val image: Media?,
)

data class ReplyPreview(
    val eventId: String,
    /** Null when the replied-to event isn't loaded (yet). */
    val sender: SenderLabel?,
    val text: String?,
    /** Its formatted body, when it has one: shown as formatted, not as the markdown behind it. */
    val html: String? = null,
    /** What the replied-to event is, when it isn't a message with text (a reaction, a join...). */
    val kind: ReplyKind? = null,
) {
    val senderName: String? get() = sender?.text
}

/**
 * A replied-to event that has no text of its own: anything can be replied to, a reaction or a
 * membership change as much as a message, and the quote says what it was.
 */
sealed interface ReplyKind {
    data class Reaction(
        val key: String?,
    ) : ReplyKind

    /** A membership or room change, as the timeline shows it. */
    data class Changed(
        val change: Change,
    ) : ReplyKind

    data object PinsChanged : ReplyKind

    data object PermissionsChanged : ReplyKind

    data object Deleted : ReplyKind

    data object Undecryptable : ReplyKind

    /** Something else: its event type. */
    data class Other(
        val type: String,
    ) : ReplyKind
}

/**
 * Who a message is attributed to: its sender, or a per-message profile (MSC4144 — bridges and bots
 * speaking for someone) shown as "profile via sender".
 */
data class SenderLabel(
    val senderId: String,
    /** The sender's per-room name (or localpart). */
    val senderName: String,
    /** The per-message profile's own ID and name, when there is one. */
    val profileId: String? = null,
    val profileName: String? = null,
) {
    val text: String get() = profileName?.let { "$it via $senderName" } ?: senderName

    /** The name the message is attributed to: avatar initials, emotes. */
    val shownName: String get() = profileName ?: senderName
}

enum class SendState {
    Sent,

    /** In our outbox, or accepted by gomuks and on its way to the homeserver. */
    Sending,

    /** Nothing was sent (gomuks rejected it, or the homeserver did): can be resent. */
    Failed,

    /** No answer in time: it may or may not have been sent. Only the user can resend it. */
    Unknown,
}

/** Someone whose read receipt is on an event. */
data class Reader(
    val userId: String,
    val name: String,
    val avatarMxc: String?,
    /** When they read it (the receipt's timestamp). */
    val timestamp: Long = 0,
)

data class Reaction(
    val key: String,
    val count: Int,
    val mine: Boolean,
    /** Our own reaction event with this key, when it's loaded (what un-reacting redacts). */
    val myEventId: String? = null,
) {
    /** Custom emoji (image) reactions use an mxc URI as their key. */
    val isImage: Boolean get() = key.startsWith("mxc://")
}

/** The file a message carries (a picture, video, sound, file or sticker), if any. */
val MessageContent.media: Media?
    get() =
        when (this) {
            is MessageContent.Image -> media
            is MessageContent.Video -> media
            is MessageContent.Audio -> media
            is MessageContent.File -> media
            is MessageContent.Sticker -> media
            else -> null
        }
