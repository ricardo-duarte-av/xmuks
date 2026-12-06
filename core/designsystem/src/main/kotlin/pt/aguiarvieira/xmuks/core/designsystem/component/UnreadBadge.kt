package pt.aguiarvieira.xmuks.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * With [mentionAt], a mention keeps the plain colour and gets an @ to its left instead of going red.
 * With [fixedWidth] the pill is as wide for "1" as for "99+", the number centred in it.
 */
@Composable
fun UnreadBadge(
    level: UnreadLevel,
    count: Int,
    modifier: Modifier = Modifier,
    mentionAt: Boolean = false,
    fixedWidth: Boolean = false,
) {
    if (level == UnreadLevel.None) return
    if (mentionAt && level == UnreadLevel.Mention) {
        Row(
            modifier.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(AT_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "@",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            UnreadBadge(UnreadLevel.Count, count, fixedWidth = fixedWidth)
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    when (level) {
        UnreadLevel.None -> {
            error("handled above")
        }

        UnreadLevel.Dot -> {
            Box(
                modifier
                    .size(10.dp)
                    .background(colors.primary, CircleShape)
                    .semantics { contentDescription = "Unread" },
            )
        }

        UnreadLevel.Count, UnreadLevel.Mention -> {
            val mention = level == UnreadLevel.Mention
            val width = if (fixedWidth) Modifier.width(pillWidth()) else Modifier
            Box(
                modifier =
                    modifier
                        .then(width)
                        .defaultMinSize(minWidth = PILL_HEIGHT, minHeight = PILL_HEIGHT)
                        .background(if (mention) colors.error else colors.primary, CircleShape)
                        .padding(horizontal = PILL_PADDING),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (count > MAX_SHOWN) "$MAX_SHOWN+" else count.toString(),
                    color = if (mention) colors.onError else colors.onPrimary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The most room an [UnreadBadge] takes, so a row can keep its place whether it shows a dot, "1" or "99+"
 * (with [mentionAt], the @ beside a mention's pill too).
 */
@Composable
fun unreadBadgeWidth(mentionAt: Boolean = false): Dp {
    val pill = pillWidth()
    if (!mentionAt) return pill
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
    val density = LocalDensity.current
    val at =
        remember(style, density) {
            with(density) {
                measurer
                    .measure("@", style)
                    .size.width
                    .toDp()
            }
        }
    return pill + AT_GAP + at
}

/** As wide as "99+" needs, so every count is drawn in the same pill. */
@Composable
private fun pillWidth(): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelSmall
    val density = LocalDensity.current
    return remember(style, density) {
        val text =
            with(density) {
                measurer
                    .measure("$MAX_SHOWN+", style, maxLines = 1)
                    .size.width
                    .toDp()
            }
        maxOf(PILL_HEIGHT, text + PILL_PADDING * 2)
    }
}

private const val MAX_SHOWN = 99
private val PILL_HEIGHT = 20.dp
private val PILL_PADDING = 6.dp
private val AT_GAP = 2.dp
