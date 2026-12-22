package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import pt.aguiarvieira.xmuks.core.data.connection.toResult
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.profile.shownName
import pt.aguiarvieira.xmuks.core.database.XmuksDatabase
import pt.aguiarvieira.xmuks.core.network.ExecClient
import pt.aguiarvieira.xmuks.core.network.ExecMode
import pt.aguiarvieira.xmuks.core.protocol.Event
import pt.aguiarvieira.xmuks.core.protocol.Galleries
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson
import pt.aguiarvieira.xmuks.core.protocol.PaginationResponse

/** One piece of a room's media: an image, video, audio or file message, who sent it and when. */
data class GalleryItem(
    val eventId: String,
    /** Unique per item: the event ID, plus the position for one of an MSC4274 gallery's items. */
    val key: String,
    val senderName: String,
    val timestamp: Long,
    /** [MessageContent.Image], [MessageContent.Video], [MessageContent.Audio] or [MessageContent.File]. */
    val content: MessageContent,
)

/** A page of media, newest first, and where the next (older) one starts; null when there's no more. */
data class GalleryPage(
    val items: List<GalleryItem>,
    val before: Long?,
)

/**
 * A room's media, paged backwards through its timeline with gomuks' `paginate` — on its own, never
 * touching the timeline the room screen holds. Deleted messages and edits are left out.
 */
class RoomGallery(
    private val exec: ExecClient,
    database: XmuksDatabase,
    private val overrides: Flow<ProfileOverrides> = flowOf(ProfileOverrides.NONE),
) {
    private val dao = database.roomListDao()

    /** Media older than timeline row [before] (0: the newest). */
    suspend fun page(
        roomId: String,
        before: Long,
        limit: Int = PAGE,
    ): Result<GalleryPage> {
        val params =
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("max_timeline_id", JsonPrimitive(before))
                put("limit", JsonPrimitive(limit))
            }
        return exec.exec("paginate", params, ExecMode.Read).toResult().mapCatching { data ->
            val page = GomuksJson.decodeFromJsonElement(PaginationResponse.serializer(), data)
            val names = names(roomId)
            val renamed = overrides.first()
            // Older history gomuks fetched from the homeserver gets negative row IDs, below every
            // other; only 0 means "none".
            val oldest = page.events.mapNotNull { it.timelineRowId.takeIf { id -> id != 0L } }.minOrNull()
            GalleryPage(
                items =
                    page.events
                        .sortedByDescending { it.timestamp }
                        .flatMap { event -> itemsOf(event, renamed.shownName(event.sender, names[event.sender])) },
                before = oldest?.takeIf { page.hasMore && page.events.isNotEmpty() },
            )
        }
    }

    /**
     * The room's media from the newest down to [eventId]'s page: everything newer than it (for the
     * viewer to swipe to) and where the older ones start. gomuks pages only backwards, so this walks
     * down from the newest — read from its database, so quick for anything near recent. Null when
     * the event isn't within [maxPages] pages.
     */
    suspend fun window(
        roomId: String,
        eventId: String,
        maxPages: Int = WINDOW_PAGES,
    ): Result<GalleryPage?> =
        runCatching {
            val items = mutableListOf<GalleryItem>()
            var before = 0L
            repeat(maxPages) {
                val page = page(roomId, before).getOrThrow()
                items += page.items
                if (page.items.any { it.eventId == eventId }) return@runCatching GalleryPage(items, page.before)
                before = page.before ?: return@runCatching null
            }
            null
        }

    /** A media message's file, or each of a gallery's (MSC4274); none for anything else. */
    private fun itemsOf(
        event: Event,
        sender: String,
    ): List<GalleryItem> {
        if (event.redactedBy != null || event.relationType == "m.replace") return emptyList()
        if (event.effectiveType != "m.room.message") return emptyList()
        val content = event.effectiveContent
        val msgtype = content.str("msgtype") ?: return emptyList()
        if (msgtype in Galleries.msgtypes) {
            return galleryMessage(content, "", null)?.items.orEmpty().mapIndexed { i, media ->
                GalleryItem(event.eventId, "${event.eventId}#$i", sender, event.timestamp, media)
            }
        }
        if (msgtype !in MEDIA) return emptyList()
        val media = mediaMessage(msgtype, content, content.str("body").orEmpty()) ?: return emptyList()
        return listOf(GalleryItem(event.eventId, event.eventId, sender, event.timestamp, media))
    }

    /** Senders' names in the room, from the member events we hold. */
    private suspend fun names(roomId: String): Map<String, String> =
        dao
            .memberEvents(roomId)
            .mapNotNull { row ->
                val content = runCatching { GomuksJson.parseToJsonElement(row.content) as? JsonObject }.getOrNull()
                content?.str("displayname")?.takeIf { it.isNotBlank() }?.let { row.userId to it }
            }.toMap()

    private companion object {
        const val PAGE = 100
        const val WINDOW_PAGES = 20
        val MEDIA = setOf("m.image", "m.video", "m.audio", "m.file")
    }
}
