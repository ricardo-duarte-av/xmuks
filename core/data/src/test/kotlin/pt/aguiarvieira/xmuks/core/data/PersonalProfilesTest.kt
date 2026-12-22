package pt.aguiarvieira.xmuks.core.data

import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import pt.aguiarvieira.xmuks.core.data.profile.PersonalProfiles
import pt.aguiarvieira.xmuks.core.data.profile.ProfileNote
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.database.AccountDataEntity
import pt.aguiarvieira.xmuks.core.database.SyncMetaEntity
import pt.aguiarvieira.xmuks.core.database.XmuksDatabase
import pt.aguiarvieira.xmuks.core.network.ExecClient

@RunWith(AndroidJUnit4::class)
class PersonalProfilesTest {
    private val db =
        XmuksDatabase.build(ApplicationProvider.getApplicationContext(), name = null, driver = AndroidSQLiteDriver())

    // No server: a write that gets as far as being sent fails with "Not logged in".
    private val personal = PersonalProfiles(ExecClient(OkHttpClient(), { null }, Dispatchers.IO), db)

    @After fun close() = db.close()

    private fun store(
        type: String,
        content: String,
        synced: Boolean = true,
    ) = runBlocking {
        db.syncDao().saveMeta(SyncMetaEntity(userId = "@me:x", lastServerTs = if (synced) 1 else 0))
        db.syncDao().upsertAccountData(listOf(AccountDataEntity("", type, content, 1)))
    }

    @Test
    fun `the stable type goes before the unstable one`() =
        runBlocking {
            store(ProfileOverrides.TYPE_UNSTABLE, """{"@bob:x":{"displayname":"Old"},"@me:x":{"displayname":"Me!"}}""")
            assertEquals("Old", personal.overrides.first().name("@bob:x", "Bob"))
            assertEquals("Me", personal.overrides.first().name("@me:x", "Me"))
            store(ProfileOverrides.TYPE_STABLE, """{"@bob:x":{"displayname":"New"}}""")
            assertEquals("New", personal.overrides.first().name("@bob:x", "Bob"))
        }

    @Test
    fun `nothing is written before the first sync, or over the encrypted form`() =
        runBlocking {
            store(ProfileOverrides.TYPE_UNSTABLE, "{}", synced = false)
            assertTrue(message { setName("@bob:x", "Bobby") }.startsWith("Still syncing"))
            store(ProfileOverrides.TYPE_UNSTABLE, """{"encrypted":{"ciphertext":"abc"}}""")
            assertTrue(message { setName("@bob:x", "Bobby") }.startsWith("Another client encrypted"))
        }

    @Test
    fun `saving what's already there sends nothing`() =
        runBlocking {
            store(ProfileOverrides.TYPE_UNSTABLE, """{"@bob:x":{"displayname":"Bobby"}}""")
            assertTrue(personal.setName("@bob:x", " Bobby ").isSuccess)
            assertTrue(personal.setAvatar("@bob:x", null).isSuccess)
            store(ProfileNote.TYPE_UNSTABLE, """{"@bob:x":{"m.text":[{"mimetype":"text/html","body":"<b>Hi</b>"}]}}""")
            assertEquals(ProfileNote("<b>Hi</b>", "Hi"), personal.note("@bob:x").first())
            assertTrue("formatting kept", personal.setNote("@bob:x", "Hi").isSuccess)
            assertTrue("a change is sent", personal.setNote("@bob:x", "Hello").isFailure)
        }

    private suspend fun message(change: suspend PersonalProfiles.() -> Result<Unit>) =
        personal
            .change()
            .exceptionOrNull()
            ?.message
            .orEmpty()
}
