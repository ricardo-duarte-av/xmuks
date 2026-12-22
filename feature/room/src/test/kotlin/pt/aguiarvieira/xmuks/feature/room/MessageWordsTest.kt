package pt.aguiarvieira.xmuks.feature.room

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.timeline.Media
import pt.aguiarvieira.xmuks.core.data.timeline.MessageContent
import pt.aguiarvieira.xmuks.core.data.timeline.TextKind

class MessageWordsTest {
    private fun MessageContent.shouted(): MessageContent {
        val words = checkNotNull(words)
        val text = words.translatable()
        return saying(words.replacedBy(text.with(text.parts.map { it.uppercase() })))
    }

    @Test
    fun `a text without HTML stays without`() =
        assertEquals(
            MessageContent.Text("RUN `ls` NOW", null, TextKind.Text, bigEmoji = false),
            MessageContent.Text("run `ls` now", null, TextKind.Text, bigEmoji = false).shouted(),
        )

    @Test
    fun `a caption is replaced, its picture is not`() {
        val media = Media("mxc://a/b", false, "image/png", 1, 1, 1, null, null, false)
        assertEquals(
            MessageContent.Image(media, "SEE ls", "SEE <code>ls</code>"),
            MessageContent.Image(media, "see `ls`", "see <code>ls</code>").shouted(),
        )
    }

    @Test
    fun `big emoji and what has no text say nothing`() {
        assertNull(MessageContent.Text("👍", null, TextKind.Text, bigEmoji = true).words)
        assertNull(MessageContent.Redacted.words)
    }
}
