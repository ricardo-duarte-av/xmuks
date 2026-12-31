package pt.aguiarvieira.xmuks.core.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PushCodecTest {
    private val key = ByteArray(32).also(SecureRandom()::nextBytes)

    /** As gomuks' encryptPush: iv ‖ AES-GCM(ciphertext+tag), then base64 by the gateway. */
    private fun seal(
        plain: String,
        with: ByteArray = key,
    ): String {
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(with, "AES"), GCMParameterSpec(128, iv))
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain.toByteArray()))
    }

    private val sample =
        """
        {"messages": [{"timestamp": 1790683133314, "event_id": "${'$'}e", "event_rowid": 5, "room_id": "!r:s",
          "room_name": "Alice", "room_avatar": "_gomuks/media/s/a?encrypted=false&fallback=A",
          "sender": {"id": "@alice:s", "name": "Alice"}, "self": {"id": "@me:s", "name": "Me"},
          "text": "hi", "sound": true, "extra": 1}],
         "dismiss": [{"room_id": "!old:s", "read_up_to": "${'$'}x", "ts": 1}],
         "image_auth": "tok"}
        """

    @Test
    fun `opens what gomuks seals`() {
        val payload = PushCodec.open(seal(sample), key)!!
        val message = payload.messages.single()
        assertEquals("Alice", message.roomName)
        assertEquals("@alice:s", message.sender.id)
        assertTrue(message.sound)
        assertEquals("!old:s", payload.dismiss.single().roomId)
        assertEquals("tok", payload.imageAuth)
        assertEquals(false, message.isDm) // older gomuks: no is_dm at all
    }

    @Test
    fun `the fork's invites open, without messages`() {
        val invite =
            """
            {"invites": [{"timestamp": 1790683133314, "room_id": "!r:s", "is_dm": true,
              "inviter": {"id": "@alice:s", "name": "Alice", "avatar": "_gomuks/media/s/a"},
              "self": {"id": "@me:s", "name": "Me"}, "reason": "hi"}],
             "image_auth": "tok"}
            """
        val payload = PushCodec.open(seal(invite), key)!!
        val opened = payload.invites.single()
        assertTrue(payload.messages.isEmpty())
        assertEquals("!r:s", opened.roomId)
        assertNull(opened.roomName)
        assertTrue(opened.isDm)
        assertEquals("Alice", opened.inviter.name)
        assertEquals("hi", opened.reason)
        assertTrue(PushCodec.open(seal(sample), key)!!.invites.isEmpty())
    }

    @Test
    fun `a push opens as the account whose key sealed it`() {
        val other = ByteArray(32).also(SecureRandom()::nextBytes)
        val keys = listOf("first" to key, "second" to other)
        assertEquals("second", PushCodec.openWithAny(seal(sample, other), keys)?.first)
        assertEquals("first", PushCodec.openWithAny(seal(sample, key), keys)?.first)
        assertNull(PushCodec.openWithAny(seal(sample, ByteArray(32)), keys))
    }

    @Test
    fun `newer gomuks marks DMs`() {
        val payload = PushCodec.open(seal(sample.replace("\"room_name\": \"Alice\",", "\"room_name\": \"Alice\", \"is_dm\": true,")), key)!!
        assertTrue(payload.messages.single().isDm)
    }

    @Test
    fun `a per-message profile shows as profile via sender, apart from the sender`() {
        val profile = "\"per_message_profile\": {\"id\": \"cat\", \"name\": \"Cat\", \"avatar\": \"_gomuks/media/c\"},"
        val sealed = seal(sample.replace("\"text\": \"hi\",", "$profile \"text\": \"hi\","))
        val message = PushCodec.open(sealed, key)!!.messages.single()
        assertEquals("Cat via Alice", message.author.name)
        assertEquals("_gomuks/media/c", message.author.avatar)
        assertTrue(message.author.id != message.sender.id)
        assertEquals("Cat", message.authorName)
    }

    @Test
    fun `without a per-message profile the sender is the author`() {
        val message = PushCodec.open(seal(sample), key)!!.messages.single()
        assertEquals(message.sender, message.author)
        assertEquals("Alice", message.authorName)
    }

    private fun withCall(call: String): PushMessage = PushCodec.open(seal(sample.replace("\"text\": \"hi\",", "$call \"text\": \"hi\",")), key)!!.messages.single()

    @Test
    fun `a DM's call rings until it expires`() {
        val message = withCall("\"call\": {\"expires_at\": 1790683163314, \"rings\": true},")
        assertTrue(message.rings)
        assertTrue(message.isCall)
        assertFalse(message.callEnded)
        assertEquals(1790683163314L, message.ringsUntil)
    }

    @Test
    fun `a group call or one the push rules keep quiet doesn't ring`() {
        val group = withCall("\"call\": {\"expires_at\": 1790683163314},")
        assertFalse(group.rings)
        assertTrue(group.isCall)
        val quiet =
            withCall("\"call\": {\"expires_at\": 1790683163314, \"rings\": true},").copy(sound = false)
        assertFalse(quiet.rings)
    }

    @Test
    fun `an ended call doesn't ring`() {
        val message = withCall("\"call\": {\"ended\": true, \"rings\": true},")
        assertTrue(message.callEnded)
        assertFalse(message.rings)
        assertNull(message.ringsUntil)
    }

    @Test
    fun `the fork's older rtc still rings`() {
        val message = withCall("\"rtc\": {\"type\": \"ring\", \"intent\": \"video\", \"expires_at\": 5},")
        assertTrue(message.rings)
        assertFalse(message.callEnded)
        assertEquals(5L, message.ringsUntil)
        assertFalse(
            PushCodec
                .open(seal(sample), key)!!
                .messages
                .single()
                .isCall
        )
    }

    @Test
    fun `wrong key, tampering or garbage give nothing`() {
        assertNull(PushCodec.open(seal(sample, ByteArray(32)), key))
        val sealed = Base64.getDecoder().decode(seal(sample))
        sealed[sealed.size - 1] = (sealed.last() + 1).toByte()
        assertNull(PushCodec.open(Base64.getEncoder().encodeToString(sealed), key))
        assertNull(PushCodec.open("not base64 !!", key))
    }
}
