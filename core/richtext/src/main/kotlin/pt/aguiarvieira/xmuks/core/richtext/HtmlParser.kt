package pt.aguiarvieira.xmuks.core.richtext

import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.withAnnotation
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/** Block-level pieces of a formatted message. */
sealed interface HtmlBlock {
    data class Paragraph(
        val text: AnnotatedString,
    ) : HtmlBlock

    data class Heading(
        val level: Int,
        val text: AnnotatedString,
    ) : HtmlBlock

    data class Quote(
        val blocks: List<HtmlBlock>,
    ) : HtmlBlock

    /** A code block; [tokens] are gomuks' syntax highlighting (Chroma classes), [language] as tagged. */
    data class Code(
        val code: String,
        val tokens: List<CodeToken> = emptyList(),
        val language: String? = null,
    ) : HtmlBlock

    data class Bullets(
        val ordered: Boolean,
        val start: Int,
        val items: List<List<HtmlBlock>>,
    ) : HtmlBlock

    data object Rule : HtmlBlock

    /** Display maths (`data-mx-maths` on a div): its LaTeX, and the text to show when it can't be drawn. */
    data class Maths(
        val latex: String,
        val fallback: String,
    ) : HtmlBlock

    /** A sized image (not an emoji), in dp; [link] when it's wrapped in one. */
    data class Picture(
        val mxc: String,
        val width: Int,
        val height: Int,
        val alt: String,
        val link: String?,
    ) : HtmlBlock
}

/** Colours the parser needs from the theme. */
data class HtmlColors(
    val link: Color,
    val mention: Color,
    val mentionBackground: Color,
    val codeBackground: Color,
    val spoiler: Color,
)

/**
 * Parses gomuks' sanitised message HTML (`local_content.sanitized_html`) into blocks of annotated
 * text. Inline images (custom emoji) become inline-content placeholders keyed `img:<src>` with
 * their alternate text. Mentions (gomuks rewrites matrix.to links to `matrix:` URIs with the
 * `hicli-matrix-uri-*` classes) render as pills ([PILL_TAG]). Maths (`data-mx-maths`, which gomuks
 * rewrites to `<hicli-math latex displaymode>`) is a [HtmlBlock.Maths] when displayed, an
 * inline-content placeholder ([MATHS_PREFIX]) inline; its own content is the fallback.
 */
