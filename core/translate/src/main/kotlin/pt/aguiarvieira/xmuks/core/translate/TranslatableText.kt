package pt.aguiarvieira.xmuks.core.translate

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * A message's text split into what a translator may have ([parts]) and what it never sees: code
 * (`<code>`, `<pre>`, and anything between backticks as typed), links, mentions, custom emoji and
 * maths. Those stay exactly as they are, where they are.
 *
 * The translator takes plain text, so a sentence with some words in bold goes to it whole and comes
 * back without the bold; a line that is bold from end to end stays bold.
 */
class TranslatableText private constructor(
    private val document: Document,
    /** Whitespace and line breaks are meant literally (plain text). */
    private val literal: Boolean,
) {
    /** The words in [node], between the whitespace around them. */
    private class Piece(
        val node: TextNode,
        val before: String,
        val words: String,
        val after: String,
    )

    /** The message with its translation in place: as HTML, and as plain text. */
    data class Translated(
        val html: String,
        val text: String,
    )

    private val pieces = mutableListOf<Piece>()

    init {
        keepAsTyped(document.body())
        gather(document.body())
    }

    /** What to translate, in order; empty when there's nothing (only code, links, emoji…). */
    val parts: List<String> get() = pieces.map { it.words }

    /** The message with [translations] (one for each of [parts]) in their places. */
    fun with(translations: List<String>): Translated {
        require(translations.size == pieces.size) { "${translations.size} translations of ${pieces.size} parts" }
        pieces.zip(translations) { piece, words -> piece.node.text(piece.before + words + piece.after) }
        val copy = document.clone()
        copy.select(KEEP).unwrap()
        return Translated(copy.body().html(), plainText(copy.body()))
    }

    /** Wraps what's never translated in the text itself (see [AS_TYPED]) in [KEEP] elements. */
    private fun keepAsTyped(body: Element) {
        // Read as one text: a code fence can span lines, links and paragraphs.
        val text = StringBuilder()
        val nodes = mutableListOf<Pair<Int, TextNode>>()

        fun read(node: Node) {
            if (node is TextNode) {
                nodes += text.length to node
                text.append(node.wholeText)
            } else if (node is Element) {
                when {
                    node.normalName() == "br" -> text.append('\n')

                    // A backtick in it isn't one around text outside it.
                    node.isKept() -> text.append(PLACEHOLDER)

                    else -> node.childNodes().forEach(::read)
                }
                if (node.isBlock) text.append('\n')
            }
        }
        read(body)
        val kept = AS_TYPED.findAll(text).map { it.range }.toList()
        for ((start, node) in nodes) {
            val length = node.wholeText.length
            val inside =
                kept.mapNotNull { range ->
                    val from = (range.first - start).coerceAtLeast(0)
                    val to = (range.last + 1 - start).coerceAtMost(length)
                    if (from < to) from to to else null
                }
            if (inside.isNotEmpty()) wrap(node, inside)
        }
    }

    /** Splits [node], its [ranges] (from, to) each in a [KEEP] element. */
    private fun wrap(
        node: TextNode,
        ranges: List<Pair<Int, Int>>,
    ) {
        val text = node.wholeText
        var at = 0
        for ((from, to) in ranges) {
            if (from > at) node.before(TextNode(text.substring(at, from)))
            node.before(Element(KEEP).appendChild(TextNode(text.substring(from, to))))
            at = to
        }
        if (at < text.length) node.before(TextNode(text.substring(at)))
        node.remove()
    }

    /** Finds the runs of text under [parent], each as much of a sentence as stands together. */
    private fun gather(parent: Element) {
        val run = mutableListOf<Node>()
        for (node in parent.childNodes().toList()) {
            if (node is TextNode || (node is Element && node.isStyling())) {
                run += node
            } else {
                addRun(run)
                if (node is Element && !node.isKept()) gather(node)
            }
        }
        addRun(run)
    }

    /** Takes in [run] (and empties it): text, with nothing but styling in it. */
    private fun addRun(run: MutableList<Node>) {
        val nodes = run.toList()
        run.clear()
        val only = nodes.filterNot { it is TextNode && it.isBlank }.singleOrNull()
        if (only is Element) {
            // Styled from end to end: the style stays, around the translation.
            gather(only)
            return
        }
        val text = nodes.joinToString("") { if (it is TextNode) it.wholeText else (it as Element).wholeText() }
        if (text.none(Char::isLetter)) return
        val first = nodes.first()
        // Line by line where the lines are the writer's own; elsewhere they're only whitespace.
        val lines = if (literal) text.split('\n') else listOf(text.replace(WHITESPACE, " "))
        lines.forEachIndexed { index, line ->
            if (index > 0) first.before(TextNode("\n"))
            val node = TextNode(line)
            first.before(node)
            addPiece(node, line)
        }
        nodes.forEach { it.remove() }
    }

    private fun addPiece(
        node: TextNode,
        line: String,
    ) {
        if (line.none(Char::isLetter)) return
        val words = line.trim()
        val start = line.indexOf(words)
        pieces += Piece(node, line.substring(0, start), words, line.substring(start + words.length))
    }

    private fun plainText(body: Element): String {
        if (literal) return body.wholeText()
        body.getAllElements().filter { it.isHidden() }.forEach { it.remove() }
        body.getAllElements().filter { it !== body && it.isBlock }.forEach { it.appendChild(TextNode("\n")) }
        return body.wholeText().trim().replace(BLANK_LINES, "\n\n")
    }

    companion object {
        /** A message's (sanitised) HTML; [literal] when it's plain text gomuks made links in. */
        fun ofHtml(
            html: String,
            literal: Boolean,
        ) = TranslatableText(Jsoup.parseBodyFragment(html).unformatted(), literal)

        fun ofPlain(text: String) =
            TranslatableText(
                Document.createShell("").unformatted().apply { body().appendChild(TextNode(text)) },
                literal = true,
            )

        private fun Document.unformatted() = apply { outputSettings().prettyPrint(false) }

        private const val KEEP = "xmuks-keep"
        private const val PLACEHOLDER = '\uFFFC'
        private val WHITESPACE = Regex("\\s+")
        private val BLANK_LINES = Regex("\\n{3,}")

        /**
         * Never translated, as typed: code between ``` ``` (or from ``` to the end), `` `` or ` `;
         * then URLs, e-mail addresses, Matrix IDs and :shortcodes:.
         */
        private val AS_TYPED =
            Regex(
                listOf(
                    "```[\\s\\S]*?(?:```|\\z)",
                    "``[^\\n]+?``",
                    "`[^`\\n]+`",
                    "\\b[a-zA-Z][a-zA-Z0-9+.-]*://\\S+",
                    "\\bwww\\.\\S+",
                    "[\\w.+-]+@[\\w-]+\\.[\\w.-]+",
                    "[@#!][^\\s:]+:[\\w-]+(?:\\.[\\w-]+)+",
                    ":[a-zA-Z][\\w+-]*:",
                ).joinToString("|"),
            )
    }
}

