package pt.aguiarvieira.xmuks.core.notify

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.net.Uri
import androidx.annotation.RawRes
import androidx.annotation.StringRes

/**
 * The notification channels: direct messages and group messages, each with its gomuks sound
 * (`bright`, `descending`). Every room posts to one of them as a conversation (its shortcut), so
 * changing either one (its vibration, say) changes every room that follows it. A room gets a
 * channel of its own only once it's customized, from Android's conversation settings or from the
 * room's info here: then it keeps its own settings. What the push rules say shouldn't make a sound
 * posts silently.
 *
 * Each account has its own two, in a channel group named after it (its user ID), so they're told
 * apart, and set apart, in Android's settings: the first account's have plain IDs, another's are
 * `account/dm_messages` and so on ([RoomKeys]). A room's own
 * channel goes in its account's group.
 *
 * Invites have a channel of their own in the account's group (`room_invites`,
 * `account/room_invites`), to be silenced apart from messages (spam invites).
 *
 * Android keeps a channel's sound as the URI it was created with, for good, so the URI names the
 * resource ([sound]): a resource's number changes between builds. The first channels had numbers,
 * and went silent with 0.1.51; [migrate] moves them to these.
 */
internal object Channels {
    const val DM = "dm_messages"
    const val GROUP = "group_messages"
    const val INVITES = "room_invites"

    /** The channels as they used to be, their sounds numbered (see [migrate]). */
    internal const val OLD_DM = "messages_dm"
    internal const val OLD_GROUP = "messages_group"
    internal const val OLD_INVITES = "invites"

    /** No longer used: quiet messages post silently. */
    private const val SILENT = "messages_silent"

    /** Rooms' channels as they used to be made, one for every room that notified (see [migrate]). */
    private const val LEGACY_ROOM = "room:"

    /** A room's own channel, made when it's customized from its info. */
    private const val ROOM = "own:"

    /** An account's channel group: this, then the account (or [FIRST]). */
    private const val ACCOUNT_GROUP = "account:"
    private const val FIRST = "first"

    private class Parent(
        val id: String,
        val oldId: String,
        @param:StringRes val name: Int,
        @param:StringRes val description: Int,
        @param:RawRes val sound: Int,
    )

    private val PARENTS =
        listOf(
            Parent(DM, OLD_DM, R.string.channel_dm, R.string.channel_dm_description, R.raw.bright),
            Parent(GROUP, OLD_GROUP, R.string.channel_group, R.string.channel_group_description, R.raw.descending),
            Parent(INVITES, OLD_INVITES, R.string.channel_invites, R.string.channel_invites_description, R.raw.bright),
        )

    private val audio =
        AudioAttributes
            .Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

    /**
     * [account]'s channels (null: the first account's), in a group named [label] once that's known
     * (pushes say whose they are); before, they're made without one, and join it then.
     */
    fun ensure(
        context: Context,
        account: String? = null,
        label: String? = null,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val groupId = label?.let { groupOf(account) }
        if (groupId != null) manager.createNotificationChannelGroup(NotificationChannelGroup(groupId, label))
        PARENTS.forEach { parent ->
            val old = manager.getNotificationChannel(RoomKeys.of(account, parent.oldId))
            val channel =
                NotificationChannel(
                    RoomKeys.of(account, parent.id),
                    context.getString(parent.name),
                    old?.importance ?: NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    setSound(sound(context, parent.sound), audio)
                    if (old != null) copySettings(context, old, sound)
                    description = context.getString(parent.description)
                    group = groupId ?: old?.group
                }
            manager.createNotificationChannel(channel)
            if (old != null) migrate(context, manager, old, channel)
        }
        manager.deleteNotificationChannel(SILENT)
    }

    /**
     * Where [roomId]'s notification posts ([roomId] is a room key, [RoomKeys]): its account's DM or
     * group channel. Android hands it to the room's own channel when it has one (the shortcut says
     * which room); that one's name follows the room's, and it joins its account's group.
     */
    fun forRoom(
        context: Context,
        roomId: String,
        name: String,
        direct: Boolean,
    ): String {
        val manager = context.getSystemService(NotificationManager::class.java)
        val parent = parentOf(RoomKeys.accountOf(roomId), direct)
        own(manager, roomId)?.let { channel ->
            channel.name = name
            if (channel.group == null) channel.group = manager.getNotificationChannel(parent)?.group
            manager.createNotificationChannel(channel)
        }
        return parent
    }

