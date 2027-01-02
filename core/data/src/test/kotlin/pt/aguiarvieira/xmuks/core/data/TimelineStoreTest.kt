package pt.aguiarvieira.xmuks.core.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.timeline.Paginator
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineStore
import pt.aguiarvieira.xmuks.core.protocol.AccountData
import pt.aguiarvieira.xmuks.core.protocol.Event
import pt.aguiarvieira.xmuks.core.protocol.GomuksEvent
import pt.aguiarvieira.xmuks.core.protocol.GomuksFrame
import pt.aguiarvieira.xmuks.core.protocol.PaginationResponse
import pt.aguiarvieira.xmuks.core.protocol.Receipt
import pt.aguiarvieira.xmuks.core.protocol.Room
import pt.aguiarvieira.xmuks.core.protocol.SyncComplete
import pt.aguiarvieira.xmuks.core.protocol.SyncRoom
import pt.aguiarvieira.xmuks.core.protocol.TimelineRowTuple

class TimelineStoreTest {
    /** A fake gomuks: room → timeline rowids 1..n (event rowid = timeline rowid + 1000). */
    private class FakeGomuks(
        var newest: Int = 120,
    ) : Paginator {
        val calls = mutableListOf<Pair<String, Long>>()

        /** Set: the next page is computed only once it completes (a request still on the way). */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun paginate(
            roomId: String,
            maxTimelineId: Long,
            limit: Int,
        ): PaginationResponse {
            calls += roomId to maxTimelineId
            gate?.also { gate = null }?.await()
            val top = if (maxTimelineId == 0L) newest.toLong() else maxTimelineId - 1
            val ids = (top downTo maxOf(1, top - limit + 1)).toList()
            return PaginationResponse(events = ids.map { event(roomId, it) }, hasMore = ids.last() > 1)
        }
    }

    private val gomuks = FakeGomuks()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = TimelineStore(gomuks, scope, pageSize = 50, maxRooms = 3, keepWhenClosed = 20)

    private fun sync(
        vararg rooms: Pair<String, SyncRoom>,
        catchup: Boolean = false,
        clear: Boolean = false,
    ) = GomuksFrame(
        "sync_complete",
        -1,
        GomuksEvent.Sync(SyncComplete(rooms = rooms.toMap(), catchup = catchup, clearState = clear)),
    )

    /** A catch-up listing [roomIds] as changed since we were last connected. */
    private fun catchup(vararg roomIds: String) = sync(*roomIds.map { it to SyncRoom(meta = Room(it)) }.toTypedArray(), catchup = true)

    private fun ids(roomId: String) =
        runBlocking {
            store
                .observe(roomId)
                .value.events
                .map { it.timelineRowId }
        }

