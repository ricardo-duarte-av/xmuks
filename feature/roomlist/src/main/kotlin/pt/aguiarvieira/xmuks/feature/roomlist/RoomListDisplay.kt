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
    /** Three-line rows: the preview gets two lines, the marks a line of their own (`xmuks_room_list_lines`). */
    val threeLines: Boolean = false,
    /** Quiet unread shows the number of unread messages, not a dot. */
    val unreadCount: Boolean = false,
    /** Mentions keep the plain badge colour, marked with an @. */
    val mentionAt: Boolean = false,
    /** Favourites are kept on top (`pin_favorites`): marked with a pin. */
    val pinFavourites: Boolean = false,
    /** Low priority rooms are kept at the bottom (`pin_low_priority`): marked with a pin. */
    val pinLowPriority: Boolean = false,
) {
    /** Taller rows get a larger avatar, and a little less padding so they don't grow by a whole line. */
    val avatar: Dp get() = if (threeLines) 56.dp else 48.dp
    val verticalPadding: Dp get() = if (threeLines) 8.dp else 10.dp

    /** Where [room] is held regardless of activity, as [roomOrder] sorts it; null when it isn't. */
    fun pinOf(room: RoomSummary): Pin? =
        when {
            // A low priority favourite stays with the low priority rooms.
            pinLowPriority && room.lowPriority -> Pin.Bottom

            pinFavourites && room.favouriteOrder != null -> Pin.Top

            else -> null
        }

    companion object {
        fun of(layers: PrefLayers): RoomListDisplay {
            val preview = layers.get(Prefs.roomListPreview)
            return RoomListDisplay(
                showPreview = preview,
                // Without a preview there's nothing to give a second line to.
                threeLines = preview && layers.get(Prefs.roomListLines) == "three",
                unreadCount = layers.get(Prefs.unreadCount),
                mentionAt = layers.get(Prefs.mentionAt),
                pinFavourites = layers.get(Prefs.pinFavorites),
                pinLowPriority = layers.get(Prefs.pinLowPriority),
            )
        }
    }
}

/** Where a pinned room is held in the list. */
enum class Pin { Top, Bottom }

val LocalRoomListDisplay = staticCompositionLocalOf { RoomListDisplay() }

/** Names as a reader expects them sorted: by letter, ignoring case and accents, in the device's language. */
private val byName: Collator = Collator.getInstance().apply { strength = Collator.PRIMARY }

/**
 * Rooms in gomuks web's order: low priority ones last (`pin_low_priority`), then favourites first, by
 * their tag's order (`pin_favorites`), then by name (`alphabetical_order`) or else most recent first,
 * as the queries already give them (the sort is stable). A low priority favourite stays with the low
 * priority rooms, first among them, as in gomuks. Rooms in [muted] are marked so.
 */
internal fun Flow<List<RoomSummary>>.ordered(
    prefs: Flow<PrefLayers>,
    muted: Flow<Set<String>>,
): Flow<List<RoomSummary>> =
    combine(this, prefs, muted) { rooms, layers, mutedIds ->
        val marked =
            if (mutedIds.isEmpty()) {
                rooms
            } else {
                rooms.map {
                    if (it.roomId in
                        mutedIds
                    ) {
                        it.copy(muted = true)
                    } else {
                        it
                    }
                }
            }
        roomOrder(
            alphabetical = layers.get(Prefs.alphabeticalOrder),
            pinFavourites = layers.get(Prefs.pinFavorites),
            pinLowPriority = layers.get(Prefs.pinLowPriority),
        )?.let(marked::sortedWith) ?: marked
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
