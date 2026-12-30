package pt.aguiarvieira.xmuks.feature.room

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.data.timeline.RoomThreads
import pt.aguiarvieira.xmuks.core.data.timeline.ThreadFilter
import pt.aguiarvieira.xmuks.core.data.timeline.ThreadSummary

/** The threads list as it stands: which filter, what's loaded, and whether there's more. */
@Immutable
data class ThreadsState(
    val filter: ThreadFilter = ThreadFilter.All,
    /** Null until the first page is in. */
    val threads: List<ThreadSummary>? = null,
    val nextBatch: String? = null,
    val loading: Boolean = false,
    /** gomuks couldn't answer (offline, or a gomuks without `get_threads`). */
    val failed: Boolean = false,
) {
    val hasMore: Boolean get() = threads != null && nextBatch != null
}

/** The room's threads, listed from the homeserver a page at a time. */
class ThreadActions(
    private val scope: CoroutineScope,
    private val threads: RoomThreads,
) {
    private val _state = MutableStateFlow(ThreadsState())
    val state: StateFlow<ThreadsState> = _state.asStateFlow()

    private var loading: Job? = null

    /** The newest page for [filter], from scratch (opening the list, or changing the filter). */
    fun load(filter: ThreadFilter = _state.value.filter) {
        loading?.cancel()
        _state.value = ThreadsState(filter = filter, loading = true)
        loading =
            scope.launch {
                val page = threads.page(filter)
                _state.value =
                    if (page == null) {
                        ThreadsState(filter = filter, failed = true)
                    } else {
                        ThreadsState(filter = filter, threads = page.threads, nextBatch = page.nextBatch)
                    }
            }
    }

    /** The next page, at the end of the list. */
    fun loadMore() {
        val now = _state.value
        val since = now.nextBatch ?: return
        if (now.loading || now.threads == null) return
        _state.value = now.copy(loading = true)
        loading =
            scope.launch {
                val page = threads.page(now.filter, since)
                _state.update { current ->
                    if (page == null) {
                        // What's listed stays; scrolling to the end again retries.
                        current.copy(loading = false)
                    } else {
                        val shown = current.threads.orEmpty()
                        val ids = shown.mapTo(HashSet()) { it.root.eventId }
                        current.copy(
                            threads = shown + page.threads.filter { it.root.eventId !in ids },
                            nextBatch = page.nextBatch,
                            loading = false,
                        )
                    }
                }
            }
    }
}

/** What the room screen needs of the threads list: what's loaded, and asking for more. */
@Immutable
class ThreadsUi(
    val state: ThreadsState = ThreadsState(),
    val onLoad: (ThreadFilter) -> Unit = {},
    val onLoadMore: () -> Unit = {},
)
