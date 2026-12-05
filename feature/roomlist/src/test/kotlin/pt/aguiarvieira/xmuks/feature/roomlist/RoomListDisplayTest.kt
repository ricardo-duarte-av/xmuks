package pt.aguiarvieira.xmuks.feature.roomlist

import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope

/** [RoomListDisplay.of]: three-line rows only with a preview to fill them. */
class RoomListDisplayTest {
    private fun display(
        lines: String?,
        preview: Boolean = true,
    ): RoomListDisplay {
        val device =
            buildMap {
                lines?.let { put("xmuks_room_list_lines", JsonPrimitive(it)) }
                put("room_list_preview", JsonPrimitive(preview))
            }
        return RoomListDisplay.of(PrefLayers(mapOf(PrefScope.Device to JsonObject(device))))
    }

    @Test fun `two lines by default`() {
        val d = display(lines = null)
        assertFalse(d.threeLines)
        assertEquals(48.dp, d.avatar)
        assertEquals(10.dp, d.verticalPadding)
    }

    @Test fun `three lines grow the avatar and tighten the padding`() {
        val d = display(lines = "three")
        assertTrue(d.threeLines)
        assertEquals(56.dp, d.avatar)
        assertEquals(8.dp, d.verticalPadding)
    }

    @Test fun `no preview, no third line`() = assertFalse(display(lines = "three", preview = false).threeLines)
}