    @Test
    fun `opened once, then served from memory while the stream is up`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!a")
            store.open("!a")
            assertEquals(1, gomuks.calls.size)
            assertEquals((71L..120L).toList(), ids("!a"))
        }

    @Test
    fun `live events append, and newer copies replace older ones`() =
        runBlocking {
            store.open("!a")
            val reacted = event("!a", 120).copy(reactions = mapOf("👍" to 2))
            val live =
                SyncRoom(events = listOf(event("!a", 121), reacted), timeline = listOf(TimelineRowTuple(121, 1121)))
            store.onFrame(sync("!a" to live))
            val snap = store.observe("!a").value
            assertEquals(121L, snap.events.last().timelineRowId)
            assertEquals(mapOf("👍" to 2), snap.events[snap.events.size - 2].reactions)
            assertEquals(1, gomuks.calls.size)
        }

    @Test
    fun `older pages are prepended until there are no more`() =
        runBlocking {
            store.open("!a")
            store.loadOlder("!a")
            assertEquals((21L..120L).toList(), ids("!a"))
            store.loadOlder("!a")
            assertEquals((1L..120L).toList(), ids("!a"))
            assertFalse(store.observe("!a").value.hasMoreBefore)
            store.loadOlder("!a")
            assertEquals("nothing older to ask for", 3, gomuks.calls.size)
        }

    @Test
    fun `a catch-up refreshes the rooms it lists in place, the open one at once`() =
        runBlocking {
            store.open("!open")
            store.open("!closed")
            // Someone is looking at "!open" (started immediately, before the gap arrives).
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) { store.observe("!open").collect {} }
            gomuks.newest = 130
            store.onFrame(catchup("!open", "!closed"))
            withTimeout(2_000) { store.observe("!open").first { it.events.last().timelineRowId == 130L } }
            // The newest page reached back into what was held (trimmed to 101..120 when "!closed"
            // was opened): joined on, nothing dropped on the way.
            assertEquals((81L..130L).toList(), ids("!open"))
            assertEquals("unwatched rooms keep what's held until their next open", 120L, ids("!closed").last())
            store.open("!closed")
            assertEquals((71L..130L).toList(), ids("!closed"))
            watcher.cancel()
        }

    @Test
    fun `a catch-up keeps the rooms it doesn't list, and those listed only for account data`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!changed")
            store.open("!quiet")
            store.open("!marked")
            val marked = SyncRoom(accountData = mapOf("m.fully_read" to AccountData(roomId = "!marked", type = "m.fully_read")))
            val held = ids("!changed")
            store.onFrame(sync("!changed" to SyncRoom(meta = Room("!changed")), "!marked" to marked, catchup = true))
            assertEquals("nothing is dropped", held, ids("!changed"))
            store.open("!changed")
            store.open("!quiet")
            store.open("!marked")
            assertEquals("only the changed room is asked for again", listOf("!changed"), gomuks.calls.drop(3).map { it.first })
        }

    @Test
    fun `a full sync refreshes everything held`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!a")
            store.open("!b")
            val held = ids("!a")
            store.onFrame(sync(clear = true))
            assertEquals("nothing is dropped", held, ids("!a"))
            store.open("!a")
            store.open("!b")
            assertEquals(listOf("!a", "!b"), gomuks.calls.drop(2).map { it.first })
        }

    @Test
    fun `an older page on the way when a newer page replaces the room is dropped`() =
        runBlocking {
            store.open("!a")
            store.streamChanged(false)
            // Asked for before the newest page lands (71..120 held: it'd bring 21..70)…
            val gate = CompletableDeferred<Unit>().also { gomuks.gate = it }
            val older = scope.launch { store.loadOlder("!a") }
            delay(50)
            // …which is far ahead (no overlap), so it replaces what's held.
            gomuks.newest = 300
            store.open("!a")
            gate.complete(Unit)
            older.join()
            assertEquals((251L..300L).toList(), ids("!a"))
            assertFalse(store.observe("!a").value.loadingOlder)
        }

    @Test
    fun `a room reset drops only that room`() =
        runBlocking {
            store.open("!a")
            store.open("!b")
            store.onFrame(sync("!a" to SyncRoom(reset = true)))
            assertFalse(store.observe("!a").value.loaded)
            assertTrue(store.observe("!b").value.loaded)
        }

    @Test
    fun `at most maxRooms are kept, closed rooms trimmed`() =
        runBlocking {
            listOf("!1", "!2", "!3", "!4").forEach { store.open(it) }
            assertEquals(20, ids("!3").size)
            assertFalse("least recently opened goes first", store.observe("!1").value.loaded)
            store.open("!1")
            assertEquals("re-opening an evicted room paginates again", 5, gomuks.calls.size)
        }

    @Test
    fun `receipts keep the newest per user`() =
        runBlocking {
            store.open("!a")

            fun receipt(
                event: String,
                ts: Long,
            ) = Receipt(userId = "@b:x", receiptType = "m.read", eventId = event, timestamp = ts)
            store.onFrame(sync("!a" to SyncRoom(receipts = mapOf("\$e110" to listOf(receipt("\$e110", 10))))))
            store.onFrame(sync("!a" to SyncRoom(receipts = mapOf("\$e120" to listOf(receipt("\$e120", 20))))))
            assertEquals(
                setOf("\$e120"),
                store
                    .observe("!a")
                    .value.receiptsByEventId.keys
            )
        }

    private companion object {
        fun event(
            roomId: String,
            timelineRowId: Long,
        ) = Event(
            rowId = timelineRowId + 1000,
            timelineRowId = timelineRowId,
            roomId = roomId,
            eventId = "\$e$timelineRowId",
            sender = "@b:x",
            type = "m.room.message",
        )

        fun event(
            roomId: String,
            timelineRowId: Int,
        ) = event(roomId, timelineRowId.toLong())
    }

    @Test
    fun `after the stream dropped, opening fetches what was missed and joins it on`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!a")
            store.streamChanged(false)
            gomuks.newest = 130
            store.open("!a")
            assertEquals(2, gomuks.calls.size)
            assertEquals((71L..130L).toList(), ids("!a"))
        }

    @Test
    fun `after the stream dropped, a page that doesn't reach back replaces what was held`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!a")
            store.streamChanged(false)
            gomuks.newest = 300
            store.open("!a")
            assertEquals((251L..300L).toList(), ids("!a"))
        }

    @Test
    fun `while the stream is down, every open asks gomuks`() =
        runBlocking {
            store.open("!a")
            store.open("!a")
            assertEquals(2, gomuks.calls.size)
        }

    @Test
    fun `a room still on screen is refreshed on return, others wait to be opened`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!a")
            val watching = scope.launch { store.observe("!a").collect {} }
            delay(50)
            store.open("!b")
            store.streamChanged(false)
            gomuks.newest = 125
            store.refreshWatched()
            assertEquals((71L..125L).toList(), ids("!a"))
            assertEquals((71L..120L).toList(), ids("!b"))
            watching.cancel()
        }

    private fun live(
        roomId: String,
        id: Long,
    ) = sync(roomId to SyncRoom(events = listOf(event(roomId, id)), timeline = listOf(TimelineRowTuple(id, id + 1000))))

    @Test
    fun `a room a catch-up listed while nobody watched refreshes once watched again`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!a")
            store.streamChanged(false)
            // Screen off: nobody collects; a background catch-up lists the room and nothing refreshes it.
            gomuks.newest = 130
            store.onFrame(catchup("!a"))
            assertEquals("what's held stays", (71L..120L).toList(), ids("!a"))
            // Screen on: someone watches again, and the stream comes back.
            val watching = scope.launch { store.observe("!a").collect {} }
            delay(50)
            store.streamChanged(true)
            withTimeout(2_000) { store.observe("!a").first { it.events.last().timelineRowId == 130L } }
            assertEquals((71L..130L).toList(), ids("!a"))
            watching.cancel()
        }

    @Test
    fun `what the stream brings while the newest page is on the way is kept`() =
        runBlocking {
            store.streamChanged(true)
            val gate = CompletableDeferred<Unit>().also { gomuks.gate = it }
            val opening = scope.launch { store.open("!a") }
            delay(50)
            // gomuks answers with 71..120, but 121 and 122 reach us while the request is out.
            store.onFrame(live("!a", 121))
            store.onFrame(live("!a", 122))
            gate.complete(Unit)
            opening.join()
            assertEquals((71L..122L).toList(), ids("!a"))
        }

    @Test
    fun `a page asked for before a catch-up is thrown away, never leaving a hole`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!a")
            store.streamChanged(false)
            val watching = scope.launch { store.observe("!a").collect {} }
            delay(50)
            // Back on: the refresh goes out and stalls (a dead pooled connection)…
            gomuks.newest = 200
            val gate = CompletableDeferred<Unit>().also { gomuks.gate = it }
            val stale = scope.launch { store.refreshWatched() }
            delay(50)
            // …meanwhile the stream returns with a catch-up, the reload lands, live messages follow.
            store.onFrame(catchup("!a"))
            withTimeout(2_000) { store.observe("!a").first { it.events.last().timelineRowId == 200L } }
            store.onFrame(live("!a", 201))
            gomuks.newest = 120 // what the stalled request saw back then
            gate.complete(Unit)
            stale.join()
            assertEquals((151L..201L).toList(), ids("!a"))
            watching.cancel()
        }

    @Test
    fun `a reply from gomuks stays where it came, until the timeline is fetched afresh`() =
        runBlocking {
            store.streamChanged(true)
            store.open("!a")
            val reply =
                Event(rowId = -5, roomId = "!a", eventId = "\$gomuks-internal-x", sender = "@gomuks", type = "m.room.message")
            store.addLocalEcho(reply)
            store.onFrame(live("!a", 121))
            store.onFrame(live("!a", 122))
            val tail =
                store
                    .observe("!a")
                    .value.events
                    .takeLast(4)
                    .map { it.eventId }
            assertEquals(listOf("\$e120", "\$gomuks-internal-x", "\$e121", "\$e122"), tail)
            store.onFrame(sync("!a" to SyncRoom(reset = true)))
            store.open("!a")
            assertFalse(
                store
                    .observe("!a")
                    .value.events
                    .any { it.sender == "@gomuks" }
            )
        }

    @Test
    fun `typing follows gomuks' list, and goes with the stream`() =
        runBlocking {
            fun typing(vararg users: String) = GomuksFrame("typing", -1, GomuksEvent.Typing("!a", users.toList()))
            store.onFrame(typing("@b:x", "@c:x"))
            assertEquals(mapOf("!a" to listOf("@b:x", "@c:x")), store.typing.value)
            store.onFrame(typing())
            assertEquals(emptyMap<String, List<String>>(), store.typing.value)
            store.onFrame(typing("@b:x"))
            store.streamChanged(false)
            assertEquals("no one would ever say they stopped", emptyMap<String, List<String>>(), store.typing.value)
        }
}
