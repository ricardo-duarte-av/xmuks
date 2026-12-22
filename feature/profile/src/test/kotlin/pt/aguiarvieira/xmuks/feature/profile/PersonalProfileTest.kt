package pt.aguiarvieira.xmuks.feature.profile

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import pt.aguiarvieira.xmuks.core.data.profile.ProfileNote
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.profile.UserProfile
import pt.aguiarvieira.xmuks.core.designsystem.theme.XmuksTheme

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class PersonalProfileTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a nickname is shown with their own name still there, and our note`() {
        val nickname = JsonObject(mapOf("displayname" to JsonPrimitive("Boss")))
        val overrides = ProfileOverrides.parse(JsonObject(mapOf("@alice:example.org" to nickname)))
        val profile =
            UserProfile(
                userId = "@alice:example.org",
                displayName = "Alice",
                avatarMxc = null,
                bannerMxc = null,
                bio = null,
                status = null,
                pronouns = emptyList(),
                timezone = null,
                raw = JsonObject(emptyMap()),
            )
        compose.setContent {
            XmuksTheme(darkTheme = false, dynamicColor = false) {
                UserInfoScreen(
                    userId = profile.userId,
                    state = ProfileState.Loaded(profile),
                    media = ProfileMedia({ null }, { null }),
                    busy = false,
                    error = null,
                    onErrorShow = {},
                    onRetry = {},
                    onBack = {},
                    onOpenMedia = {},
                    other =
                        OtherProfile(
                            hasDirectRoom = true,
                            ignored = false,
                            mutualRooms = null,
                            onMessage = {},
                            onSetIgnored = {},
                            onOpenRoom = {},
                            personal = PersonalProfile(overrides, ProfileNote("Met in Lisbon", "Met in Lisbon")),
                        ),
                )
            }
        }
        // In the title, over the card, and in the nickname's own row.
        assertTrue(compose.onAllNodesWithText("Boss").fetchSemanticsNodes().size >= 2)
        compose.onNodeWithText("Alice").assertExists()
        compose.onNodeWithText("Met in Lisbon").assertExists()
    }
}
