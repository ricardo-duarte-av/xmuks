package pt.aguiarvieira.xmuks.feature.room

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import pt.aguiarvieira.xmuks.core.data.timeline.ThreadFilter
import pt.aguiarvieira.xmuks.core.data.timeline.ThreadSummary
import pt.aguiarvieira.xmuks.core.designsystem.component.RoomAvatar
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Opens the threads list, where threads can be opened (not in a thread); null elsewhere. */
internal fun OverlayState.threadsOpener(onOpenThread: ((String) -> Unit)?): (() -> Unit)? =
    onOpenThread?.let { { threadsShown = true } }

/** The threads list while it's open; a thread tapped there opens as its replies chip opens it. */
@Composable
internal fun ThreadsSheetHost(
    overlays: OverlayState,
    threads: ThreadsUi,
    resolver: MediaResolver,
    onOpenThread: ((String) -> Unit)?,
) {
    if (!overlays.threadsShown || onOpenThread == null) return
    ThreadsSheet(threads, resolver, onOpen = { rootId ->
        overlays.threadsShown = false
        onOpenThread(rootId)
    }) { overlays.threadsShown = false }
}

/** The room menu's entry for the threads list, where there is one. */
@Composable
internal fun ThreadsMenuItem(
    onThreads: (() -> Unit)?,
    closeMenu: () -> Unit,
) {
    if (onThreads == null) return
    DropdownMenuItem(
        text = { Text(stringResource(R.string.threads)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_thread), null) },
        onClick = {
            closeMenu()
            onThreads()
        },
    )
}

/**
 * The room's threads, most recently active first: each root with its count and newest message.
 * Tapping one opens it, as its replies chip does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ThreadsSheet(
    threads: ThreadsUi,
    resolver: MediaResolver,
    onOpen: (rootId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val load by rememberUpdatedState(threads.onLoad)
    val more by rememberUpdatedState(threads.onLoadMore)
    val state = threads.state
    // A fresh list each time the sheet opens: threads move all the time.
    LaunchedEffect(Unit) { load(state.filter) }
    // Full height from the first frame, as the pinned list: it opens half-way and drags up.
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxHeight()) {
            Text(
                stringResource(R.string.threads),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Row(
                Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThreadFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.filter == filter,
                        onClick = { if (state.filter != filter) load(filter) },
                        label = { Text(stringResource(filterLabel(filter))) },
                    )
                }
            }
            val list = state.threads
            when {
                list == null && state.failed -> {
                    Failed { load(state.filter) }
                }

                list == null -> {
                    Loading()
                }

                list.isEmpty() -> {
                    Empty(state.filter)
                }

                else -> {
                    val listState = rememberLazyListState()
                    // Near the end: the next page (asked again once a short page leaves it near the end still).
                    LaunchedEffect(listState) {
                        snapshotFlow {
                            val info = listState.layoutInfo
                            val nearEnd =
                                (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - LOAD_AHEAD
                            nearEnd to info.totalItemsCount
                        }.distinctUntilChanged()
                            .filter { it.first }
                            .collect { more() }
                    }
                    LazyColumn(Modifier.navigationBarsPadding(), state = listState) {
                        items(list, key = { it.root.eventId }) { thread ->
                            ThreadRow(thread, resolver) { onOpen(thread.root.eventId) }
                        }
                        if (state.hasMore) {
                            item(key = "more") { Loading() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThreadRow(
    thread: ThreadSummary,
    resolver: MediaResolver,
    onClick: () -> Unit,
) {
    val root = thread.root
    ListItem(
        leadingContent = {
            RoomAvatar(root.senderName, root.sender, resolver.avatar(root.senderAvatarMxc), size = 36.dp)
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(summaryOf(root.content), maxLines = 2, overflow = TextOverflow.Ellipsis)
                LatestLine(thread)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.tapOrHold(onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                root.senderName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                remember(thread.activeAt) { activeAt(thread.activeAt) },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** "3 replies · Ana: the newest message", the count in the accent the replies chip has. */
@Composable
private fun LatestLine(thread: ThreadSummary) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (thread.replies > 0) {
            Text(
                pluralStringResource(R.plurals.thread_replies, thread.replies, thread.replies),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
        thread.latest?.let { latest ->
            Text(
                (if (thread.replies > 0) " · " else "") + latest.senderName + ": " + summaryOf(latest.content),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun Empty(filter: ThreadFilter) {
    Text(
        stringResource(if (filter == ThreadFilter.Mine) R.string.threads_none_mine else R.string.threads_none),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
    )
}

@Composable
private fun Failed(onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
        Text(
            stringResource(R.string.threads_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.threads_retry)) }
    }
}

private fun filterLabel(filter: ThreadFilter): Int =
    when (filter) {
        ThreadFilter.All -> R.string.threads_all
        ThreadFilter.Mine -> R.string.threads_mine
    }

/** When a thread last moved: the time today, the date before that. */
private fun activeAt(timestamp: Long): String {
    if (timestamp <= 0) return ""
    val at = Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
    val style =
        if (at.toLocalDate() == LocalDate.now()) {
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        } else {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        }
    return at.format(style)
}

/** How close to the end the next page is asked for. */
private const val LOAD_AHEAD = 5
