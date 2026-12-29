package pt.aguiarvieira.xmuks.core.data.scheduled

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import pt.aguiarvieira.xmuks.core.data.outbox.Outbox
import pt.aguiarvieira.xmuks.core.database.outbox.OutboxEntity
import pt.aguiarvieira.xmuks.core.database.outbox.OutboxState
import pt.aguiarvieira.xmuks.core.network.ExecClient
import pt.aguiarvieira.xmuks.core.network.ExecMode
import pt.aguiarvieira.xmuks.core.network.ExecResult
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson

/** Whether this account can schedule messages: its gomuks has the commands and its homeserver MSC4140. */
enum class Scheduling {
    /** Not asked yet (or the last ask failed on the way). */
    Unknown,
    Available,

    /** gomuks doesn't know the commands (not xmuks' fork, or an older build of it). */
    NoGomuks,

    /** The homeserver doesn't do delayed events (or has them turned off). */
    NoServer,
}

/** A message the homeserver will send later. */
data class ScheduledMessage(
    val delayId: String,
    val roomId: String,
    /** When it goes (this device's clock, give or take the server's). */
    val sendAt: Long,
    /** Its content as it will be sent (decrypted); null when it couldn't be read. */
    val content: JsonObject?,
    /** An `m.sticker` event rather than an `m.room.message`. */
    val sticker: Boolean = false,
)

/** One still on this phone: being handed to gomuks, or refused by it. */
data class PendingSchedule(
    val localId: String,
    val roomId: String,
    val sendAt: Long,
    /** What `send_delayed_message` was asked to send. */
    val params: JsonObject,
    /** Why gomuks refused it; null while it's on its way. */
    val error: String?,
)

/**
 * Scheduled messages (MSC4140 delayed events through xmuks' gomuks fork). Scheduling goes through
 * the durable outbox ([Outbox.sendMessage] with a send time); this lists what the homeserver holds,
 * and cancels, sends now or moves it. gomuks says nothing when one goes out, so the list is fetched
 * when asked for and after each change.
 */
