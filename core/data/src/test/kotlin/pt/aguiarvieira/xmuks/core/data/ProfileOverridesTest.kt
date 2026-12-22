package pt.aguiarvieira.xmuks.core.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.profile.ProfileNote
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.profile.isEncrypted
import pt.aguiarvieira.xmuks.core.data.profile.withField
import pt.aguiarvieira.xmuks.core.data.push.personalised
import pt.aguiarvieira.xmuks.core.notify.PushInvite
import pt.aguiarvieira.xmuks.core.notify.PushMessage
import pt.aguiarvieira.xmuks.core.notify.PushPayload
import pt.aguiarvieira.xmuks.core.notify.PushUser
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson

class ProfileOverridesTest {
    private fun json(s: String): JsonObject = GomuksJson.parseToJsonElement(s).jsonObject

    private fun overrides(s: String) = ProfileOverrides.parse(json(s))

    @Test
    fun `names and avatars replace the real ones, separately`() {
        val parsed = overrides("""{"@bob:x":{"displayname":"Bobby"},"@ann:x":{"avatar_url":"mxc://x/ann"}}""")
        assertEquals("Bobby", parsed.name("@bob:x", "Bob"))
        assertEquals("mxc://x/bob", parsed.avatar("@bob:x", "mxc://x/bob"))
        assertEquals("Ann", parsed.name("@ann:x", "Ann"))
        assertEquals("mxc://x/ann", parsed.avatar("@ann:x", null))
        assertEquals("Eve", parsed.name("@eve:x", "Eve"))
    }

    @Test
    fun `null shows them as if they had none`() {
        val parsed = overrides("""{"@bob:x":{"displayname":null,"avatar_url":null}}""")
        assertTrue(parsed.hasName("@bob:x"))
        assertNull(parsed.name("@bob:x", "Bob"))
        assertNull(parsed.avatar("@bob:x", "mxc://x/bob"))
    }

    @Test
    fun `wrong types, invalid IDs and the encrypted form don't count`() {
        assertTrue(
            overrides("""{"@bob:x":{"displayname":7,"avatar_url":{}},"@ann:x":"Ann","bob":{"displayname":"B"},"@eve:x":{"avatar_url":"https://x/e"}}""")
                .isEmpty(),
        )
        assertTrue(overrides("""{"encrypted":{"ciphertext":"abc"}}""").isEmpty())
        assertTrue(ProfileOverrides.parse(null).isEmpty())
        assertTrue(json("""{"encrypted":{"ciphertext":"abc"}}""").isEncrypted())
        assertFalse(json("""{"@bob:x":{}}""").isEncrypted())
    }

    @Test
    fun `our own profile is never overridden`() {
        val parsed = overrides("""{"@me:x":{"displayname":"Me!"},"@bob:x":{"displayname":"Bobby"}}""").without("@me:x")
        assertEquals("Me", parsed.name("@me:x", "Me"))
        assertEquals("Bobby", parsed.name("@bob:x", "Bob"))
    }

    @Test
    fun `changing one field keeps everything else`() {
        val stored = json("""{"@bob:x":{"displayname":"Bobby","m.tz":"Europe/Lisbon","avatar_url":null},"@ann:x":{"x":1},"odd":[2]}""")
        val renamed = stored.withField("@bob:x", "displayname", JsonPrimitive("Rob"))
        assertEquals(
            json("""{"@bob:x":{"displayname":"Rob","m.tz":"Europe/Lisbon","avatar_url":null},"@ann:x":{"x":1},"odd":[2]}"""),
            renamed,
        )
        assertEquals(JsonNull, renamed.withField("@bob:x", "displayname", null).getValue("@bob:x").jsonObject["avatar_url"])
    }

    @Test
    fun `someone left with nothing goes`() {
        val stored = json("""{"@bob:x":{"displayname":"Bobby"},"@ann:x":{"displayname":"Annie"}}""")
        assertEquals(json("""{"@ann:x":{"displayname":"Annie"}}"""), stored.withField("@bob:x", "displayname", null))
        assertEquals(stored, stored.withField("@eve:x", "displayname", null))
    }

    @Test
    fun `notes show formatted and are edited as plain text`() {
        val note =
            ProfileNote.parse(
                json("""{"m.text":[{"mimetype":"text/html","body":"<b>Plumber</b>"},{"body":"**Plumber**"}]}"""),
            )
        assertEquals(ProfileNote("<b>Plumber</b>", "**Plumber**"), note)
        assertEquals(ProfileNote("a &lt; b", "a < b"), ProfileNote.parse(json("""{"m.text":[{"body":"a < b"}]}""")))
        assertNull(ProfileNote.parse(json("""{"m.text":[]}""")))
        assertNull(ProfileNote.content("  "))
        assertEquals(json("""{"n":[{"body":"hi"}]}""")["n"], ProfileNote.content(" hi "))
    }

    private fun push(roomName: String) =
        PushPayload(
            messages =
                listOf(
                    PushMessage(
                        timestamp = 1,
                        eventId = "\$e",
                        roomId = "!r",
                        roomName = roomName,
                        sender = PushUser("@bob:x", "Bob", "bob.png"),
                        self = PushUser("@me:x", "Me"),
                        text = "hi",
                    ),
                ),
            invites =
                listOf(
                    PushInvite(timestamp = 1, roomId = "!i", inviter = PushUser("@bob:x", "Bob"), self = PushUser("@me:x", "Me")),
                ),
        )

    @Test
    fun `pushes name people as we do`() =
        runBlocking {
            val bobby = overrides("""{"@bob:x":{"displayname":"Bobby","avatar_url":"mxc://x/bobby"}}""")
            val shown = push("Plumbers").personalised(bobby, room = { null }, mediaUrl = { "url:$it" })
            assertEquals(PushUser("@bob:x", "Bobby", "url:mxc://x/bobby"), shown.messages.single().sender)
            assertEquals("Plumbers", shown.messages.single().roomName)
            assertEquals(
                "Bobby",
                shown.invites
                    .single()
                    .inviter.name
            )
            // An unnamed DM not synced yet: gomuks calls it after the sender.
            val dm = push("Bob").personalised(bobby, room = { null }, mediaUrl = { it })
            assertEquals("Bobby", dm.messages.single().roomName)
            val untouched = push("Bob")
            assertSame(untouched, untouched.personalised(ProfileOverrides.NONE, room = { null }, mediaUrl = { it }))
        }
}
