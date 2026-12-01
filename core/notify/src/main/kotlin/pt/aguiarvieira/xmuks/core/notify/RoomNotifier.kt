package pt.aguiarvieira.xmuks.core.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.MessagingStyle
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl
import pt.aguiarvieira.xmuks.core.protocol.Event
import java.util.concurrent.ConcurrentHashMap

/**
 * Message notifications, one conversation per room: the people in it (Person, with avatars), a
 * long-lived shortcut per room (Conversations section, per-conversation settings, and Android's
 * own bubbles), messages appended as they come (never twice), the DM or group channel — or the
 * quiet one when the push rules said no sound — and opening the room when tapped. An invite (from
 * xmuks' gomuks fork) shows in its room's place, with accept and decline; joining the room (or
 * its first message) takes its place, and answering it anywhere clears it.
 */
@Suppress("TooManyFunctions") // one room's notification, messages or invite, sharing its loading and posting
class RoomNotifier(
    private val context: Context,
    private val images: ImageLoader,
    private val actions: Actions,
    /**
     * Opens a room in the app, at an event if given: tapping the notification does (at its newest
     * message), and the room becomes a conversation shortcut (no event). Null where there's
     * nothing to open (the watch): no shortcuts then either.
     */
    private val roomIntent: ((roomId: String, eventId: String?) -> Intent)? = null,
    private val server: () -> HttpUrl?,
    /** Whether a room is a DM, from our cache; null when we don't know the room yet. */
    private val isDirect: suspend (roomId: String) -> Boolean?,
    /** Whether the room is muted by its push rules (mentions, `@room` and keywords make no sound then). */
    private val isMuted: suspend (roomId: String) -> Boolean = { false },
    /** Whether a DM's messages always sound, whatever the push rules say (unless it's muted). */
    private val dmSound: suspend () -> Boolean = { false },
    /** The whole event (gomuks' `get_event`), for its formatting and media; null when it can't be had. */
    private val eventOf: suspend (roomId: String, eventId: String) -> Event? = { _, _ -> null },
    private val clock: () -> Long = System::currentTimeMillis,
    /** The account it's for, in the system's names for its rooms ([RoomKeys]); null for the first. */
    private val account: String? = null,
    /**
     * With more than one account signed in, whose a notification is, as it says so
     * ([ShortcutLabel.owner]: the account's name, else [self], its user ID); null with one.
     */
    private val owner: suspend (self: String) -> String? = { null },
) {
    private val manager = NotificationManagerCompat.from(context)
    private val shortcuts = ConversationShortcuts(context)

    /** A room's name in the system (notification tag, shortcut, channel), for this account. */
    private val key = { roomId: String -> RoomKeys.of(account, roomId) }

    /** Rooms replied to from their notification: gomuks' dismissal (it marks them read) is ignored meanwhile. */
    private val guardUntil = ConcurrentHashMap<String, Long>()

    /** Shows [payload]; how many messages and invites it actually posted (new to their notification). */
    suspend fun show(
        payload: PushPayload,
        /** The room on screen: nothing for it. */
        openRoom: String?,
    ): Int {
        // The account's channels, under its name (who it is comes with every message).
        val self = (payload.messages.firstOrNull()?.self ?: payload.invites.firstOrNull()?.self)?.id
        Channels.ensure(context, account, self?.let { owner(it) ?: it })
        payload.dismiss.forEach { dismissed(it.roomId) }
        val messages =
            payload.messages
                .filter { it.roomId != openRoom }
                .groupBy { it.roomId }
                .entries
                .sumOf { (roomId, messages) -> showRoom(roomId, messages.sortedBy { it.timestamp }, payload.imageAuth) }
        return messages + payload.invites.count { showInvite(it, payload.imageAuth) }
    }

    /** Read elsewhere: the notification goes, unless we just replied from it. */
    fun dismissed(roomId: String) {
        if ((guardUntil[roomId] ?: 0) > clock()) return
        clear(roomId)
    }

    fun clear(roomId: String) = manager.cancel(key(roomId), NOTIFICATION_ID)

    /** Our reply from the notification: shown in it at once, and the dismissal it causes held off. */
    fun replied(
        roomId: String,
        text: String,
    ) {
        guardUntil[roomId] = clock() + REPLY_GUARD_MS
        val current = active(roomId) ?: return
        val style = MessagingStyle.extractMessagingStyleFromNotification(current) ?: return
        style.addMessage(MessagingStyle.Message(text, clock(), null as Person?))
        val builder =
            NotificationCompat
                .Builder(context, current)
                .setStyle(style)
                .setOnlyAlertOnce(true)
                .setSilent(true)
        post(roomId, builder.build())
    }

    /**
     * A reply from the notification that couldn't go (the room's power levels, or it was
     * replaced): the notification posted again as it was, which ends the reply's spinner.
     */
    fun replyRefused(roomId: String) {
        val current = active(roomId) ?: return
        post(
            roomId,
            NotificationCompat
                .Builder(context, current)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .build(),
        )
    }

    /** How many of [messages] it posted: none when the notification already has them all. */
    private suspend fun showRoom(
        roomId: String,
        messages: List<PushMessage>,
        imageAuth: String?,
    ): Int {
        val latest = messages.last()
        // gomuks' own word when it gives it (is_dm, only ever true); otherwise our cache, then a guess.
        val direct = latest.isDm || (isDirect(roomId) ?: (latest.roomName == latest.sender.name))
        val existing = active(roomId)?.let(MessagingStyle::extractMessagingStyleFromNotification)
        val seen =
            existing
                ?.messages
                ?.mapNotNull { it.extras.getString(EVENT_ID) }
                ?.toSet()
                .orEmpty()
        val fresh = messages.filter { it.eventId !in seen }
        if (fresh.isEmpty()) return 0
        // With several accounts signed in, whose it is: in the title and the shortcut's label.
        val owner = owner(latest.self.id)
        val style =
            (existing ?: MessagingStyle(person(latest.self, imageAuth)))
                .setGroupConversation(!direct)
                .setConversationTitle(latest.title(direct, owner))
        val (people, highlighted) = addMessages(style, fresh, imageAuth)
        val avatar = loadBitmap(latest.roomAvatar, imageAuth)
        val face = face(latest, direct, avatar, imageAuth)
        val intent = roomIntent?.invoke(roomId, null)
        if (intent != null) {
            val persons = if (direct) people.values else emptyList()
            val label = ShortcutLabel.of(latest.roomName, owner)
            shortcuts.publish(key(roomId), latest, avatar, avatarMxc(latest.roomAvatar), persons, intent, label)
        }
        // Loud when the push rules asked for a sound, or when it's for us (a mention, @room, a
        // keyword: highlighted, which the default rules leave silent; or a DM, when set to) in a
        // room we haven't muted.
        val loud = fresh.any { it.sound } || ((highlighted || (direct && dmSound())) && !isMuted(roomId))
        val channel = Channels.forRoom(context, key(roomId), latest.roomName, direct)
        val notification =
            NotificationCompat
                .Builder(context, channel)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification_accent))
                .setStyle(style)
                .setLargeIcon(face)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setWhen(latest.timestamp)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setSilent(!loud)
                .apply {
                    if (intent != null) {
                        setShortcutId(key(roomId))
                        setLocusId(LocusIdCompat(key(roomId)))
                        // At the newest message notified, so the room opens scrolled to it.
                        val atNewest = roomIntent?.invoke(roomId, fresh.last().eventId) ?: intent
                        setContentIntent(openRoom(roomId, atNewest))
                    }
                    actions.add(this, context, roomId, latest.eventId, account)
                }.build()
        post(roomId, notification)
        return fresh.size
    }

    /**
     * An invite: who, to what, and why if they said; accept and decline, and tapping opens it (the
     * invite's screen). It takes its room's place, unless that already has messages (joined since).
     */
    private suspend fun showInvite(
        invite: PushInvite,
        imageAuth: String?,
    ): Boolean {
        val roomId = invite.roomId
        if (active(roomId) != null) return false
        val text =
            when {
                invite.isDm -> context.getString(R.string.invite_dm)
                invite.isSpace && invite.roomName != null -> context.getString(R.string.invite_space, invite.roomName)
                invite.isSpace -> context.getString(R.string.invite_space_unnamed)
                invite.roomName != null -> context.getString(R.string.invite_room, invite.roomName)
                else -> context.getString(R.string.invite_room_unnamed)
            }
        val body = invite.reason?.takeIf { it.isNotBlank() }?.let { "$text\n“$it”" } ?: text
        // A DM's face is the inviter's; a room's its own (the inviter's when it has none).
        val inviterAvatar = loadBitmap(invite.inviter.avatar, imageAuth)
        val face =
            if (invite.isDm || invite.roomAvatar == null) {
                Avatars.roundBitmap(inviterAvatar, invite.inviter.name, invite.inviter.id)
            } else {
                Avatars.roundBitmap(
                    loadBitmap(invite.roomAvatar, imageAuth) ?: inviterAvatar,
                    invite.roomName ?: invite.inviter.name,
                    roomId,
                )
            }
        val intent = roomIntent?.invoke(roomId, null)
        val notification =
            NotificationCompat
                .Builder(context, Channels.invitesOf(account))
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification_accent))
                // With several accounts signed in, whose invite it is.
                .setContentTitle(ShortcutLabel.of(invite.inviter.name, owner(invite.self.id)))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setLargeIcon(face)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setWhen(invite.timestamp)
                .setShowWhen(true)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .addPerson(person(invite.inviter, imageAuth))
                .apply {
                    if (intent != null) setContentIntent(openRoom(roomId, intent))
                    actions.addInvite(this, context, roomId, invite.inviter.id, account)
                }.build()
        post(roomId, notification)
        return true
    }

    /**
     * The conversation's face (Android Auto shows it, the shade too): a group's own avatar; in a
     * DM, the other person's (usually the room's too, which stands in when theirs won't load).
     */
    private suspend fun face(
        latest: PushMessage,
        direct: Boolean,
        roomAvatar: Bitmap?,
        imageAuth: String?,
    ): Bitmap =
        if (direct) {
            Avatars.roundBitmap(
                loadBitmap(latest.sender.avatar, imageAuth) ?: roomAvatar,
                latest.sender.name,
                latest.sender.id,
            )
        } else {
            Avatars.roundBitmap(roomAvatar, latest.roomName, latest.roomId)
        }

    /**
     * Adds [fresh] to [style] (a picture as itself, then its caption); the senders met, by ID, and
     * whether any of them highlighted us (a mention, @room, a keyword).
     */
    private suspend fun addMessages(
        style: MessagingStyle,
        fresh: List<PushMessage>,
        imageAuth: String?,
    ): Pair<Map<String, Person>, Boolean> {
        val people = HashMap<String, Person>()
        var highlighted = false
        fresh.forEach { m ->
            val author = m.author
            val sender = people.getOrPut(author.id) { person(author, imageAuth) }
            val event = withTimeoutOrNull(EVENT_MS) { eventOf(m.roomId, m.eventId) }
            if (m.mention || (event?.unreadType ?: 0) and HIGHLIGHT != 0 ||
                event?.mentionsRoom() == true
            ) {
                highlighted = true
            }
            val shown = event?.let { shownOf(it, m) } ?: shownOf(m)
            val message =
                MessagingStyle
                    .Message(
                        shown.text,
                        m.timestamp,
                        sender
                    ).apply { extras.putString(EVENT_ID, m.eventId) }
            val picture = shown.picture?.let { pictureUri(it, m.eventId, imageAuth) }
            if (picture != null) message.setData(JPEG, picture)
            style.addMessage(message)
            // A message with a picture shows only the picture: its caption follows as a line of its own.
            shown.caption
                ?.takeUnless { it.toString().looksLikeFileName() }
                ?.let { style.addMessage(MessagingStyle.Message(it, m.timestamp, sender)) }
        }
        return people to highlighted
    }

    private suspend fun person(
        user: PushUser,
        imageAuth: String?,
    ): Person =
        Person
            .Builder()
            .setKey(user.id)
            .setName(user.name)
            // A per-message profile is nobody in Contacts, nor a Matrix user.
            .apply { if (PROFILE_SEPARATOR !in user.id) setUri(PeopleUris.forUser(context, user.id)) }
            .setIcon(Avatars.round(loadBitmap(user.avatar, imageAuth), user.name, user.id))
            .build()

    /** A gomuks media path's `mxc://` (empty for no avatar); null when it can't be told. */
    private fun avatarMxc(path: String?): String? {
        if (path == null) return ""
        val url = server()?.resolve(path) ?: return null
        return mxcCacheKey(url.toString())?.substringBefore('#')
    }

    private fun openRoom(
        roomId: String,
        intent: Intent,
    ): PendingIntent =
        PendingIntent.getActivity(
            context,
            key(roomId).hashCode(),
            Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /**
     * A gomuks media path (relative to the server), with the push's token so it loads without our
     * session. The image loader caches by mxc:// (MxcCacheKeys), so an avatar the app has shown
     * loads from disk, and one fetched here is there for the app. A failed fetch is tried once more.
     */
    private suspend fun loadBitmap(
        path: String?,
        imageAuth: String?,
        sizePx: Int = AVATAR_PX,
    ): Bitmap? {
        val base = server() ?: return null
        val resolved = path?.let(base::resolve) ?: return null
        val url =
            resolved
                .newBuilder()
                .apply {
                    if (sizePx == AVATAR_PX) addQueryParameter("thumbnail", "avatar")
                    imageAuth?.let { addQueryParameter("image_auth", it) }
                }.build()
                .toString()
        val request =
            ImageRequest
                .Builder(context)
                .data(url)
                .size(sizePx)
                .allowHardware(false)
                .build()
        repeat(ATTEMPTS) { attempt ->
            (images.execute(request) as? SuccessResult)?.image?.toBitmap()?.let { return it }
            if (attempt < ATTEMPTS - 1) delay(RETRY_MS)
        }
        return null
    }

    /**
     * A message's picture, saved where the system UI can read it (our FileProvider): a
     * notification can only show images it's handed as content URIs. Old ones are cleared.
     */
    private suspend fun pictureUri(
        path: String,
        eventId: String,
        imageAuth: String?,
    ): Uri? {
        val bitmap = loadBitmap(path, imageAuth, PICTURE_PX) ?: return null
        val dir = java.io.File(context.cacheDir, PICTURES).apply { mkdirs() }
        dir.listFiles()?.filter { clock() - it.lastModified() > PICTURE_TTL_MS }?.forEach { it.delete() }
        val file = java.io.File(dir, "${eventId.hashCode().toUInt()}.jpg")
        runCatching {
            file.outputStream().use {
                bitmap.compress(
                    Bitmap.CompressFormat.JPEG,
                    JPEG_QUALITY,
                    it
                )
            }
        }.getOrNull()
            ?: return null
        return androidx.core.content.FileProvider
            .getUriForFile(context, context.packageName + ".notifications", file)
    }

    private fun String.looksLikeFileName() = isBlank() || FILE_NAME.matches(trim())

    private fun active(roomId: String): Notification? =
        manager.activeNotifications.firstOrNull { it.tag == key(roomId) && it.id == NOTIFICATION_ID }?.notification

    @SuppressLint("MissingPermission") // checked just above
    private fun post(
        roomId: String,
        notification: Notification,
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        manager.notify(key(roomId), NOTIFICATION_ID, notification)
    }

    companion object {
        /** Notifications are tagged with their room's key ([RoomKeys]); the ID itself is constant. */
        const val NOTIFICATION_ID = 1
        const val EVENT_ID = "xmuks.event_id"
        const val SHORTCUT_CATEGORY = "pt.aguiarvieira.xmuks.category.ROOM"

        /** gomuks marks a room read when we reply: its dismissal is ignored for this long after. */
        const val REPLY_GUARD_MS = 10_000L
        private const val AVATAR_PX = 192

        /** gomuks' unread type bit for a highlighting push rule (mentions, @room, keywords). */
        private const val HIGHLIGHT = 0b0100

        /** How long a message waits for its full event before showing what the push said. */
        private const val EVENT_MS = 3_000L
        private const val ATTEMPTS = 2
        private const val RETRY_MS = 1_500L

        private const val PICTURE_PX = 1024
        private const val JPEG = "image/jpeg"
        private val FILE_NAME = Regex("""[^\s/]+\.[A-Za-z0-9]{2,5}""")
        private const val JPEG_QUALITY = 85
        private const val PICTURES = "notification-images"
        private const val PICTURE_TTL_MS = 24L * 60 * 60 * 1000
    }
}

/**
 * The conversation's title: a group's name, none for a DM (its person names it); with several
 * accounts signed in, [owner]'s too, in both, as its shortcut's label has it (which the shade
 * shows instead; this is for where the shortcut isn't used, a watch or a car).
 */
private fun PushMessage.title(
    direct: Boolean,
    owner: String?,
): String? = if (direct && owner == null) null else ShortcutLabel.of(roomName, owner)

/**
 * An @room (MSC3952's `m.mentions.room`). Its push rule notifies but, by default, neither
 * highlights nor sounds; it only matched if the sender may ping the room.
 */
private fun Event.mentionsRoom(): Boolean =
    ((effectiveContent["m.mentions"] as? JsonObject)?.get("room") as? JsonPrimitive)?.booleanOrNull == true
