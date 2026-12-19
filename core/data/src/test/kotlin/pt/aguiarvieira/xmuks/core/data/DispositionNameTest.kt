package pt.aguiarvieira.xmuks.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.media.dispositionName

class DispositionNameTest {
    @Test
    fun `gomuks' plain filename`() = assertEquals("image.png", dispositionName("inline; filename=image.png"))

    @Test
    fun `quoted filename`() = assertEquals("my file.pdf", dispositionName("attachment; filename=\"my file.pdf\""))

    @Test
    fun `the encoded filename wins`() =
        assertEquals(
            "café 1+1.txt",
            dispositionName("attachment; filename=\"cafe.txt\"; filename*=UTF-8''caf%C3%A9%201+1.txt"),
        )

    @Test
    fun `no filename`() = assertNull(dispositionName("inline"))
}
