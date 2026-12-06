package pt.aguiarvieira.xmuks.feature.roomlist

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight

/** A room row's time: the accent, in bold, while the room has unread messages. */
@Composable
internal fun RowTime(
    time: String,
    unread: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = time,
        style = MaterialTheme.typography.labelMedium,
        color = if (unread) colors.primary else colors.onSurfaceVariant,
        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
        maxLines = 1,
        modifier = modifier,
    )
}
