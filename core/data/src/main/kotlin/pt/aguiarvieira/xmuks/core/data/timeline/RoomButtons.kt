package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import pt.aguiarvieira.xmuks.core.data.outbox.Outbox
import pt.aguiarvieira.xmuks.core.database.outbox.OutboxState

/** Where a button press stands while it's in our outbox. */
enum class PressState {
    Sending,

    /** It didn't go out (or may not have): pressing again tries anew. */
    Failed,
}

/**
 * Pressing message buttons (MSC4604) in one room: command presses go through the durable outbox,
 * as a hidden command invocation or a visible message, as the button asks.
 */
class RoomButtons(
    private val roomId: String,
    private val outbox: Outbox,
) {
    /** Our presses by [pressKey]: their outbox entries. */
    private val sent = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Presses still in the outbox, by [pressKey]; gone once gomuks has them. */
    val presses: Flow<Map<String, PressState>> =
        combine(sent, outbox.observe(roomId)) { ours, entries ->
            val states = entries.associate { it.localId to it.state }
            ours
                .mapNotNull { (key, localId) ->
                    states[localId]?.let { state ->
                        key to
                            if (state == OutboxState.Queued.name) PressState.Sending else PressState.Failed
                    }
                }.toMap()
        }

    suspend fun press(press: ButtonPress) {
        val key = pressKey(press.eventId, press.button.id)
        // An earlier press that didn't go out gives way to this one.
        sent.value[key]?.let { outbox.discard(it) }
        val localId =
            if (press.command.hidden) {
                outbox.enqueue(
                    roomId,
                    "send_event",
                    buildJsonObject {
                        put("room_id", JsonPrimitive(roomId))
                        put("type", JsonPrimitive(invocationType(press)))
                        put("content", hiddenPressContent(press))
                    },
                )
            } else {
                outbox.sendMessage(roomId, visiblePressParams(roomId, press))
            }
        sent.update { it + (key to localId) }
    }
}
