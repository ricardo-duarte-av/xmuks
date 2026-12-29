package pt.aguiarvieira.xmuks.core.data

import org.junit.Assert.assertEquals
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.scheduled.ScheduledMessages
import pt.aguiarvieira.xmuks.core.data.scheduled.Scheduling

class ScheduledMessagesTest {
    @Test
    fun `a gomuks without the fork's commands is told apart from a homeserver without MSC4140`() {
        assertEquals(Scheduling.NoGomuks, ScheduledMessages.unavailable("unknown command \"get_delayed_events\""))
        assertEquals(Scheduling.NoServer, ScheduledMessages.unavailable("M_UNRECOGNIZED: Unrecognized request"))
        assertEquals(Scheduling.Unknown, ScheduledMessages.unavailable("context deadline exceeded"))
    }
}
