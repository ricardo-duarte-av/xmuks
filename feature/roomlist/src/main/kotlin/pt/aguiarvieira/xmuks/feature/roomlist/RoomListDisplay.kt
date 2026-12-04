package pt.aguiarvieira.xmuks.feature.roomlist

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import java.text.Collator

/**
 * How room list rows look, from gomuks' preferences (`room_list_preview`; `room_list_style` is web-only) and
 * xmuks' own unread badge ones.
 */
@Immutable
data class RoomListDisplay(
    val showPreview: Boolean = true,
    val avatar: Dp = 48.dp,
    val verticalPadding: Dp = 10.dp,
    /** Quiet unread shows the number of unread messages, not a dot. */
    val unreadCount: Boolean = false,
    /** Mentions keep the plain badge colour, marked with an @. */
    val mentionAt: Boolean = false,
) {
    companion object {
        fun of(layers: PrefLayers): RoomListDisplay =
            RoomListDisplay(
                showPreview = layers.get(Prefs.roomListPreview),
                unreadCount = layers.get(Prefs.unreadCount),
                mentionAt = layers.get(Prefs.mentionAt),
            )
    }
}

val LocalRoomListDisplay = staticCompositionLocalOf { RoomListDisplay() }

/** Names as a reader expects them sorted: by letter, ignoring case and accents, in the device's language. */
private val byName: Collator = Collator.getInstance().apply { strength = Collator.PRIMARY }

/**
 * Rooms in gomuks web's order: low priority ones last (`pin_low_priority`), then favourites first, by
 * their tag's order (`pin_favorites`), then by name (`alphabetical_order`) or else most recent first,
 * as the queries already give them (the sort is stable). A low priority favourite stays with the low
 * priority rooms, first among them, as in gomuks.
 */
internal fun Flow<List<RoomSummary>>.ordered(prefs: Flow<PrefLayers>): Flow<List<RoomSummary>> =
    combine(prefs) { rooms, layers ->
        roomOrder(
            alphabetical = layers.get(Prefs.alphabeticalOrder),
            pinFavourites = layers.get(Prefs.pinFavorites),
            pinLowPriority = layers.get(Prefs.pinLowPriority),
        )?.let(rooms::sortedWith) ?: rooms
    }

/** The order [ordered] sorts by; null when the rooms keep the order they came in (most recent first). */
internal fun roomOrder(
    alphabetical: Boolean,
    pinFavourites: Boolean,
    pinLowPriority: Boolean,
): Comparator<RoomSummary>? {
    val keys =
        buildList<Comparator<RoomSummary>> {
            if (pinLowPriority) add(compareBy { it.lowPriority })
            if (pinFavourites) add(compareBy(nullsLast<Double>()) { it.favouriteOrder })
            if (alphabetical) add(compareBy(byName) { it.name })
        }
    return keys.reduceOrNull { order, next -> order.then(next) }
}