class ScheduledMessages(
    private val exec: ExecClient,
    private val outbox: Outbox,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _scheduled = MutableStateFlow<List<ScheduledMessage>?>(null)
    private val _availability = MutableStateFlow(Scheduling.Unknown)
    private val refreshing = Mutex()

    /** Everything scheduled on the server, soonest first; null until first fetched. */
    val scheduled: StateFlow<List<ScheduledMessage>?> = _scheduled.asStateFlow()

    val availability: StateFlow<Scheduling> = _availability.asStateFlow()

    init {
        // Once gomuks has one, it's on the server: show it there.
        outbox.accepted
            .filter { it == Outbox.SEND_DELAYED_MESSAGE }
            .onEach { refresh() }
            .launchIn(scope)
    }

    /** [roomId]'s scheduled messages: those on the server, and those still on their way to it. */
    fun inRoom(roomId: String): Flow<RoomSchedule> =
        combine(_scheduled, outbox.observe(roomId)) { all, entries ->
            RoomSchedule(
                scheduled = all?.filter { it.roomId == roomId },
                pending = entries.mapNotNull(::pendingOf),
            )
        }

    /** Fetches the list again. Returns why it couldn't, if it couldn't. */
    suspend fun refresh(): String? =
        refreshing.withLock {
            val found = mutableListOf<ScheduledMessage>()
            var next: String? = null
            repeat(MAX_PAGES) {
                val params = buildJsonObject { next?.let { put("next_batch", JsonPrimitive(it)) } }
                when (val result = exec.exec(GET_DELAYED_EVENTS, params, ExecMode.Read)) {
                    is ExecResult.Ok -> {
                        val page = result.data as? JsonObject ?: return@withLock null
                        (page["scheduled"] as? JsonArray).orEmpty().mapNotNullTo(found, ::messageOf)
                        next = page.string("next_batch")
                    }

                    is ExecResult.CommandError -> {
                        _availability.value = unavailable(result.message)
                        return@withLock result.message
                    }

                    is ExecResult.NetworkError -> {
                        return@withLock result.cause.message ?: result.cause.javaClass.simpleName
                    }
                }
                if (next == null) {
                    _availability.value = Scheduling.Available
                    _scheduled.value = found.sortedBy { it.sendAt }
                    return@withLock null
                }
            }
            _scheduled.value = found.sortedBy { it.sendAt }
            null
        }

    /** Never sent. Returns why not, if it couldn't be cancelled. */
    suspend fun cancel(delayId: String): String? = update(delayId, "cancel")

    /** Sent now rather than at its time. */
    suspend fun sendNow(delayId: String): String? = update(delayId, "send")

    /** Moved to [sendAt]. */
    suspend fun reschedule(
        delayId: String,
        sendAt: Long,
    ): String? {
        val params =
            buildJsonObject {
                put("delay_id", JsonPrimitive(delayId))
                put("delay_ms", JsonPrimitive((sendAt - clock()).coerceAtLeast(MIN_DELAY_MS)))
            }
        return when (val result = exec.exec(RESCHEDULE, params, ExecMode.Write)) {
            is ExecResult.Ok -> {
                val newId = (result.data as? JsonObject)?.string("delay_id")
                if (newId != null) {
                    _scheduled.update { list ->
                        list
                            ?.map { if (it.delayId == delayId) it.copy(delayId = newId, sendAt = sendAt) else it }
                            ?.sortedBy { it.sendAt }
                    }
                }
                refresh()
                null
            }

            else -> {
                refresh()
                result.problem()
            }
        }
    }

    private suspend fun update(
        delayId: String,
        action: String,
    ): String? {
        val params =
            buildJsonObject {
                put("delay_id", JsonPrimitive(delayId))
                put("action", JsonPrimitive(action))
            }
        val result = exec.exec(UPDATE_DELAYED_EVENT, params, ExecMode.Write)
        if (result is ExecResult.Ok) _scheduled.update { list -> list?.filterNot { it.delayId == delayId } }
        refresh()
        return if (result is ExecResult.Ok) null else result.problem()
    }

    /** One gomuks refused (or may not have got): tried again, as it was. */
    suspend fun retry(localId: String) = outbox.resend(localId)

    suspend fun discard(localId: String) = outbox.discard(localId)

    private fun messageOf(element: JsonElement): ScheduledMessage? {
        val item = element as? JsonObject ?: return null
        // Delayed state events (call memberships' "leave" fallbacks) aren't messages.
        if (item["state_key"].let { it != null && it !is JsonNull }) return null
        val delayId = item.string("delay_id") ?: return null
        val roomId = item.string("room_id") ?: return null
        val encrypted = item.string("type") == ENCRYPTED
        val type = if (encrypted) item.string("decrypted_type") else item.string("type")
        // One that couldn't be read is still ours to cancel.
        if (encrypted && type == null) return ScheduledMessage(delayId, roomId, sendAtOf(item), null)
        if (type != MESSAGE && type != STICKER) return null
        val content = item[if (encrypted) "decrypted" else "content"] as? JsonObject
        return ScheduledMessage(delayId, roomId, sendAtOf(item), content, sticker = type == STICKER)
    }

    private fun sendAtOf(item: JsonObject): Long =
        (item["send_ts"] as? JsonPrimitive)?.longOrNull
            ?: (
                ((item["running_since"] as? JsonPrimitive)?.longOrNull ?: 0L) +
                    ((item["delay"] as? JsonPrimitive)?.longOrNull ?: 0L)
            )

    private fun pendingOf(entry: OutboxEntity): PendingSchedule? {
        if (entry.command != Outbox.SEND_DELAYED_MESSAGE) return null
        val params = runCatching { GomuksJson.parseToJsonElement(entry.params).jsonObject }.getOrNull() ?: return null
        return PendingSchedule(
            localId = entry.localId,
            roomId = entry.roomId,
            sendAt = (params[Outbox.SEND_AT] as? JsonPrimitive)?.longOrNull ?: entry.createdAt,
            params = params,
            error = entry.error ?: if (entry.state == OutboxState.Unknown.name) UNKNOWN_FATE else null,
        )
    }

    companion object {
        const val GET_DELAYED_EVENTS = "get_delayed_events"
        private const val UPDATE_DELAYED_EVENT = "update_delayed_event"
        private const val RESCHEDULE = "reschedule_delayed_message"
        private const val ENCRYPTED = "m.room.encrypted"
        private const val MESSAGE = "m.room.message"
        private const val STICKER = "m.sticker"
        private const val MAX_PAGES = 10
        private const val MIN_DELAY_MS = 1_000L
        private const val UNKNOWN_FATE = "It may or may not have been scheduled"

        /** What an error from `get_delayed_events` says about scheduling here. */
        internal fun unavailable(message: String): Scheduling =
            when {
                message.contains("unknown command", ignoreCase = true) -> Scheduling.NoGomuks

                message.contains("M_UNRECOGNIZED") ||
                    message.contains("M_NOT_FOUND") ||
                    message.contains("delayed events", ignoreCase = true) -> Scheduling.NoServer

                else -> Scheduling.Unknown
            }
    }
}

/** A room's scheduled messages. */
data class RoomSchedule(
    /** On the server, soonest first; null until fetched. */
    val scheduled: List<ScheduledMessage>? = null,
    /** Still on this phone (or refused). */
    val pending: List<PendingSchedule> = emptyList(),
) {
    val count: Int get() = scheduled.orEmpty().size + pending.size
}

private fun ExecResult.problem(): String? =
    when (this) {
        is ExecResult.Ok -> null
        is ExecResult.CommandError -> message
        is ExecResult.NetworkError -> cause.message ?: cause.javaClass.simpleName
    }

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
