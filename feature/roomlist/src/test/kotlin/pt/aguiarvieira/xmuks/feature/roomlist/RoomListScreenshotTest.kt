package pt.aguiarvieira.xmuks.feature.roomlist

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import pt.aguiarvieira.xmuks.core.data.roominfo.DirectoryRoom
import pt.aguiarvieira.xmuks.core.data.rooms.CallBadge
import pt.aguiarvieira.xmuks.core.data.rooms.FoundEvent
import pt.aguiarvieira.xmuks.core.data.rooms.OwnProfile
import pt.aguiarvieira.xmuks.core.data.rooms.Preview
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import pt.aguiarvieira.xmuks.core.data.rooms.SearchQuery
import pt.aguiarvieira.xmuks.core.data.rooms.SpaceEditCandidate
import pt.aguiarvieira.xmuks.core.data.rooms.SpaceSummary
import pt.aguiarvieira.xmuks.core.data.rooms.TabBadges
import pt.aguiarvieira.xmuks.core.data.rooms.Unread
import pt.aguiarvieira.xmuks.core.designsystem.component.LocalScreenStyle
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenStyle
import pt.aguiarvieira.xmuks.core.designsystem.theme.XmuksTheme
import pt.aguiarvieira.xmuks.core.network.ConnectionState
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class RoomListScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val now =
        LocalDateTime
            .of(2026, 9, 26, 21, 40)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    private fun room(
        id: String,
        name: String,
        preview: String,
        sender: String? = null,
        me: Boolean = false,
        minutesAgo: Long = 5,
        unread: Unread = Unread(),
        dm: Boolean = false,
        bridge: String? = null,
    ) = RoomSummary(
        roomId = id,
        name = name,
        avatarUrl = null,
        isDirect = dm,
        encrypted = false,
        previewSender = sender,
        previewFromMe = me,
        preview = Preview.Text(preview),
        timestamp = now - minutesAgo * 60_000,
        unread = unread,
        bridgeProtocol = bridge,
    )

    private val chats =
        listOf(
            room("!gomuks", "Gomuks", "pushed a fix for the SSE keepalive", "tulir", unread = Unread(3, 3, 1)),
            room("!xmuks", "xmuks dev", "room list is up", me = true, minutesAgo = 28),
            room(
                "!spec",
                "Matrix Spec",
                "proposal entered final comment period",
                "Alex",
                minutesAgo = 112,
                unread = Unread(12, 12)
            ),
            room(
                "!hq",
                "Matrix HQ",
                "anyone else seeing federation lag?",
                "Sam",
                minutesAgo = 60L * 26,
                unread = Unread(40)
            ),
            room("!test", "xmuks test", "ping", me = true, minutesAgo = 60L * 24 * 4),
            room(
                "!old",
                "A room with a rather long name that must ellipsize",
                "old news",
                "Kim",
                minutesAgo =
                    60L * 24 * 40
            ),
        )

    private val spaces =
        listOf(
            SpaceSummary("!matrix", "Matrix", null, 12, Unread(5, 3, 1)),
            SpaceSummary("!homelab", "Homelab", null, 4, Unread(1)),
            SpaceSummary("!work", "Work", null, 9, Unread()),
            SpaceSummary("!family", "Family", null, 2, Unread(2, 2)),
            SpaceSummary("!rust", "Rust Portugal", null, 3, Unread()),
            SpaceSummary("!photo", "Photography and friends", null, 6, Unread()),
        )

    private fun home(
        tab: HomeTab,
        connection: ConnectionState = ConnectionState.Live,
    ) = HomeUiState(
        tab,
        chats,
        chats.filter { it.isDirect },
        spaces,
        connection,
        refreshing = false,
        account = "daedric",
        profile = OwnProfile("@daedric:example.org", "Ricardo", null),
        badges = TabBadges(chats = Unread(4, 3, 1), dms = Unread(1, 0, 0), spaces = Unread(2, 2, 0)),
    )

    private fun capture(
        name: String,
        dark: Boolean = false,
        cards: Boolean = false,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        val style = if (cards) ScreenStyle.Cards else ScreenStyle.Flat
        compose.setContent {
            XmuksTheme(darkTheme = dark, dynamicColor = false) {
                CompositionLocalProvider(LocalScreenStyle provides style, content)
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    @Test
    fun chats() = capture("home_chats") { HomeScreen(home(HomeTab.Chats), {}, {}, { _, _ -> }, {}, {}, now = now) }

    @Test
    fun chatsCards() = capture("home_chats_cards", cards = true) { HomeScreen(home(HomeTab.Chats), {}, {}, { _, _ -> }, {}, {}, now = now) }

    @Test
    fun chatsCardsDark() =
        capture("home_chats_cards_dark", dark = true, cards = true) {
            HomeScreen(home(HomeTab.Chats), {}, {}, { _, _ -> }, {}, {}, now = now)
        }

    @Test
    fun chatsDarkConnecting() =
        capture("home_chats_dark_connecting", dark = true) {
            HomeScreen(
                home(HomeTab.Chats, ConnectionState.Initializing(120, catchup = true)),
                {},
                {},
                { _, _ -> },
                {},
                {},
                now = now,
            )
        }

    @Test
    fun spaces() = capture("home_spaces") { HomeScreen(home(HomeTab.Spaces), {}, {}, { _, _ -> }, {}, {}, now = now) }

    @Test
    fun spaceWithChips() =
        capture("space_matrix") {
            SpaceScreen(
                spaceId = "!matrix",
                space = spaces.first(),
                subspaces =
                    listOf(
                        SpaceSummary("!dev", "Development", null, 0, Unread()),
                        SpaceSummary("!community", "Community", null, 0, Unread())
                    ),
                filter = null,
                rooms = chats.take(4),
                onSelect = {},
                onBack = {},
                onOpenRoom = { _, _ -> },
                now = now,
            )
        }

    private fun spaceMore(dark: Boolean) =
        capture(if (dark) "space_more_cards_dark" else "space_more", dark = dark, cards = dark) {
            fun child(
                id: String,
                name: String,
                members: Int,
                topic: String? = null,
                alias: String? = null,
                space: Boolean = false,
                suggested: Boolean = false,
            ) = SpaceMoreRoom(DirectoryRoom(id, name, topic, null, alias, members, "public", space), listOf("x"), suggested)
            SpaceScreen(
                spaceId = "!matrix",
                space = spaces.first(),
                subspaces = emptyList(),
                filter = null,
                rooms = chats.take(3),
                onSelect = {},
                onBack = {},
                onOpenRoom = { _, _ -> },
                now = now,
                more =
                    SpaceMoreState(
                        listOf(
                            child("!welcome", "Welcome", 2310, "Start here: rules and where to ask", suggested = true),
                            child("!bridges", "Bridges", 841, alias = "#bridges:example.org"),
                            child("!photo", "Photography", 57, "Show us your shots", space = true),
                            child("!design", "Design", 1),
                        ),
                        hasMore = false,
                    ),
            )
        }

    @Test
    fun spaceWithUnjoinedRooms() = spaceMore(dark = false)

    @Test
    fun spaceWithUnjoinedRoomsCardsDark() = spaceMore(dark = true)

    private fun editing(dark: Boolean) =
        capture(if (dark) "space_editor_cards_dark" else "space_editor", dark = dark, cards = dark) {
            fun row(
                id: String,
                name: String,
                wasIn: Boolean,
                space: Boolean = false,
                dm: Boolean = false,
                parents: List<String> = emptyList(),
            ) = SpaceEditRow(SpaceEditCandidate(id, name, null, space, dm, parents), wasIn)
            val rows =
                listOf(
                    row("!dev", "Development", wasIn = true, space = true),
                    row("!general", "Matrix General", wasIn = true),
                    row("!offtopic", "Off-topic", wasIn = true),
                    row("!clients", "Client developers", wasIn = false, parents = listOf("Development")),
                    row("!ana", "Ana Ribeiro", wasIn = false, dm = true),
                    row("!photo", "Photography and friends", wasIn = false, space = true),
                )
            val session =
                SpaceEditSession(
                    "!matrix",
                    initial = setOf("!dev", "!general", "!offtopic"),
                    selected = setOf("!dev", "!general", "!clients"),
                )
            SpaceScreen(
                spaceId = "!matrix",
                space = spaces.first(),
                subspaces = listOf(SpaceSummary("!dev", "Development", null, 0, Unread())),
                filter = null,
                rooms = chats.take(4),
                onSelect = {},
                onBack = {},
                onOpenRoom = { _, _ -> },
                now = now,
                editor = SpaceEditorState(canEdit = true, session = session, rows = rows),
            )
        }

    @Test
    fun spaceEditor() = editing(dark = false)

    @Test
    fun spaceEditorCardsDark() = editing(dark = true)

    @Test
    fun rowStates() =
        capture("room_rows") {
            Column {
                chats.forEach { RoomListItem(it, now, onClick = {}) }
                RoomListItem(
                    room("!dm", "Ana Ribeiro", "see you at 8", "Ana", dm = true, unread = Unread(2, 2), bridge = "WhatsApp"),
                    now,
                    onClick = {}
                )
                RoomListItem(
                    room("!marked", "Marked unread", "nothing new", "Bo", unread = Unread(marked = true)),
                    now,
                    onClick = {}
                )
                RoomListItem(
                    room("!call", "Weekly sync", "joining in a sec", "Rui", unread = Unread(1, 1)).copy(call = CallBadge.Video),
                    now,
                    onClick = {}
                )
            }
        }

    /** Pinned and muted rooms beside times of every width: the marks keep one column. */
    private fun marks(
        name: String,
        threeLines: Boolean,
    ) = capture(name) {
        val display = RoomListDisplay(threeLines = threeLines, pinFavourites = true, pinLowPriority = true)
        CompositionLocalProvider(LocalRoomListDisplay provides display) {
            Column {
                val long = "a longer message, long enough that it needs a second line to be read in full"
                RoomListItem(room("!a", "Pinned", "short", "Kim").copy(favouriteOrder = 0.1), now, onClick = {})
                RoomListItem(
                    room("!b", "Pinned and muted", long, "Bo", minutesAgo = 60L * 24 * 3, unread = Unread(4, 4))
                        .copy(favouriteOrder = 0.2, muted = true),
                    now,
                    onClick = {},
                )
                RoomListItem(room("!c", "Muted", long, "Rui", minutesAgo = 60L * 24 * 40).copy(muted = true), now, onClick = {})
                RoomListItem(room("!d", "Plain", "nothing marked", "Ana", minutesAgo = 60L * 24 * 400), now, onClick = {})
            }
        }
    }

    @Test
    fun rowMarks() = marks("room_rows_marks", threeLines = false)

    @Test
    fun rowMarksThreeLines() = marks("room_rows_three_lines", threeLines = true)

    @Test
    fun notifications() =
        capture("notifications") {
            fun mention(
                id: String,
                room: RoomSummary,
                sender: String,
                name: String,
                text: String,
            ) = FoundEvent(id, room, room.roomId, sender, name, null, text, now - 3_600_000)
            NotificationsScreen(
                NotificationsState(
                    items =
                        listOf(
                            mention("$1", chats[0], "@tulir:maunium.net", "tulir", "@daedric: can you check this?"),
                            mention("$2", chats[1], "@nex:nexy7574.co.uk", "nex", "daedric, the room list is up"),
                        ),
                    loading = false,
                ),
                { null },
                {},
                {},
                { _, _ -> },
                {},
                now = now,
            )
        }

    @Test
    fun search() =
        capture("search") {
            SearchScreen(
                SearchState(
                    openedIn = "!gomuks",
                    query = SearchQuery("keepalive", "!gomuks"),
                    hits =
                        listOf(
                            FoundEvent("\$1", chats[0], "!gomuks", "@tulir:maunium.net", "tulir", null, "pushed a fix for the SSE keepalive", now - 300_000),
                            FoundEvent("\$2", chats[0], "!gomuks", "@daedric:example.org", "Ricardo", null, "the keepalive drops after 30s here", now - 900_000),
                        ),
                ),
                androidx.compose.foundation.text.input
                    .TextFieldState("keepalive"),
                { null },
                SearchOptions(),
                {},
                { _, _ -> },
                {},
                now = now,
                autoFocus = false,
            )
        }
}
