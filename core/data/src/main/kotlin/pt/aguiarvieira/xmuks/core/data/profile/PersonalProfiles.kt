package pt.aguiarvieira.xmuks.core.data.profile

import androidx.core.text.HtmlCompat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import pt.aguiarvieira.xmuks.core.data.connection.toResult
import pt.aguiarvieira.xmuks.core.data.timeline.str
import pt.aguiarvieira.xmuks.core.database.XmuksDatabase
import pt.aguiarvieira.xmuks.core.network.ExecClient
import pt.aguiarvieira.xmuks.core.network.ExecMode
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson
import java.io.IOException

/** Our private note about someone (MSC4441): [html] to show, [text] to edit. */
data class ProfileNote(
    val html: String,
    val text: String,
) {
    companion object {
        const val TYPE_STABLE = "m.profile_annotations"
        const val TYPE_UNSTABLE = "dev.zirco.msc4441.profile_annotations"
        const val TEXT = "m.text"

        /** The note in one person's annotations; null for none. */
        fun parse(annotations: JsonObject?): ProfileNote? {
            val html = extensibleHtml(annotations)?.takeIf { it.isNotBlank() } ?: return null
            val plain =
                (annotations?.get(TEXT) as? JsonArray)
                    .orEmpty()
                    .mapNotNull { it as? JsonObject }
                    .firstOrNull { it.str("mimetype") in listOf(null, "text/plain") }
                    ?.str("body")
            return ProfileNote(html, plain ?: textOf(html))
        }

        private fun textOf(html: String) =
            HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()

        /** [text] as a note's `m.text`; null (no note) when it's blank. */
        fun content(text: String): JsonElement? =
            text.trim().takeIf { it.isNotEmpty() }?.let { body ->
                JsonArray(listOf(buildJsonObject { put("body", JsonPrimitive(body)) }))
            }
    }
}

/**
 * What we alone see about other people: the names and avatars we gave them (MSC4529) and our notes
 * (MSC4441). Both live in global account data, each one object keyed by user ID, so other clients
 * share them; the homeserver can read them.
 */
class PersonalProfiles(
    private val exec: ExecClient,
    database: XmuksDatabase,
) {
    private val dao = database.roomListDao()

    /** One change at a time: each rewrites the whole object. */
    private val writing = Mutex()

    val overrides: Flow<ProfileOverrides> =
        combine(
            stored(ProfileOverrides.TYPE_STABLE, ProfileOverrides.TYPE_UNSTABLE)
                .map { ProfileOverrides.parse(it.content) },
            dao.meta().map { it?.userId }.distinctUntilChanged(),
        ) { overrides, me -> overrides.without(me) }.distinctUntilChanged()

    fun note(userId: String): Flow<ProfileNote?> =
        stored(ProfileNote.TYPE_STABLE, ProfileNote.TYPE_UNSTABLE)
            .map { ProfileNote.parse(it.content?.get(userId) as? JsonObject) }
            .distinctUntilChanged()

    /** Names [userId] for us; blank or null goes back to their own name. */
    suspend fun setName(
        userId: String,
        name: String?,
    ): Result<Unit> = setOverride(userId, ProfileFields.DISPLAY_NAME, name?.trim()?.takeIf { it.isNotEmpty() })

    /** Gives [userId] an avatar for us (`mxc://`); null goes back to their own. */
    suspend fun setAvatar(
        userId: String,
        mxc: String?,
    ): Result<Unit> = setOverride(userId, ProfileFields.AVATAR, mxc)

    /** Our note about [userId], plain text; blank removes it. */
    suspend fun setNote(
        userId: String,
        text: String,
    ): Result<Unit> =
        edit(ProfileNote.TYPE_STABLE, ProfileNote.TYPE_UNSTABLE) {
            // Saved as it was: another client's formatting stays.
            val current = ProfileNote.parse(it[userId] as? JsonObject)?.text.orEmpty()
            if (text.trim() == current.trim()) it else it.withField(userId, ProfileNote.TEXT, ProfileNote.content(text))
        }

    private suspend fun setOverride(
        userId: String,
        field: String,
        value: String?,
    ) = edit(ProfileOverrides.TYPE_STABLE, ProfileOverrides.TYPE_UNSTABLE) {
        it.withField(userId, field, value?.let(::JsonPrimitive))
    }

    private suspend fun edit(
        stable: String,
        unstable: String,
        change: (JsonObject) -> JsonObject,
    ): Result<Unit> =
        writing.withLock {
            // Before the first full sync is in, "nothing stored" only means we don't know yet:
            // writing then would wipe what's there.
            if ((dao.meta().first()?.lastServerTs ?: 0) == 0L) {
                return@withLock Result.failure(IOException("Still syncing; try again in a moment"))
            }
            val current = stored(stable, unstable).first()
            val content = current.content ?: JsonObject(emptyMap())
            if (content.isEncrypted()) {
                return@withLock Result.failure(IOException("Another client encrypted these; xmuks can't change them"))
            }
            val updated = change(content)
            if (updated == content) return@withLock Result.success(Unit)
            val params =
                buildJsonObject {
                    put("type", JsonPrimitive(current.type))
                    put("content", updated)
                }
            exec.exec("set_account_data", params, ExecMode.Write).toResult().map { }.onSuccess {
                // The next change starts from what we hold: wait for this one to come back in a sync.
                withTimeoutOrNull(ECHO_MS) { stored(stable, unstable).first { it.content == updated } }
            }
        }

    /** The stable event where there is one, else the unstable: read, and written back to. */
    private fun stored(
        stable: String,
        unstable: String,
    ): Flow<Stored> =
        combine(dao.accountData("", stable), dao.accountData("", unstable)) { new, old ->
            if (new != null) Stored(stable, parse(new)) else Stored(unstable, old?.let(::parse))
        }

    private fun parse(json: String) = runCatching { GomuksJson.parseToJsonElement(json) as? JsonObject }.getOrNull()

    private data class Stored(
        val type: String,
        val content: JsonObject?,
    )

    private companion object {
        const val ECHO_MS = 5_000L
    }
}

/** MSC4483's encrypted form: written over in the clear, everything in it would be lost. */
internal fun JsonObject.isEncrypted() = get("encrypted") is JsonObject

/**
 * This object (user IDs to fields) with [userId]'s [field] set to [value], or taken out when null.
 * Everything else stays, whatever it is; someone left with nothing goes.
 */
internal fun JsonObject.withField(
    userId: String,
    field: String,
    value: JsonElement?,
): JsonObject {
    val fields = (get(userId) as? JsonObject).orEmpty()
    val updated = if (value == null) fields - field else fields + (field to value)
    return JsonObject(if (updated.isEmpty()) this - userId else this + (userId to JsonObject(updated)))
}
