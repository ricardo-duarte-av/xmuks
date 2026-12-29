package pt.aguiarvieira.xmuks.feature.room

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.data.scheduled.RoomSchedule
import pt.aguiarvieira.xmuks.core.data.scheduled.ScheduledMessages
import pt.aguiarvieira.xmuks.core.data.scheduled.Scheduling
import java.io.File

/** A room's scheduled messages, and cancelling, sending now or moving them. */
class ScheduleActions(
    private val scope: CoroutineScope,
    roomId: String,
    private val messages: ScheduledMessages,
    started: SharingStarted,
) {
    /** What's scheduled here: on the server, and still on its way there. */
    val schedule: StateFlow<RoomSchedule> = messages.inRoom(roomId).stateIn(scope, started, RoomSchedule())

    /** Whether this account can schedule at all. */
    val availability: StateFlow<Scheduling> = messages.availability

    /** Why the last change didn't go through (a toast). */
    val problem = OneShot<String>()

    /** Asks the server what's scheduled (on opening the room, and the list). */
    fun refresh() {
        scope.launch { messages.refresh() }
    }

    fun cancel(delayId: String) = act { messages.cancel(delayId) }

    fun sendNow(delayId: String) = act { messages.sendNow(delayId) }

    fun move(
        delayId: String,
        sendAt: Long,
    ) = act { messages.reschedule(delayId, sendAt) }

    fun retry(localId: String) {
        scope.launch { messages.retry(localId) }
    }

    fun discard(localId: String) {
        scope.launch { messages.discard(localId) }
    }

    private fun act(change: suspend () -> String?) {
        scope.launch { change()?.let(problem::show) }
    }
}

/** What the room screen needs for scheduling: whether it can, doing it, and what's scheduled. */
@Immutable
class ScheduleUi(
    val availability: Scheduling = Scheduling.Unknown,
    /** The draft, at that time. */
    val onSchedule: (sendAt: Long) -> Unit = {},
    /** The attachment on its preview screen, at that time. */
    val onScheduleMedia: (caption: String, spoiler: Boolean, mentionRoom: Boolean, sendAt: Long) -> Unit =
        { _, _, _, _ -> },
    /** A voice message, at that time. */
    val onScheduleVoice: (File, sendAt: Long) -> Unit = { _, _ -> },
    /** What's scheduled here. */
    val schedule: RoomSchedule = RoomSchedule(),
    /** Listing and changing them; null where there's nothing to change (previews). */
    val actions: ScheduleActions? = null,
)
