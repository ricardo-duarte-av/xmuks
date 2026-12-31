package pt.aguiarvieira.xmuks.core.notify

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What gomuks pushes (`PushNotification`): new messages, rooms read elsewhere, a media token; and,
 * from xmuks' gomuks fork, invites.
 */
@Serializable
data class PushPayload(
    val messages: List<PushMessage> = emptyList(),
    val dismiss: List<PushDismiss> = emptyList(),
    val invites: List<PushInvite> = emptyList(),
    /** Appended as `?image_auth=` to gomuks media URLs: avatars load without our session. */
    @SerialName("image_auth") val imageAuth: String? = null,
)

@Serializable
data class PushMessage(
    val timestamp: Long,
    @SerialName("event_id") val eventId: String,
    @SerialName("room_id") val roomId: String,
    /** gomuks' name for the room: for a room without one, built from its members (bots left out). */
    @SerialName("room_name") val roomName: String,
    @SerialName("room_avatar") val roomAvatar: String? = null,
    /** gomuks says it's a DM (sent only when true, and only by gomuks from 2026-09-29 on). */
    @SerialName("is_dm") val isDm: Boolean = false,
    val sender: PushUser,
    val self: PushUser,
    /**
     * The per-message profile (MSC4144) it was sent as: a bridge or bot speaking for someone
     * (sent by gomuks from 2026-10-18 on). Its ID is the profile's own, not a Matrix ID.
     */
    @SerialName("per_message_profile") val perMessageProfile: PushUser? = null,
    val text: String,
    val image: String? = null,
    val mention: Boolean = false,
    val reply: Boolean = false,
    /** The push rules asked for a sound. */
    val sound: Boolean = false,
    /**
     * A call (MSC4075 notification), from gomuks since 2026-12-30: it started (ringing, in a DM)
     * or it ended. Its text is always "Started a call": audio and video aren't told apart.
     */
    val call: PushCall? = null,
    /** The fork's call details from before [call] (gomuks until 2026-12-31): still read, for now. */
    val rtc: PushRtc? = null,
)

/** A call push's details, as upstream gomuks sends them. */
@Serializable
data class PushCall(
    /** When it stops ringing (the sender's clock); 0 for a call that ended. */
    @SerialName("expires_at") val expiresAt: Long = 0,
    /** The call ended or was declined: stop ringing, show nothing. */
    val ended: Boolean = false,
    /** It rings (a DM's call); otherwise it only says a call started. */
    val rings: Boolean = false,
)

/** It rings (full screen, ringtone) instead of showing as a message: as gomuks' `shouldRing`. */
val PushMessage.rings: Boolean
    get() = call?.let { sound && it.rings && !it.ended } ?: (rtc?.ring == true)

/** The room's call ended: nothing to show, and its ring (if ringing) stops. */
val PushMessage.callEnded: Boolean
    get() = call?.ended == true

/** It's about a call, started or ended. */
val PushMessage.isCall: Boolean
    get() = call != null || rtc != null

/** When a ring ends, if the push says. */
val PushMessage.ringsUntil: Long?
    get() = call?.expiresAt?.takeIf { it > 0 } ?: rtc?.expiresAt

/** The fork's call details of an `org.matrix.msc4075.rtc.notification` push, before [PushCall]. */
@Serializable
data class PushRtc(
    /** `ring` (ring the phone) or `notification` (just say a call started). */
    val type: String,
    /** `audio` or `video`. */
    val intent: String? = null,
    /** The caller's membership event the notification belongs to. */
    @SerialName("call_id") val callId: String? = null,
    /** When it stops ringing (the sender's clock). */
    @SerialName("expires_at") val expiresAt: Long? = null,
) {
    val ring: Boolean get() = type == "ring"
    val video: Boolean get() = intent == "video"
}

/**
 * An invite to a room (xmuks' gomuks fork), from its stripped state: what the inviter's server
 * says, unverified until joined.
 */
@Serializable
data class PushInvite(
    /** When we were invited (or, failing that, when gomuks got it). */
    val timestamp: Long,
    @SerialName("room_id") val roomId: String,
    /** The room's name or alias; null for none (a DM, usually). */
    @SerialName("room_name") val roomName: String? = null,
    @SerialName("room_avatar") val roomAvatar: String? = null,
    /** The inviter marked it a DM. */
    @SerialName("is_dm") val isDm: Boolean = false,
    @SerialName("is_space") val isSpace: Boolean = false,
    val inviter: PushUser,
    val self: PushUser,
    /** Why we were invited, if the inviter said. */
    val reason: String? = null,
)

@Serializable
data class PushUser(
    val id: String,
    val name: String,
    /** A gomuks media path (`_gomuks/media/…?encrypted=false&fallback=…`), relative to the server. */
    val avatar: String? = null,
)

/**
 * Who the message is shown as from: its per-message profile as "profile via sender" (as the
 * timeline labels it), with the profile's avatar; else the sender. The ID stays apart from the
 * sender's own, so the two are different people in one notification.
 */
val PushMessage.author: PushUser
    get() {
        val profile = perMessageProfile?.takeIf { it.id.isNotBlank() || it.name.isNotBlank() } ?: return sender
        val name =
            if (profile.name.isBlank() || profile.name == sender.name) {
                sender.name
            } else {
                "${profile.name} via ${sender.name}"
            }
        return PushUser(id = "${sender.id}$PROFILE_SEPARATOR${profile.id}", name = name, avatar = profile.avatar)
    }

/** The name a message is attributed to: its per-message profile's own, else the sender's (emotes). */
val PushMessage.authorName: String
    get() = perMessageProfile?.name?.takeIf { it.isNotBlank() } ?: sender.name

/** Between the sender's ID and a per-message profile's in [author]'s: never in a Matrix ID. */
internal const val PROFILE_SEPARATOR = "#pmp:"

/**
 * The room was read up to [readUpTo] elsewhere: its notification can go. [ts] is that read
 * receipt's time (0 when gomuks doesn't know it), for ordering it against messages still in flight.
 */
@Serializable
data class PushDismiss(
    @SerialName("room_id") val roomId: String,
    @SerialName("read_up_to") val readUpTo: String? = null,
    val ts: Long = 0,
)

/**
 * Opens a push: base64 of `iv (12 bytes) ‖ AES-256-GCM ciphertext+tag` under our [key] (as gomuks'
 * `encryptPush` seals it), then JSON. Null for anything that doesn't decrypt or parse.
 */
object PushCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun open(
        payload: String,
        key: ByteArray,
    ): PushPayload? =
        runCatching {
            val sealed = Base64.getDecoder().decode(payload)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
            val plain = cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
            json.decodeFromString(PushPayload.serializer(), plain.decodeToString())
        }.getOrNull()

    /**
     * Opens [payload] with whichever of [keys] it was sealed with, handing back that key's owner
     * (an account: each gomuks seals with its own key, and only the right one opens it, AES-GCM
     * being authenticated). Null if none does.
     */
    fun <T> openWithAny(
        payload: String,
        keys: List<Pair<T, ByteArray>>,
    ): Pair<T, PushPayload>? = keys.firstNotNullOfOrNull { (owner, key) -> open(payload, key)?.let { owner to it } }

    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
}
