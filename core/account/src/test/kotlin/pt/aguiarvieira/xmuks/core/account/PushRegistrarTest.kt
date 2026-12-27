package pt.aguiarvieira.xmuks.core.account

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pt.aguiarvieira.xmuks.core.network.ExecClient
import java.io.IOException

class PushRegistrarTest {
    @get:Rule val tmp = TemporaryFolder()

    private object PlainCipher : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain

        override fun decrypt(sealed: ByteArray) = sealed
    }

    /** What gomuks was sent, as `register_push` params; [down] makes it unreachable. */
    private val sent = mutableListOf<JsonObject>()
    private var down = false
    private val now = 1_800_000_000_000L

    private val registrar by lazy {
        val http =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    if (down) throw IOException("unreachable")
                    val body = Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
                    sent += Json.parseToJsonElement(body).jsonObject
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()
        val exec = ExecClient(http, { "https://gomuks.example.org/".toHttpUrl() }, Dispatchers.IO, retryDelaysMs = emptyList())
        val file = tmp.newFile("push.preferences_pb").also { it.delete() }
        PushRegistrar(exec, PreferenceDataStoreFactory.create { file }, PlainCipher, {}, "app", clock = { now })
    }

    private fun JsonObject.expiration() = getValue("expiration").jsonPrimitive.long

    @Test
    fun `turning push off expires the registration now and keeps it off`() =
        runBlocking {
            registrar.tokenReceived("t1")
            assertEquals(now / 1000 + 7 * 24 * 60 * 60, sent.single().expiration())

            registrar.setEnabled(false)
            assertEquals(2, sent.size)
            assertEquals(now / 1000, sent.last().expiration())
            assertFalse(registrar.enabled.first())

            // Neither the daily renewal nor a new token registers again while it's off.
            registrar.ensureRegistered()
            registrar.tokenReceived("t2")
            assertEquals(2, sent.size)

            registrar.setEnabled(true)
            assertEquals(3, sent.size)
            assertEquals(now / 1000 + 7 * 24 * 60 * 60, sent.last().expiration())
            val data = sent.last().getValue("data").jsonObject
            assertEquals("t2", data.getValue("token").jsonPrimitive.content)
            assertTrue(registrar.enabled.first())
        }

    @Test
    fun `an expiry gomuks never got is sent again later`() =
        runBlocking {
            registrar.tokenReceived("t1")
            down = true
            registrar.setEnabled(false)
            assertEquals(1, sent.size)

            down = false
            registrar.ensureRegistered()
            assertEquals(2, sent.size)
            assertEquals(now / 1000, sent.last().expiration())

            // Once is enough.
            registrar.ensureRegistered()
            assertEquals(2, sent.size)
        }
}
