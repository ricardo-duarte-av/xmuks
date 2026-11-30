package pt.aguiarvieira.xmuks.core.notify

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutLabelTest {
    @Test
    fun `one account adds nothing`() {
        assertEquals("Alice", ShortcutLabel.of("Alice", null))
    }

    @Test
    fun `whose it is comes after a dot`() {
        assertEquals("Alice · Work", ShortcutLabel.of("Alice", "Work"))
        assertEquals(" · Work", ShortcutLabel.suffix("Work"))
    }

    @Test
    fun `an unnamed account goes by its user ID`() {
        assertEquals("@me:example.org", ShortcutLabel.owner(null, "@me:example.org"))
        assertEquals("@me:example.org", ShortcutLabel.owner("  ", "@me:example.org"))
        assertEquals("Work", ShortcutLabel.owner("Work", "@me:example.org"))
    }
}
