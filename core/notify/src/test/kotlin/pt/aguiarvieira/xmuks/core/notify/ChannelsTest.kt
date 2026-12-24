package pt.aguiarvieira.xmuks.core.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChannelsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(NotificationManager::class.java)

    @Before
    fun parents() = Channels.ensure(context)

    /** A channel as xmuks used to make it, its sound by a number that now leads elsewhere. */
    private fun old(
        id: String,
        parent: String? = null,
        roomId: String? = null,
        change: NotificationChannel.() -> Unit = {},
    ) = manager.createNotificationChannel(
        NotificationChannel(id, id, NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(Uri.parse("android.resource://${context.packageName}/2131689472"), audioAttributes)
            if (parent != null && roomId != null) setConversationId(parent, roomId)
            change()
        },
    )

    private fun sound(name: String) = Uri.parse("android.resource://${context.packageName}/raw/$name")

    @Test
    fun soundsGoByName() {
        assertEquals(sound("bright"), manager.getNotificationChannel(Channels.DM).sound)
        assertEquals(sound("descending"), manager.getNotificationChannel(Channels.GROUP).sound)
        assertEquals(sound("bright"), manager.getNotificationChannel(Channels.INVITES).sound)
    }

    @Test
    fun roomsPostToTheirParent() {
        assertEquals(Channels.GROUP, Channels.forRoom(context, "!a:x", "A", direct = false))
        assertEquals(Channels.DM, Channels.forRoom(context, "!b:x", "B", direct = true))
        assertNull(manager.getNotificationChannel("own:!a:x"))
    }

    @Test
    fun oldChannelsMoveWithTheirSettings() {
        // An account that has only the old ones, as on an update.
        old("acc2/messages_dm") {
            importance = NotificationManager.IMPORTANCE_LOW
            vibrationPattern = longArrayOf(0, 100)
            setShowBadge(false)
        }
        old("acc2/messages_group") {
            vibrationPattern = longArrayOf(0, 200)
            enableVibration(false)
        }
        Channels.ensure(context, "acc2", "@me:y")
        val dm = manager.getNotificationChannel("acc2/dm_messages")
        assertEquals(sound("bright"), dm.sound)
        assertEquals(NotificationManager.IMPORTANCE_LOW, dm.importance)
        assertArrayEquals(longArrayOf(0, 100), dm.vibrationPattern)
        assertFalse(dm.canShowBadge())
        val group = manager.getNotificationChannel("acc2/group_messages")
        assertEquals(sound("descending"), group.sound)
        assertFalse(group.shouldVibrate())
        assertNull(manager.getNotificationChannel("acc2/messages_dm"))
        assertNull(manager.getNotificationChannel("acc2/messages_group"))
    }

    @Test
    fun roomsOwnChannelsMoveToTheNewParent() {
        old(Channels.OLD_GROUP)
        old("conversation:!a:x", Channels.OLD_GROUP, "!a:x") { enableVibration(true) }
        // As Android names those it makes.
        old("messages_group : !b:x", Channels.OLD_GROUP, "!b:x")
        old("room:!buzz:x", Channels.OLD_GROUP, "!buzz:x") { enableVibration(true) }
        old("room:!same:x", Channels.OLD_GROUP, "!same:x")
        Channels.ensure(context)
        listOf("!a:x", "!b:x", "!buzz:x").forEach { roomId ->
            val channel = manager.getNotificationChannel("own:$roomId")
            assertEquals(Channels.GROUP, channel.parentChannelId)
            assertEquals(roomId, channel.conversationId)
            assertEquals(sound("descending"), channel.sound)
        }
        assertTrue(manager.getNotificationChannel("own:!a:x").shouldVibrate())
        assertNull(manager.getNotificationChannel("own:!same:x"))
        assertTrue(manager.notificationChannels.none { it.parentChannelId == Channels.OLD_GROUP })
    }

    @Test
    fun anotherAccountsOldChannelsMoveOnTheirOwn() {
        old(Channels.OLD_DM)
        old("acc2/messages_dm")
        old("conversation:acc2/!a:x", "acc2/messages_dm", "acc2/!a:x")
        Channels.ensure(context, "acc2", "@me:y")
        assertNull(manager.getNotificationChannel("acc2/messages_dm"))
        assertNotNull(manager.getNotificationChannel(Channels.OLD_DM))
        assertEquals("acc2/dm_messages", manager.getNotificationChannel("own:acc2/!a:x").parentChannelId)
    }

    @Test
    fun aRoomsOwnChannelFollowsItsName() {
        Channels.customize(context, "!c:x", "C", direct = false)
        Channels.forRoom(context, "!c:x", "Renamed", direct = false)
        assertEquals("Renamed", manager.getNotificationChannel("own:!c:x").name)
    }

    @Test
    fun customizingStartsFromTheParentAsItIsNow() {
        val parent = manager.getNotificationChannel(Channels.GROUP)
        parent.enableVibration(true)
        parent.vibrationPattern = longArrayOf(0, 100)
        manager.createNotificationChannel(parent)
        val id = Channels.customize(context, "!c:x", "C", direct = false)
        assertEquals("own:!c:x", id)
        val channel = manager.getNotificationChannel(id)
        assertEquals(Channels.GROUP, channel.parentChannelId)
        assertEquals("!c:x", channel.conversationId)
        assertTrue(channel.shouldVibrate())
        assertArrayEquals(longArrayOf(0, 100), channel.vibrationPattern)
        assertEquals(manager.getNotificationChannel(Channels.GROUP).sound, channel.sound)
    }

    @Test
    fun customizingAgainOpensTheSameChannel() {
        val id = Channels.customize(context, "!c:x", "C", direct = false)
        assertEquals(id, Channels.customize(context, "!c:x", "C", direct = false))
    }

    @Test
    fun anotherAccountHasItsOwnChannelsInAGroupNamedAfterIt() {
        Channels.ensure(context, "acc2", "@me:y")
        assertEquals("acc2/group_messages", Channels.forRoom(context, "acc2/!a:x", "A", direct = false))
        assertEquals("acc2/dm_messages", Channels.forRoom(context, "acc2/!b:x", "B", direct = true))
        val group = manager.getNotificationChannel("acc2/dm_messages").group
        assertEquals("@me:y", manager.getNotificationChannelGroup(group).name)
        // The first account's stay as they were, apart.
        assertEquals(Channels.GROUP, Channels.forRoom(context, "!a:x", "A", direct = false))
        assertNull(manager.getNotificationChannel(Channels.GROUP).group)
    }

    @Test
    fun theFirstAccountsChannelsJoinItsGroupOnceItsNameIsKnown() {
        Channels.ensure(context, null, "@test:x")
        val group = manager.getNotificationChannel(Channels.DM).group
        assertEquals("@test:x", manager.getNotificationChannelGroup(group).name)
        assertEquals(group, manager.getNotificationChannel(Channels.GROUP).group)
    }

    @Test
    fun invitesHaveAChannelOfTheirOwnPerAccount() {
        Channels.ensure(context, null, "@test:x")
        Channels.ensure(context, "acc2", "@me:y")
        assertEquals(manager.getNotificationChannel(Channels.DM).group, manager.getNotificationChannel(Channels.INVITES).group)
        assertEquals(
            manager.getNotificationChannel("acc2/dm_messages").group,
            manager.getNotificationChannel("acc2/room_invites").group,
        )
    }

    @Test
    fun aRoomsOwnChannelIsInItsAccountsGroup() {
        Channels.ensure(context, "acc2", "@me:y")
        val id = Channels.customize(context, "acc2/!c:x", "C", direct = false)
        val channel = manager.getNotificationChannel(id)
        assertEquals("acc2/group_messages", channel.parentChannelId)
        assertEquals(manager.getNotificationChannel("acc2/group_messages").group, channel.group)
    }
}
