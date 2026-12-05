package pt.aguiarvieira.xmuks.feature.room

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineSnapshot
import pt.aguiarvieira.xmuks.core.protocol.Event

/**
 * Shows an event asked for from elsewhere (a mention, a search hit, a link): in the live timeline
 * when it's loaded or a few pages back (gomuks pages from its own store first), else in a window
 * around it ([showContext], `get_event_context`). A reaction or an edit has no row of its own: the
 * message it's on is shown instead (a reaction's notification lands on the message reacted to).
 */
class EventJump(
    private val scope: CoroutineScope,
    private val timeline: Flow<TimelineSnapshot>,
    private val loadOlder: suspend () -> Unit,
    private val showContext: (eventId: String) -> Unit,
    private val fetch: suspend (eventId: String) -> Event? = { null },
) {
    private val _focus = MutableStateFlow<String?>(null)

    /** The event to land on, found in the live timeline: the screen scrolls to it, then calls [done]. */
    val focus: StateFlow<String?> = _focus.asStateFlow()

    /** The last event asked for: coming back to the screen doesn't jump again. */
    private var reached: String? = null

    fun reach(eventId: String) {
        if (eventId == reached) return
        reached = eventId
        scope.launch {
            val target = withTimeoutOrNull(RESOLVE_MS) { shownAs(eventId) } ?: eventId
            val live = withTimeoutOrNull(TIMEOUT_MS) { inLiveTimeline(target) } == true
            if (live) _focus.value = target else showContext(target)
        }
    }

    fun done() {
        _focus.value = null
    }

    /** The event whose row shows [eventId]: held in the live timeline, else asked of gomuks. */
    private suspend fun shownAs(eventId: String): String {
        val held = timeline.first { it.loaded }.events.firstOrNull { it.eventId == eventId }
        return (held ?: fetch(eventId))?.shownAs() ?: eventId
    }

    private suspend fun inLiveTimeline(eventId: String): Boolean {
        var pages = 0
        while (true) {
            // Not while what's held is being refreshed: an event newer than it (a notification's,
            // usually) is in the newest page on its way, never in an older one.
            val snapshot = timeline.first { it.loaded && !it.loadingOlder && !it.refreshing }
            if (snapshot.events.any { it.eventId == eventId }) return true
            if (!snapshot.hasMoreBefore || pages++ == PAGES) return false
            loadOlder()
        }
    }

    private companion object {
        /** How far back the live timeline is paged before a window around the event is shown instead. */
        const val PAGES = 3
        const val TIMEOUT_MS = 10_000L
        const val RESOLVE_MS = 3_000L
    }
}

/** Relations folded into the event they point at, with no row of their own. */
private val FOLDED = setOf("m.annotation", "m.replace")

/** The event whose row shows this one: the target of a reaction or an edit, else itself. */
internal fun Event.shownAs(): String = relatesTo?.takeIf { relationType in FOLDED } ?: eventId