/** Only how text looks (nothing a translation must leave whole), all the way down. */
private fun Element.isStyling(): Boolean =
    (normalName() in STYLES || isPlainSpan()) &&
        !isKept() &&
        childNodes().all { it is TextNode || (it is Element && it.isStyling()) }

/** A span that isn't a spoiler: that one's text must not leave it. */
private fun Element.isPlainSpan() =
    normalName() == "span" &&
        !hasAttr("data-mx-spoiler") &&
        !hasClass("hicli-spoiler") &&
        !hasClass("spoiler-reason")

/** Never translated, whatever is in it. */
private fun Element.isKept() =
    normalName() in KEPT ||
        hasAttr("data-mx-maths") ||
        isHidden() ||
        classNames().any { it.startsWith("hicli-matrix-uri") } ||
        isBareLink()

/** A link that shows its own address. */
private fun Element.isBareLink(): Boolean {
    if (normalName() != "a") return false
    val label = wholeText().trim()
    return label.any { it == '.' || it == ':' } && label in attr("href")
}

private fun Element.isHidden() = attr("style").replace(" ", "").contains("display:none")

private val STYLES = setOf("b", "strong", "i", "em", "u", "ins", "s", "del", "strike", "font")
private val KEPT = setOf("code", "pre", "kbd", "samp", "tt", "img", "hicli-math", "xmuks-keep")
