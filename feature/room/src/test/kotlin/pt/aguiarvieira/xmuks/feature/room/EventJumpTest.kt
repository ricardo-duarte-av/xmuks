package pt.aguiarvieira.xmuks.feature.room

import org.junit.Assert.assertEquals
import org.junit.Test
import pt.aguiarvieira.xmuks.core.protocol.Event

class EventJumpTest {
    private fun event(
        relationType: String? = null,
        relatesTo: String? = null,
    ) = Event(
        rowId = 1,
        roomId = "!r:x",
        eventId = "\$own",
        sender = "@a:x",
        type = "m.reaction",
        relatesTo = relatesTo,
        relationType = relationType,
    )

    @Test
    fun `a reaction lands on the message reacted to`() {
        assertEquals("\$target", event("m.annotation", "\$target").shownAs())
    }

    @Test
    fun `an edit lands on the message edited`() {
        assertEquals("\$target", event("m.replace", "\$target").shownAs())
    }

    @Test
    fun `a reply or thread message is its own row`() {
        assertEquals("\$own", event("m.thread", "\$root").shownAs())
        assertEquals("\$own", event().shownAs())
    }

    @Test
    fun `a relation without a target stays put`() {
        assertEquals("\$own", event("m.annotation", null).shownAs())
    }
}