    /**
     * [roomId]'s own channel, to change its settings apart from the rest: the one it has, or a new
     * one starting from its parent's settings as they are now.
     */
    fun customize(
        context: Context,
        roomId: String,
        name: String,
        direct: Boolean,
    ): String {
        val manager = context.getSystemService(NotificationManager::class.java)
        own(manager, roomId)?.let { return it.id }
        val parentId = parentOf(RoomKeys.accountOf(roomId), direct)
        val parent = manager.getNotificationChannel(parentId)
        val channel =
            NotificationChannel(ROOM + roomId, name, parent?.importance ?: NotificationManager.IMPORTANCE_HIGH).apply {
                setConversationId(parentId, roomId)
                if (parent != null) {
                    setSound(parent.sound, parent.audioAttributes)
                    copyRest(parent)
                }
            }
        manager.createNotificationChannel(channel)
        return channel.id
    }

    /** [account]'s DM or group channel (null: the first account's, [DM] or [GROUP]). */
    internal fun parentOf(
        account: String?,
        direct: Boolean,
    ) = RoomKeys.of(account, if (direct) DM else GROUP)

    /** [account]'s invites channel (null: the first account's, [INVITES]). */
    internal fun invitesOf(account: String?) = RoomKeys.of(account, INVITES)

    private fun groupOf(account: String?) = ACCOUNT_GROUP + (account ?: FIRST)

    private fun own(
        manager: NotificationManager,
        roomId: String,
    ): NotificationChannel? = manager.getNotificationChannel(ROOM + roomId)

    /** [res]'s URI by its name, which stays the same from build to build (its number doesn't). */
    private fun sound(
        context: Context,
        @RawRes res: Int,
    ): Uri {
        val resources = context.resources
        return Uri
            .Builder()
            .scheme(ContentResolver.SCHEME_ANDROID_RESOURCE)
            .authority(context.packageName)
            .appendPath(resources.getResourceTypeName(res))
            .appendPath(resources.getResourceEntryName(res))
            .build()
    }

    /**
     * The settings of [old] an app may set, on a channel replacing it. Its sound only when it was
     * picked by the user (none, too); otherwise it's [ours], as the old URI may lead nowhere.
     */
    private fun NotificationChannel.copySettings(
        context: Context,
        old: NotificationChannel,
        ours: Uri?,
    ) {
        val app =
            old.sound?.let {
                it.scheme == ContentResolver.SCHEME_ANDROID_RESOURCE &&
                    it.authority == context.packageName
            }
        if (old.hasUserSetSound() && app != true) {
            setSound(old.sound, old.audioAttributes)
        } else {
            setSound(ours, audio)
        }
        copyRest(old)
    }

    /** Everything but the sound and the importance (set when a channel is made). */
    private fun NotificationChannel.copyRest(from: NotificationChannel) {
        group = from.group
        // The pattern first: setting one turns vibration on or off by itself.
        vibrationPattern = from.vibrationPattern
        enableVibration(from.shouldVibrate())
        enableLights(from.shouldShowLights())
        lightColor = from.lightColor
        setShowBadge(from.canShowBadge())
        lockscreenVisibility = from.lockscreenVisibility
        description = from.description
    }

    /**
     * Moves the rooms' own channels under [old] to [parent], which replaces it, then deletes the old
     * ones. All under new IDs: a channel's sound can't be changed, and re-creating a deleted one
     * brings back its old settings. Rooms' channels are found by their parent, as Android makes some
     * itself, with IDs of its own. The legacy ones nobody changed just go: their rooms follow [parent].
     */
    private fun migrate(
        context: Context,
        manager: NotificationManager,
        old: NotificationChannel,
        parent: NotificationChannel,
    ) {
        manager.notificationChannels.filter { it.parentChannelId == old.id }.forEach { room ->
            val roomId = room.conversationId
            if (roomId != null && !(room.id.startsWith(LEGACY_ROOM) && untouched(room, old))) {
                manager.createNotificationChannel(
                    NotificationChannel(ROOM + roomId, room.name, room.importance).apply {
                        setConversationId(parent.id, roomId)
                        copySettings(context, room, parent.sound)
                        if (group == null) group = parent.group
                    },
                )
            }
            manager.deleteNotificationChannel(room.id)
        }
        manager.deleteNotificationChannel(old.id)
    }

    /**
     * Nothing about [channel] was changed by the user: it was made from [parent], with the same
     * vibration, lights, badge and lock screen settings, so any difference there is theirs.
     */
    internal fun untouched(
        channel: NotificationChannel,
        parent: NotificationChannel,
    ): Boolean =
        !channel.hasUserSetImportance() &&
            !channel.hasUserSetSound() &&
            !channel.isImportantConversation &&
            !channel.canBypassDnd() &&
            channel.shouldVibrate() == parent.shouldVibrate() &&
            channel.vibrationPattern.contentEquals(parent.vibrationPattern) &&
            channel.shouldShowLights() == parent.shouldShowLights() &&
            channel.canShowBadge() == parent.canShowBadge() &&
            channel.lockscreenVisibility == parent.lockscreenVisibility
}
