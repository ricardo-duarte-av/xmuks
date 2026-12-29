package pt.aguiarvieira.xmuks.feature.share

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import pt.aguiarvieira.xmuks.core.designsystem.theme.XmuksTheme

@RunWith(AndroidJUnit4::class)
class ShareUnreadableTest {
    @get:Rule val compose = createComposeRule()

    private fun show(onAllowPhotos: (() -> Unit)?) =
        compose.setContent {
            XmuksTheme {
                CaptionScreen(
                    room = null,
                    items = emptyList(),
                    text = null,
                    unreadable = listOf("1000124196"),
                    gallery = false,
                    onChangeRoom = {},
                    onRemove = {},
                    onSend = { _, _ -> },
                    onBack = {},
                    onAllowPhotos = onAllowPhotos,
                )
            }
        }

    @Test
    fun `a photo we may not read offers access, and nothing to send`() {
        var asked = 0
        show { asked++ }
        compose.onNodeWithText("Allow photo access").performClick()
        assertEquals(1, asked)
        compose.onNodeWithText("Send").assertDoesNotExist()
    }

    @Test
    fun `another unreadable file offers nothing`() {
        show(null)
        compose.onNodeWithText("Couldn't read 1000124196").assertExists()
        compose.onNodeWithText("Allow photo access").assertDoesNotExist()
    }
}
