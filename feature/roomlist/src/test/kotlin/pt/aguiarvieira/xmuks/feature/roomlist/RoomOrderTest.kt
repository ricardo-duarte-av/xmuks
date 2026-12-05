package pt.aguiarvieira.xmuks.feature.roomlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.rooms.Preview
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import pt.aguiarvieira.xmuks.core.data.rooms.Unread

/** [roomOrder] against gomuks web's chained sort (web/src/api/statestore/main.ts, `#sortFunc`). */
class RoomOrderTest {
    private fun room(
        name: String,
        favourite: Double? = null,
        low: Boolean = false,
    ) = RoomSummary(
        roomId = "!$name:x",
        name = name,
        avatarUrl = null,
        isDirect = false,
        encrypted = false,
        previewSender = null,
        previewFromMe = false,
        preview = Preview.None,
        timestamp = 0,
        unread = Unread(),
        lowPriority = low,
        favouriteOrder = favourite,
    )

    // Most recent first, as the queries give them.
    private val rooms =
        listOf(
            room("delta", low = true),
            room("alpha"),
            room("echo", favourite = 0.5),
            room("charlie", favourite = 0.5, low = true),
            room("bravo", favourite = 0.1),
            room("foxtrot", favourite = 0.5),
        )

    private fun order(
        alphabetical: Boolean = false,
        pinFavourites: Boolean = false,
        pinLowPriority: Boolean = false,
    ) = roomOrder(alphabetical, pinFavourites, pinLowPriority)?.let(rooms::sortedWith)?.map { it.name }

    @Test fun `nothing set keeps recency`() = assertNull(roomOrder(false, false, false))

    @Test fun `favourites on top by tag order, ties by recency`() = assertEquals(listOf("bravo", "echo", "charlie", "foxtrot", "delta", "alpha"), order(pinFavourites = true))

    @Test fun `low priority to the bottom, keeping recency`() = assertEquals(listOf("alpha", "echo", "bravo", "foxtrot", "delta", "charlie"), order(pinLowPriority = true))

    @Test fun `both, a low priority favourite stays low, first of them`() =
        assertEquals(
            listOf("bravo", "echo", "foxtrot", "alpha", "charlie", "delta"),
            order(pinFavourites = true, pinLowPriority = true),
        )

    @Test fun `both with names, groups first, then by name`() =
        assertEquals(
            listOf("bravo", "echo", "foxtrot", "alpha", "charlie", "delta"),
            order(alphabetical = true, pinFavourites = true, pinLowPriority = true),
        )

    @Test fun `alphabetical alone`() = assertEquals(listOf("alpha", "bravo", "charlie", "delta", "echo", "foxtrot"), order(alphabetical = true))

    @Test
    fun `pins mark the rooms each setting holds in place`() {
        val both = RoomListDisplay(pinFavourites = true, pinLowPriority = true)
        assertEquals(Pin.Top, both.pinOf(room("echo", favourite = 0.5)))
        assertEquals(Pin.Bottom, both.pinOf(room("delta", low = true)))
        assertEquals("a low priority favourite stays at the bottom", Pin.Bottom, both.pinOf(room("charlie", 0.5, low = true)))
        assertNull(both.pinOf(room("alpha")))
        assertNull("not pinned without the setting", RoomListDisplay().pinOf(room("echo", favourite = 0.5)))
        val top = RoomListDisplay(pinFavourites = true)
        assertEquals(Pin.Top, top.pinOf(room("charlie", 0.5, low = true)))
        assertNull(top.pinOf(room("delta", low = true)))
    }
}
