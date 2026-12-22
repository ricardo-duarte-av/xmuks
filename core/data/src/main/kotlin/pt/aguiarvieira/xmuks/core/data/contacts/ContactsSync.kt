package pt.aguiarvieira.xmuks.core.data.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.toBitmap
import coil3.ImageLoader
import coil3.asDrawable
import coil3.request.ImageRequest
import coil3.request.allowHardware
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import pt.aguiarvieira.xmuks.core.data.media.MediaUrls
import pt.aguiarvieira.xmuks.core.data.prefs.PreferenceStore
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.rooms.RoomListRepository
import pt.aguiarvieira.xmuks.core.database.XmuksDatabase
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

/**
 * Keeps an account's phone contacts (its DM partners) in step with its DMs, while the setting is on
 * and we may write contacts; turning it off takes them away again. Each account has its own (an
 * Android account named after its Matrix user), and leaves the others' be.
 */
class ContactsSync(
    private val context: Context,
    private val contacts: PhoneContacts,
    private val rooms: RoomListRepository,
    private val preferences: PreferenceStore,
    private val database: XmuksDatabase,
    private val images: ImageLoader,
    private val scope: CoroutineScope,
    /** Every signed-in account's Matrix user: one account's sync leaves the others' contacts be. */
    private val signedInUsers: suspend () -> Set<String> = { emptySet() },
    /** The names and avatars we gave people: their contacts have those. */
    private val overrides: Flow<ProfileOverrides> = flowOf(ProfileOverrides.NONE),
    private val media: MediaUrls,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What was last written, per Matrix user: its [stamp], and when (`<user>@`). */
    private val written by lazy { context.getSharedPreferences(WRITTEN_PREFS, Context.MODE_PRIVATE) }

    private val _status = MutableStateFlow<ContactsStatus?>(null)

    /** How the last pass went, for Settings to show under the switch; null while off (or not yet run). */
    val status: StateFlow<ContactsStatus?> = _status.asStateFlow()

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            val people =
                combine(rooms.directMessages(), overrides) { dms, renamed ->
                    dms
                        .mapNotNull { dm ->
                            dm.dmUserId?.let {
                                val avatar = if (renamed.hasAvatar(it)) renamed.avatar(it, null) else dm.avatarMxc
                                DmPerson(
                                    it,
                                    renamed.name(it, dm.name) ?: dm.name,
                                    media.avatar(avatar),
                                    dm.bridgeProtocol
                                )
                            }
                        }.distinctBy { it.userId }
                }.distinctUntilChanged()
            // Only our user from the sync state: the rest of it (the stream position) changes with
            // nearly every event, and must not set off a sync each time.
            val me =
                database
                    .roomListDao()
                    .meta()
                    .map { it?.userId }
                    .distinctUntilChanged()
            combine(preferences.value(Prefs.syncContacts), people, me) { on, list, user ->
                Triple(on, list, user)
            }.distinctUntilChanged().debounce(SETTLE_MS).collect { (on, list, me) ->
                if (allowed()) withContext(Dispatchers.IO) { pass(on, list, me) }
            }
        }
    }

    /** One pass: [me]'s contacts made to match [list] while [on], or taken away. */
    private suspend fun pass(
        on: Boolean,
        list: List<DmPerson>,
        me: String?,
    ) {
        runCatching {
            if (on &&
                me != null
            ) {
                val others = signedInUsers() - me
                // Every start of the account sees its DMs anew: nothing to do when
                // they're what was last written.
                val stamp = stamp(list, others)
                val inContacts = contacts.count(me)
                if (upToDate(me, stamp, inContacts == list.size)) {
                    _status.value = ContactsStatus(inContacts, list.size)
                    return@runCatching
                }
                val outcome =
                    contacts.sync(
                        me,
                        list.map { dm -> ContactPerson(dm.userId, dm.name, dm.avatarUrl, dm.network) },
                        others = others,
                        photo = ::photo,
                    )
                _status.value =
                    ContactsStatus(contacts.count(me), list.size, outcome.error?.let(::reason))
                // Someone left out: not up to date, so the next pass tries them again.
                if (outcome.failed == 0) {
                    written.edit {
                        putString(me, stamp)
                        putLong(me + AT, clock())
                    }
                }
            } else if (me != null) {
                // Off for this account: its contacts go, another account's stay.
                _status.value = null
                contacts.clear(me)
            } else if (signedInUsers().isEmpty()) {
                // Signed out, and nobody left whose contacts they could be.
                _status.value = null
                contacts.clear()
            }
        }.onFailure {
            if (it is CancellationException) throw it
            Log.w(TAG, "Contacts sync failed", it)
            if (on && me != null) {
                val count = runCatching { contacts.count(me) }.getOrDefault(0)
                _status.value = ContactsStatus(count, list.size, reason(it))
            }
        }
    }

    /** What went wrong, in a line. */
    private fun reason(error: Throwable): String =
        error.message?.lineSequence()?.firstOrNull() ?: error.javaClass.simpleName

    /**
     * What was last written for [me] is still what's wanted ([stamp]), less than a day ago, and its
     * contacts account is still there with everyone in it ([allThere]: contacts taken away while
     * the account stayed are written again, not left missing until the daily pass). The daily pass
     * takes another look at what may have changed outside xmuks, and fetches again an avatar that
     * couldn't be fetched (not on every start).
     */
    private fun upToDate(
        me: String,
        stamp: String,
        allThere: Boolean,
    ): Boolean =
        allThere &&
            written.getString(me, null) == stamp &&
            clock() - written.getLong(me + AT, 0) in 0 until RECHECK_MS &&
            contacts.hasAccount(me)

    /** A digest of what a sync writes: the people (names, avatars, networks) and whose contacts stay. */
    private fun stamp(
        people: List<DmPerson>,
        others: Set<String>,
    ): String {
        val text =
            buildString {
                append(STAMP_VERSION).append('\n')
                people.sortedBy { it.userId }.forEach { append(it).append('\n') }
                others.sorted().forEach { append(it).append('\n') }
            }
        return MessageDigest
            .getInstance("SHA-256")
            .digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun allowed() =
        listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS).all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    /**
     * [url]'s avatar as a JPEG for Contacts, or null when it can't be had (in time): the person is
     * written without it, and it's tried again on a later pass.
     */
    private suspend fun photo(url: String): ByteArray? =
        runCatching { withTimeoutOrNull(PHOTO_TIMEOUT_MS) { fetchPhoto(url) } }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()

    private suspend fun fetchPhoto(url: String): ByteArray? {
        val request =
            ImageRequest
                .Builder(context)
                .data(url)
                .allowHardware(false)
                .size(PHOTO_PX)
                .build()
        val bitmap =
            images
                .execute(request)
                .image
                ?.asDrawable(context.resources)
                ?.toBitmap() ?: return null
        return ByteArrayOutputStream()
            .also {
                bitmap.compress(
                    Bitmap.CompressFormat.JPEG,
                    JPEG_QUALITY,
                    it
                )
            }.toByteArray()
    }

    private companion object {
        /** Syncs come in bursts: write once they settle. */
        const val SETTLE_MS = 3_000L
        const val PHOTO_PX = 256
        const val PHOTO_TIMEOUT_MS = 15_000L
        const val TAG = "ContactsSync"
        const val JPEG_QUALITY = 85
        const val WRITTEN_PREFS = "contacts-written"
        const val AT = "@"
        const val RECHECK_MS = 24L * 60 * 60 * 1000

        /** Bumped when what a sync writes changes: every account then syncs once more. */
        const val STAMP_VERSION = 1
    }
}

/**
 * How an account's contacts stand: [inContacts] of its [people] DM partners are in the phone's
 * Contacts; [error], why the last pass couldn't write some (or any) of them.
 */
data class ContactsStatus(
    val inContacts: Int,
    val people: Int,
    val error: String? = null,
)

private data class DmPerson(
    val userId: String,
    val name: String,
    val avatarUrl: String?,
    val network: String?,
)
