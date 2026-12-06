package pt.aguiarvieira.xmuks.feature.roomlist

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import pt.aguiarvieira.xmuks.core.designsystem.util.ListTimestamps
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A room row's time: the accent, in bold, while the room has unread messages. */
@Composable
internal fun RowTime(
    time: String,
    unread: Boolean,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = time,
        style = MaterialTheme.typography.labelMedium,
        color = if (unread) colors.primary else colors.onSurfaceVariant,
        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
        textAlign = textAlign,
        maxLines = 1,
        modifier = modifier,
    )
}

/** The widest [ListTimestamps] text a [RowTime] can show (bold, as unread rows draw it), worked out once per look. */
@Composable
internal fun rememberTimestampSlot(is24Hour: Boolean): Dp {
    val style = MaterialTheme.typography.labelMedium
    val density = LocalDensity.current
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val key = SlotKey(locale, is24Hour, style, density.density, density.fontScale)
    return remember(key) {
        slots.getOrPut(key) {
            val bold = style.copy(fontWeight = FontWeight.Bold)
            val widest =
                ListTimestamps.samples(locale, is24Hour).maxOfOrNull {
                    measurer.measure(it, bold, maxLines = 1, softWrap = false).size.width
                } ?: 0
            with(density) { widest.toDp() }
        }
    }
}

private data class SlotKey(
    val locale: Locale,
    val is24Hour: Boolean,
    val style: TextStyle,
    val density: Float,
    val fontScale: Float,
)

/** Shared by every row: each one entering the list would otherwise measure some twenty strings. */
private val slots = ConcurrentHashMap<SlotKey, Dp>()
