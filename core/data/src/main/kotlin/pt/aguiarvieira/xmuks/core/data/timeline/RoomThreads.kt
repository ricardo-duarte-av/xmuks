package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import pt.aguiarvieira.xmuks.core.network.ExecClient
import pt.aguiarvieira.xmuks.core.network.ExecMode
import pt.aguiarvieira.xmuks.core.network.ExecResult
import pt.aguiarvieira.xmuks.core.protocol.Event
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson

/** Which of a room's threads to list (`include` in the threads API). */
enum class ThreadFilter(
    val include: String,
) {
    All("all"),

    /** Only threads we wrote in, or started. */
    Mine("participated"),
}

/** One thread in the list: its root as the timeline shows it, how many messages, and the newest. */
data class ThreadSummary(
    val root: TimelineItem.Message,
    val replies: Int,
    val latest: TimelineItem.Message?,
) {
    /** When it last moved: its newest message, else the root. */
    val activeAt: Long get() = latest?.timestamp ?: root.timestamp
}

/** A page of threads, most recently active first; [nextBatch] null at the end. */
data class ThreadsPage(
    val threads: List<ThreadSummary>,
    val nextBatch: String?,
)

/**
 * A room's threads, a page at a time from the homeserver (gomuks' `get_threads`, MSC3440's
 * `/threads`). Roots come with their thread's count and newest message, which gomuks stores.
 */
class RoomThreads(
    private val roomId: String,
    private val request: suspend (JsonObject) -> JsonElement?,
    private val items: suspend (TimelineSnapshot) -> List<TimelineItem>,
) {
    constructor(
        roomId: String,
        exec: ExecClient,
        items: suspend (TimelineSnapshot) -> List<TimelineItem>,
    ) : this(
        roomId,
        { params -> (exec.exec("get_threads", params, ExecMode.Read) as? ExecResult.Ok)?.data },
        items,
    )

    /** The page after [since] (the newest without it); null when gomuks can't answer. */
    suspend fun page(
        filter: ThreadFilter,
        since: String? = null,
    ): ThreadsPage? {
        val params =
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("include", JsonPrimitive(filter.include))
                since?.let { put("since", JsonPrimitive(it)) }
                put("limit", JsonPrimitive(PAGE))
            }
        val page = request(params) as? JsonObject ?: return null
        val roots = decode(page["events"]) ?: return null
        val related = decode(page["related_events"]).orEmpty()
        val next = (page["next_batch"] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }
        return ThreadsPage(summaries(roots, related), next)
    }

    private suspend fun summaries(
        roots: List<Event>,
        related: List<Event>,
    ): List<ThreadSummary> {
        var standIn = -1L
        val key = { e: Event -> if (e.rowId != 0L) e else e.copy(rowId = standIn--) }
        val keyedRoots = roots.map(key)
        val byRowId = related.map(key).associateBy { it.rowId }
        // The newest message of each thread is built as a timeline item too, beside its root.
        val latest = keyedRoots.mapNotNull { byRowId[it.threadLatestRowId] }
        val snapshot =
            TimelineSnapshot(
                roomId,
                events = keyedRoots + latest,
                eventsByRowId = byRowId + keyedRoots.associateBy { it.rowId },
                loaded = true,
            )
        val messages = items(snapshot).filterIsInstance<TimelineItem.Message>().associateBy { it.eventId }
        return keyedRoots.mapNotNull { root ->
            val item = messages[root.eventId] ?: return@mapNotNull null
            val newest = byRowId[root.threadLatestRowId]?.let { messages[it.eventId] }
            ThreadSummary(item, maxOf(item.threadReplies, root.threadSize()), newest)
        }
    }

    private fun decode(json: JsonElement?): List<Event>? =
        json?.let {
            runCatching { GomuksJson.decodeFromJsonElement(ListSerializer(Event.serializer()), it) }.getOrNull()
        }

    private companion object {
        const val PAGE = 30
    }
}
