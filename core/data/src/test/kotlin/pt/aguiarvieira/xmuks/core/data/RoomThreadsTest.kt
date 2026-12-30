package pt.aguiarvieira.xmuks.core.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.timeline.RoomThreads
import pt.aguiarvieira.xmuks.core.data.timeline.ThreadFilter
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineItemBuilder
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson
import java.time.ZoneOffset

class RoomThreadsTest {
    private fun root(
        n: Long,
        count: Int,
        latest: Long,
    ) = """{"rowid":$n,"room_id":"!r","event_id":"${'$'}root$n","sender":"@bob:x","type":"m.room.message",
        "timestamp":${1_790_000_000_000L + n},"content":{"msgtype":"m.text","body":"root $n"},
        "thread_count":$count,"thread_latest_rowid":$latest}"""

    private fun reply(
        n: Long,
        rootRow: Long,
    ) = """{"rowid":$n,"room_id":"!r","event_id":"${'$'}reply$n","sender":"@ana:x","type":"m.room.message",
        "timestamp":${1_790_000_000_000L + n},"relates_to":"${'$'}root$rootRow","relation_type":"m.thread",
        "content":{"msgtype":"m.text","body":"reply $n",
        "m.relates_to":{"rel_type":"m.thread","event_id":"${'$'}root$rootRow"}}}"""

    private fun threads(answer: JsonElement?): Pair<RoomThreads, MutableList<JsonObject>> {
        val asked = mutableListOf<JsonObject>()
        val threads =
            RoomThreads(
                "!r",
                {
                    asked += it
                    answer
                },
                { TimelineItemBuilder(me = "@me:x", zone = ZoneOffset.UTC).build(it, emptyMap()) },
            )
        return threads to asked
    }

    private val page =
        GomuksJson.parseToJsonElement(
            """{"events":[${root(1, 4, 10)},${root(2, 1, 0)}],"related_events":[${reply(10, 1)}],"next_batch":"n2"}""",
        )

    @Test
    fun `roots in the server's order, with gomuks' count and the newest message`() =
        runBlocking {
            val result = threads(page).first.page(ThreadFilter.All)!!
            assertEquals(listOf("\$root1", "\$root2"), result.threads.map { it.root.eventId })
            assertEquals(listOf(4, 1), result.threads.map { it.replies })
            assertEquals("\$reply10", result.threads[0].latest?.eventId)
            assertNull(result.threads[1].latest)
            assertEquals("n2", result.nextBatch)
        }

    @Test
    fun `the filter and the page token go to gomuks`() =
        runBlocking {
            val (threads, asked) = threads(page)
            threads.page(ThreadFilter.Mine, since = "n2")
            assertEquals("participated", asked.single()["include"]!!.jsonPrimitive.content)
            assertEquals("n2", asked.single()["since"]!!.jsonPrimitive.content)
        }

    @Test
    fun `no next batch - the end`() =
        runBlocking {
            val last = GomuksJson.parseToJsonElement("""{"events":[]}""")
            val result = threads(last).first.page(ThreadFilter.All)!!
            assertEquals(emptyList<Any>(), result.threads)
            assertNull(result.nextBatch)
        }

    @Test
    fun `no answer - null`() =
        runBlocking {
            assertNull(threads(null).first.page(ThreadFilter.All))
            assertNull(threads(GomuksJson.parseToJsonElement("""{"error":"x"}""").jsonObject).first.page(ThreadFilter.All))
        }
}