class HtmlParser(
    private val colors: HtmlColors,
    /**
     * Plain-text messages (gomuks' `was_plaintext`, linkified into HTML) keep their whitespace and
     * line breaks as typed — gomuks web shows them `pre-wrap`. Real HTML collapses whitespace the
     * way a browser does, so source indentation and newlines never become line breaks.
     */
    private val preserveWhitespace: Boolean = false,
    /** Images drawn; if not, their alt text instead (gomuks' `show_inline_images`). */
    private val images: Boolean = true,
    /** What we call whoever a mention's link points at (see [LocalPersonNames]). */
    private val names: ((href: String) -> String?)? = null,
) {
    private val ws = WhitespaceWriter(preserveWhitespace)

    /** Spoilers so far: each one's annotation item, so each is revealed on its own. */
    private var spoilers = 0

    fun parse(html: String): List<HtmlBlock> = blocks(Jsoup.parseBodyFragment(html).body().childNodes())

    private fun blocks(nodes: List<Node>): List<HtmlBlock> {
        val out = mutableListOf<HtmlBlock>()
        val inline = mutableListOf<Node>()

        fun flush() {
            if (inline.isEmpty()) return
            val text = inlineText(inline)
            if (text.text.isNotBlank() || text.hasImages()) out += HtmlBlock.Paragraph(text.trimNewlines())
            inline.clear()
        }
        for (node in nodes) {
            val block = (node as? Element)?.let(::block)
            if (block == null) {
                inline += node
            } else {
                flush()
                out += block
            }
        }
        flush()
        return out
    }

    /** The blocks an element makes, or null when it's inline and belongs to the running paragraph. */
    private fun block(el: Element): List<HtmlBlock>? =
        when (el.normalName()) {
            // Containers. Table cells become lines of their own: a real table layout is more than a
            // chat bubble can hold.
            in CONTAINERS -> {
                // A raw `<div data-mx-maths>` is display maths, not a container.
                displayMaths(el)?.let(::listOf) ?: blocks(el.childNodes())
            }

            "blockquote" -> {
                listOf(HtmlBlock.Quote(blocks(el.childNodes())))
            }

            "pre" -> {
                listOf(codeBlockOf(el))
            }

            "ul", "ol" -> {
                listOf(
                    HtmlBlock.Bullets(
                        ordered = el.normalName() == "ol",
                        start = el.attr("start").toIntOrNull() ?: 1,
                        items = el.children().filter { it.normalName() == "li" }.map { blocks(it.childNodes()) },
                    ),
                ).filter { it.items.any(List<HtmlBlock>::isNotEmpty) } // "<ul>  </ul>" shows nothing
            }

            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                listOf(HtmlBlock.Heading(el.normalName()[1].digitToInt(), inlineText(el.childNodes()).trimNewlines()))
            }

            "hr" -> {
                listOf(HtmlBlock.Rule)
            }

            else -> {
                displayMaths(el)?.let(::listOf) ?: picture(el)?.let(::listOf)
            }
        }

    /**
     * A sized image stands as a block of its own, as does a link around nothing but one (a banner
     * linking to a website). Text flowing around a picture that tall would only look broken.
     */
    private fun picture(el: Element): HtmlBlock.Picture? {
        if (!images) return null
        if (el.normalName() == "a") {
            val shown = el.childNodes().filterNot { (it is TextNode && it.isBlank) || (it is Element && it.isHidden()) }
            val img = (shown.singleOrNull() as? Element)?.takeIf { it.normalName() == "img" } ?: return null
            val href = el.attr("href").takeIf { it.startsWith("https://") || it.startsWith("http://") }
            return picture(img)?.copy(link = href)
        }
        if (el.normalName() != "img" || el.hasClass("hicli-custom-emoji") || el.hasAttr("data-mx-emoticon")) return null
        val (width, height) = imageSize(el) ?: return null
        val src = toMxc(el.attr("src")) ?: return null
        return HtmlBlock.Picture(src, width, height, el.attr("alt").ifBlank { el.attr("title") }, link = null)
    }

    private fun inlineText(nodes: List<Node>): AnnotatedString {
        ws.reset()
        return buildAnnotatedString { nodes.forEach { append(it) } }
    }

    private fun AnnotatedString.Builder.append(node: Node) {
        when (node) {
            is TextNode -> ws.text(this, node.wholeText)

            // gomuks pairs each inline image with a hidden fallback link: never shown. Inline maths
            // (gomuks' `<hicli-math>`, raw HTML's `<span data-mx-maths>`) is a placeholder.
            is Element -> if (!node.isHidden() && !appendMaths(node, ws)) appendElement(node)
        }
    }

    /**
     * A block element nested in inline context (say, a heading inside a link): its text keeps a line
     * of its own, and headings stay bold.
     */
    private fun AnnotatedString.Builder.appendNestedBlock(el: Element) {
        ws.lineBreakIfNeeded(this)
        if (el.normalName() in HEADINGS) {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { children(el) }
        } else {
            children(el)
        }
        ws.newline(this)
    }

    private fun AnnotatedString.Builder.children(el: Element) = el.childNodes().forEach { append(it) }

    private fun AnnotatedString.Builder.appendElement(el: Element) {
        when (el.normalName()) {
            "br" -> {
                ws.newline(this)
            }

            "b", "strong" -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { children(el) }
            }

            "i", "em" -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children(el) }
            }

            "u", "ins" -> {
                withStyle(SpanStyle(textDecoration = TextDecoration.Underline)) { children(el) }
            }

            "s", "del", "strike" -> {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { children(el) }
            }

            "code" -> {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = colors.codeBackground)) {
                    ws.verbatim(this, el.wholeText())
                }
            }

            "sup" -> {
                withStyle(SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = SMALL.em)) { children(el) }
            }

            "sub" -> {
                withStyle(SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = SMALL.em)) { children(el) }
            }

            "a" -> {
                appendLink(el)
            }

            "img" -> {
                appendImage(el)
            }

            "span", "font" -> {
                appendSpan(el)
            }

            in INLINE_BLOCKS -> {
                appendNestedBlock(el)
            }

            else -> {
                children(el)
            }
        }
    }

    private fun AnnotatedString.Builder.appendLink(el: Element) {
        val href = el.attr("href")
        val mxc = mxcLink(el)
        val mention = el.classNames().any { it.startsWith("hicli-matrix-uri") }
        if (mention) {
            // A pill, drawn behind the text (see [drawPills]); narrow no-break spaces inside its ends,
            // stretched wider, keep the text clear of the pill's rounded ends without letting a line
            // break there.
            withAnnotation(PILL_TAG, href) {
                val pill = SpanStyle(color = colors.mention, fontWeight = FontWeight.SemiBold)
                withStyle(pill) {
                    // Its own styles: a link's default ones (primary, underlined) would win over the pill's.
                    withLink(
                        LinkAnnotation.Url(href, TextLinkStyles(pill.copy(textDecoration = TextDecoration.None)))
                    ) {
                        withStyle(PILL_PAD_STYLE) { ws.verbatim(this, PILL_PAD) }
                        val name = names?.invoke(href)
                        if (name == null) {
                            children(el)
                        } else {
                            ws.verbatim(this, if (el.text().startsWith("@")) "@$name" else name)
                        }
                        withStyle(PILL_PAD_STYLE) { ws.verbatim(this, PILL_PAD) }
                    }
                }
            }
        } else if (href.startsWith("http://") || href.startsWith("https://") || href.startsWith("mailto:")) {
            withStyle(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline)) {
                withLink(LinkAnnotation.Url(href)) { children(el) }
            }
        } else if (mxc != null) {
            // A bare `mxc://` URI in the text (gomuks wraps it as `hicli-mxc-url`): opens like media.
            withStyle(SpanStyle(color = colors.link, textDecoration = TextDecoration.Underline)) {
                withLink(LinkAnnotation.Url(mxc)) { children(el) }
            }
        } else {
            children(el)
        }
    }

    /**
     * Inline image, rendered by the caller through InlineTextContent: custom emoji (and images
     * without a size) at text height, others at their own size (see [imageSize]).
     */
    private fun AnnotatedString.Builder.appendImage(el: Element) {
        val src = toMxc(el.attr("src")).takeIf { images }
        val alt = el.attr("alt").ifBlank { el.attr("title") }.ifBlank { "🖼" }
        if (src == null) {
            ws.verbatim(this, alt)
            return
        }
        val emoji = el.hasClass("hicli-custom-emoji") || el.hasAttr("data-mx-emoticon")
        val size = if (emoji) null else imageSize(el)
        appendInlineContent(
            if (size ==
                null
            ) {
                "$IMAGE_PREFIX$src"
            } else {
                "$PICTURE_PREFIX${size.first}x${size.second}:$src"
            },
            alt
        )
        ws.wroteContent()
    }

    /**
     * Colours and spoilers. gomuks rewrites `data-mx-color`, `color` and `data-mx-bg-color` into a
     * `style` attribute and spoilers into the `hicli-spoiler` class; raw HTML keeps the originals.
     */
    private fun AnnotatedString.Builder.appendSpan(el: Element) {
        // gomuks writes a spoiler's reason as a span of its own; raw HTML keeps it in the attribute.
        if (el.hasClass("spoiler-reason")) {
            appendSpoilerReason(el.text())
            return
        }
        if (el.hasAttr("data-mx-spoiler") || el.hasClass("hicli-spoiler")) {
            el.attr("data-mx-spoiler").takeIf { it.isNotBlank() }?.let { appendSpoilerReason(it) }
            pushStringAnnotation(SPOILER_TAG, (spoilers++).toString())
            children(el)
            pop()
            return
        }
        val style = el.attr("style")
        val color =
            parseColor(
                CSS_COLOR
                    .find(style)
                    ?.groupValues
                    ?.get(1)
                    .orEmpty()
            )
                ?: parseColor(el.attr("data-mx-color").ifBlank { el.attr("color") })
        val background =
            parseColor(
                CSS_BACKGROUND
                    .find(style)
                    ?.groupValues
                    ?.get(1)
                    .orEmpty()
            )
                ?: parseColor(el.attr("data-mx-bg-color"))
        withStyle(
            SpanStyle(color = color ?: Color.Unspecified, background = background ?: Color.Unspecified)
        ) { children(el) }
    }

    /** Small and muted, in brackets, as gomuks web shows it. */
    private fun AnnotatedString.Builder.appendSpoilerReason(reason: String) {
        withStyle(SpanStyle(color = colors.spoiler, fontSize = REASON.em)) { ws.verbatim(this, "($reason) ") }
    }

    private fun AnnotatedString.hasImages() = getStringAnnotations(INLINE_TAG, 0, length).isNotEmpty()

    /**
     * Strips what block boundaries leave at the edges: line breaks, and (for HTML, where spaces are
     * collapsed anyway) the space before or after them.
     */
    private fun AnnotatedString.trimNewlines(): AnnotatedString {
        val edge: (Char) -> Boolean = if (preserveWhitespace) { c -> c == '\n' } else { c -> c == '\n' || c == ' ' }
        val start = text.indexOfFirst { !edge(it) }.takeIf { it >= 0 } ?: return AnnotatedString("")
        val end = text.indexOfLast { !edge(it) } + 1
        return subSequence(start, end)
    }

    companion object {
        const val IMAGE_PREFIX = "img:"

        /** A spoiler's text is annotated with this tag (see [spoilerRanges]); drawn hidden until tapped. */
        const val SPOILER_TAG = "spoiler"

        /** A mention's text (padding included) is annotated with this tag: drawn as a pill. */
        const val PILL_TAG = "pill"

        /** Inside a pill's ends: a narrow no-break space. */
        internal const val PILL_PAD = "\u202F"

        /**
         * Each [PILL_PAD] stretched to about 0.4 em: the pill's rounded ends would otherwise touch its
         * first and last letters (tall and deep ones most, where the ends curve in). Stretched, not
         * letter-spaced: Android drops half a character's letter spacing at a line's start and where a
         * position is measured, so a pill starting a line or ending anywhere lost half its room on
         * that side.
         */
        private val PILL_PAD_STYLE = SpanStyle(textGeometricTransform = TextGeometricTransform(scaleX = 3.7f))

        /** A sized picture: `pic:<width>x<height>:<mxc>`, in dp. */
        const val PICTURE_PREFIX = "pic:"

        /** Inline maths: `math:<latex>`, the placeholder's text its fallback. */
        const val MATHS_PREFIX = "math:"
        private val CONTAINERS =
            setOf(
                "p",
                "div",
                "section",
                "article",
                "details",
                "summary",
                "figure",
                "figcaption",
                "table",
                "thead",
                "tbody",
                "tfoot",
                "tr",
                "td",
                "th",
                "caption",
            )

        private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

        /** Block elements that can turn up inside inline ones; each keeps a line of its own. */
        private val INLINE_BLOCKS =
            HEADINGS + setOf("p", "div", "li", "ul", "ol", "blockquote", "pre", "tr", "table", "details", "summary")
        private const val SMALL = 0.75f
        private const val REASON = 0.8f
    }
}

/** Where [text]'s spoilers are. */
fun spoilerRanges(text: AnnotatedString): List<AnnotatedString.Range<String>> =
    text.getStringAnnotations(HtmlParser.SPOILER_TAG, 0, text.length)

private fun Element.isHidden() = attr("style").replace(" ", "").contains("display:none")
