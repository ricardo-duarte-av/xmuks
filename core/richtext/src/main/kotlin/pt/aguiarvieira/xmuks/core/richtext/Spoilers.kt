package pt.aguiarvieira.xmuks.core.richtext

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import kotlinx.coroutines.launch

/** A paragraph's spoilers as shown: [text] to draw, and [covers] to draw over it once laid out. */
internal class Spoilers(
    val text: AnnotatedString,
    val covers: Modifier,
) {
    /** The text's layout, written by its `onTextLayout`; the covers follow its lines. */
    var layout by mutableStateOf<TextLayoutResult?>(null)
}

/**
 * [text]'s spoilers, hidden until tapped and hidden again by another tap; each cover fades out as
 * it's revealed and back in as it's hidden, its dust moving meanwhile. [color] is the text's.
 */
@Composable
internal fun rememberSpoilers(
    text: AnnotatedString,
    color: Color,
): Spoilers {
    val spoilers = remember(text) { spoilerRanges(text) }
    var revealed by remember(text) { mutableStateOf(emptySet<String>()) }
    val alphas = remember(text) { spoilers.associate { it.item to Animatable(1f) } }
    LaunchedEffect(alphas, revealed) {
        alphas.forEach { (id, alpha) -> launch { alpha.animateTo(if (id in revealed) 0f else 1f, tween(REVEAL_MS)) } }
    }
    val clock = remember(text) { mutableLongStateOf(0L) }
    LaunchedEffect(clock, alphas, revealed) {
        clock.runWhile { alphas.any { (id, alpha) -> id !in revealed || alpha.value > 0f } }
    }
    return remember(text, revealed, color) {
        if (spoilers.isEmpty()) return@remember Spoilers(text, Modifier)
        val toggle = { id: String -> revealed = if (id in revealed) revealed - id else revealed + id }
        lateinit var shown: Spoilers
        val covers =
            Modifier.drawWithCache {
                val drawn =
                    shown.layout?.let { layout ->
                        spoilers.map { it.item to SpoilerCover(layout.getPathForRange(it.start, it.end), color, this) }
                    }
                onDrawWithContent {
                    drawContent()
                    drawn?.forEach { (id, cover) ->
                        val alpha = alphas[id]?.value ?: 0f
                        if (alpha > 0f) cover.draw(this, clock.longValue, alpha)
                    }
                }
            }
        shown = Spoilers(withSpoilers(text, spoilers, revealed, toggle), covers)
        shown
    }
}

/**
 * Moves the time dust is drawn at, for as long as [hiding]. Read it only in the draw phase: the
 * dust then moves with no recomposition and no relayout. With system animations off, or in battery
 * saver, it doesn't move.
 */
private suspend fun MutableLongState.runWhile(hiding: () -> Boolean) {
    if (!ValueAnimator.areAnimatorsEnabled()) return
    while (hiding()) {
        withInfiniteAnimationFrameMillis { if (it - longValue >= FRAME_MS) longValue = it }
    }
}

/**
 * The covers over a snippet's spoilers, which stay hidden (a tap on a snippet is for what holds
 * it): [modifier] draws them once [layout] holds the text's laid-out lines.
 */
class SnippetSpoilers internal constructor(
    ranges: List<AnnotatedString.Range<String>>,
    color: Color,
    clock: LongState,
) {
    /** The text's layout, written by its `onTextLayout`. */
    var layout by mutableStateOf<TextLayoutResult?>(null)

    val modifier: Modifier =
        if (ranges.isEmpty()) {
            Modifier
        } else {
            Modifier.drawWithCache {
                val covers =
                    layout?.let { layout ->
                        ranges.map { SpoilerCover(layout.visiblePath(it.start, it.end), color, this) }
                    }
                onDrawWithContent {
                    drawContent()
                    covers?.forEach { it.draw(this, clock.longValue, 1f) }
                }
            }
        }
}

/** The covers for [text]'s spoilers, [text] being a snippet's ([rememberHtmlSnippet]) drawn in [color]. */
@Composable
fun rememberSnippetSpoilers(
    text: AnnotatedString,
    color: Color,
): SnippetSpoilers {
    val ranges = remember(text) { spoilerRanges(text) }
    val clock = remember(ranges) { mutableLongStateOf(0L) }
    LaunchedEffect(clock, ranges) { clock.runWhile { ranges.isNotEmpty() } }
    return remember(ranges, color, clock) { SnippetSpoilers(ranges, color, clock) }
}

/**
 * Where [start] to [end] shows, line by line: a snippet cut short hides the rest of its text, and
 * its ellipsis, standing in for the first character cut, counts as shown.
 */
private fun TextLayoutResult.visiblePath(
    start: Int,
    end: Int,
): Path {
    val path = Path()
    if (end <= start || end > layoutInput.text.length) return path
    for (line in getLineForOffset(start)..getLineForOffset(end - 1)) {
        val ellipsis = if (isLineEllipsized(line)) 1 else 0
        val from = maxOf(start, getLineStart(line))
        val to = minOf(end, getLineEnd(line, visibleEnd = true) + ellipsis)
        if (to > from) path.addPath(getPathForRange(from, to))
    }
    return path
}

/**
 * [text] as shown with its [spoilers]: each one taps to reveal and taps again to hide. A hidden
 * one's text and backgrounds are invisible (its cover is drawn by [SpoilerCover]), its links don't
 * open, and its inline images are swapped for blank ones ([HIDDEN_PREFIX]).
 */
internal fun withSpoilers(
    text: AnnotatedString,
    spoilers: List<AnnotatedString.Range<String>>,
    revealed: Set<String>,
    toggle: (String) -> Unit,
): AnnotatedString {
    val hidden = spoilers.filter { it.item !in revealed }

    fun inHidden(
        start: Int,
        end: Int,
    ) = hidden.any { it.start < end && start < it.end }
    return buildAnnotatedString {
        append(text.text)
        text.spanStyles.forEach { addStyle(it.item, it.start, it.end) }
        text.paragraphStyles.forEach { addStyle(it.item, it.start, it.end) }
        text.getStringAnnotations(0, text.length).forEach {
            val item = if (it.tag == INLINE_TAG && inHidden(it.start, it.end)) HIDDEN_PREFIX + it.item else it.item
            addStringAnnotation(it.tag, item, it.start, it.end)
        }
        // Spoilers first: a link inside a revealed one is laid over it, so the link wins the tap.
        spoilers.forEach { s ->
            addLink(LinkAnnotation.Clickable(HtmlParser.SPOILER_TAG + s.item, PLAIN) { toggle(s.item) }, s.start, s.end)
        }
        text.getLinkAnnotations(0, text.length).forEach { link ->
            if (inHidden(link.start, link.end)) return@forEach
            when (val item = link.item) {
                is LinkAnnotation.Url -> addLink(item, link.start, link.end)
                is LinkAnnotation.Clickable -> addLink(item, link.start, link.end)
            }
        }
        hidden.forEach {
            addStyle(
                SpanStyle(color = Color.Transparent, background = Color.Transparent),
                it.start,
                it.end
            )
        }
    }
}

/** Tapping a spoiler isn't a link: no link's underline. */
private val PLAIN = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.None))

/** An inline image inside a hidden spoiler: the same space, nothing drawn. */
internal const val HIDDEN_PREFIX = "hidden:"
internal const val INLINE_TAG = "androidx.compose.foundation.text.inlineContent"

private const val REVEAL_MS = 250

/** The dust moves at about 30 frames a second, whatever the screen's rate: plenty, for less battery. */
private const val FRAME_MS = 30L
