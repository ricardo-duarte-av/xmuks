package pt.aguiarvieira.xmuks.feature.room

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.timeline.Media
import pt.aguiarvieira.xmuks.core.designsystem.component.ViewerMedia

class MxcLinksTest {
    private fun media(
        type: String?,
        name: String? = null,
    ) = Media("mxc://x/y", false, type, null, null, null, null, null, false, name = name)

    @Test
    fun `pictures, videos, audio and PDFs open in the viewer`() {
        assertEquals(ViewerMedia.Kind.Image, viewerKind(media("image/png")))
        assertEquals(ViewerMedia.Kind.Video, viewerKind(media("video/mp4")))
        assertEquals(ViewerMedia.Kind.Audio, viewerKind(media("audio/ogg")))
        assertEquals(ViewerMedia.Kind.Pdf, viewerKind(media("application/pdf")))
        assertEquals(ViewerMedia.Kind.Pdf, viewerKind(media("application/octet-stream", "notes.pdf")))
    }

    @Test
    fun `other files are saved`() {
        assertNull(viewerKind(media("application/zip", "a.zip")))
        assertNull(viewerKind(media(null)))
    }
}
