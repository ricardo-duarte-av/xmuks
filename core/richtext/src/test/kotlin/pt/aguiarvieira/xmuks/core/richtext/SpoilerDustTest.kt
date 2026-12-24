package pt.aguiarvieira.xmuks.core.richtext

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpoilerDustTest {
    private val drift = 10f

    private fun SpoilerDust.at(millis: Long): List<List<Float>> {
        moveTo(millis)
        return points.mapIndexed { level, points -> points.take(sizes[level]) }
    }

    @Test
    fun `specks move with time, and the same time draws the same`() {
        val dust = SpoilerDust(Rect(5f, 5f, 95f, 25f), 3f, drift)
        val first = dust.at(100_000L)
        assertNotEquals(first, dust.at(100_033L))
        assertEquals(first, dust.at(100_000L))
    }

    @Test
    fun `none is lost, and none strays further than its drift`() {
        val bounds = Rect(30f, 60f, 120f, 90f)
        val dust = SpoilerDust(bounds, 3f, drift)
        // A phone that's been up for months.
        listOf(0L, 1_234L, 20_000_000_000L).forEach { millis ->
            val specks = dust.at(millis).flatten().chunked(2)
            assertEquals(30 * 10, specks.size)
            assertTrue(specks.all { (x, y) -> bounds.inflate(drift).contains(Offset(x, y)) })
        }
    }

    @Test
    fun `a huge spoiler gets sparser dust`() {
        val dust = SpoilerDust(Rect(0f, 0f, 1_000f, 2_000f), 3f, drift)
        val specks = dust.at(0L).sumOf { it.size } / 2
        assertTrue("$specks", specks in 1..SpoilerDust.MAX_SPECKS * 11 / 10)
    }

    @Test
    fun `nothing to cover, nothing drawn`() {
        assertEquals(0, SpoilerDust(Rect.Zero, 3f, drift).at(0L).sumOf { it.size })
    }
}
