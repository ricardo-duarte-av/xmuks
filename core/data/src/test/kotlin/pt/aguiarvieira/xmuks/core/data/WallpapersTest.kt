package pt.aguiarvieira.xmuks.core.data

import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import pt.aguiarvieira.xmuks.core.data.media.MediaUrls
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope
import pt.aguiarvieira.xmuks.core.data.prefs.PreferenceStore
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.prefs.Wallpaper
import pt.aguiarvieira.xmuks.core.data.wallpaper.Wallpapers
import pt.aguiarvieira.xmuks.core.database.XmuksDatabase
import pt.aguiarvieira.xmuks.core.network.ExecClient
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class WallpapersTest {
    @get:Rule val folder = TemporaryFolder()

    private val db =
        XmuksDatabase.build(ApplicationProvider.getApplicationContext(), name = null, driver = AndroidSQLiteDriver())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = "http://gomuks.test".toHttpUrl()

    /** The account data written, as sent; and whether gomuks takes it. */
    private val written = mutableListOf<String>()
    private var accepts = true
    private val http =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                written += Buffer().also { chain.request().body?.writeTo(it) }.readUtf8()
                Response
                    .Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (accepts) 200 else 418)
                    .message("-")
                    .body((if (accepts) "{}" else """{"errcode":"M_UNKNOWN","error":"no"}""").toResponseBody())
                    .build()
            }.build()

    private val preferences by lazy {
        PreferenceStore(
            ExecClient(http, { server }, Dispatchers.IO),
            db,
            PreferenceDataStoreFactory.create(scope = scope) { folder.root.resolve("test.preferences_pb") },
        )
    }
    private val dir by lazy { folder.root.resolve("wallpapers") }
    private var uploaded: Result<String> = Result.success("mxc://x/new")
    private val wallpapers by lazy {
        Wallpapers(preferences, MediaUrls { server }, dir, scope, { _, _, _ -> uploaded }, { "picture".toByteArray() })
    }
    private val picked = Uri.parse("content://photos/1")

    @After
    fun close() {
        scope.cancel()
        db.close()
    }

    private suspend fun here(roomId: String? = null) =
        preferences
            .layers(roomId)
            .first()
            .lookup(Prefs.wallpaper, if (roomId == null) PrefScope.Device else PrefScope.RoomDevice)

    private fun files() = dir.listFiles().orEmpty().toList()

    @Test
    fun `kept on the phone, it's a file of ours, and nothing is sent`() =
        runBlocking {
            wallpapers.keepLocal(picked, "!r").getOrThrow()
            assertEquals("picture", files().single().readText())
            assertEquals(here("!r"), Wallpaper.Image(wallpapers.url(here("!r"))!!))
            assertNull("another room has none", here("!other"))
            val first = files().single()
            wallpapers.keepLocal(picked, "!r").getOrThrow()
            assertFalse("the one replaced goes", first.exists())
            assertEquals(1, files().size)
            assertTrue(written.isEmpty())
        }

    @Test
    fun `an upload goes to the account, and this phone's own makes way`() =
        runBlocking {
            wallpapers.keepLocal(picked, null).getOrThrow()
            wallpapers.upload(picked, null).getOrThrow()
            assertTrue(written.single(), """"xmuks_wallpaper":"mxc://x/new"""" in written.single())
            assertNull(here())
            assertTrue(files().isEmpty())
        }

    @Test
    fun `what fails changes nothing`() =
        runBlocking {
            wallpapers.keepLocal(picked, null).getOrThrow()
            val before = here()
            uploaded = Result.failure(IOException("offline"))
            assertEquals("offline", wallpapers.upload(picked, null).exceptionOrNull()?.message)
            assertTrue(written.isEmpty())
            uploaded = Result.success("mxc://x/new")
            accepts = false
            assertTrue(wallpapers.upload(picked, null).isFailure)
            assertEquals(before, here())
            assertEquals(1, files().size)
        }

    @Test
    fun `none in a room is an empty value in its account data`() =
        runBlocking {
            wallpapers.keepLocal(picked, "!r").getOrThrow()
            wallpapers.none("!r").getOrThrow()
            assertTrue(written.single(), """"xmuks_wallpaper":""""" in written.single())
            assertTrue(written.single(), """"room_id":"!r"""" in written.single())
            assertNull(here("!r"))
        }

    @Test
    fun `removing takes this phone's first, then the account's`() =
        runBlocking {
            wallpapers.keepLocal(picked, null).getOrThrow()
            wallpapers.remove(null).getOrThrow()
            assertNull(here())
            assertTrue(written.isEmpty())
            wallpapers.remove(null).getOrThrow()
            assertFalse(written.single(), "xmuks_wallpaper" in written.single())
        }

    @Test
    fun `only our own files load, and signing out deletes them`() =
        runBlocking {
            wallpapers.keepLocal(picked, null).getOrThrow()
            assertNull(wallpapers.url(Wallpaper.Image("file:///data/data/app/databases/xmuks.db")))
            assertNull(wallpapers.url(Wallpaper.Image("file://${dir.path}/../secret")))
            assertNull(wallpapers.url(Wallpaper.None))
            assertEquals("http://gomuks.test/_gomuks/media/x/new", wallpapers.url(Wallpaper.Image("mxc://x/new")))
            wallpapers.clearAccountData()
            assertFalse(dir.exists())
        }
}
