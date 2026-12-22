package pt.aguiarvieira.xmuks.core.translate

import org.junit.Assert.assertEquals
import org.junit.Test

class TranslatableTextTest {
    /** "Translates" to capitals: whatever stays as it was never went to the translator. */
    private fun TranslatableText.shouted() = with(parts.map { it.uppercase() })

    private fun html(html: String) = TranslatableText.ofHtml(html, literal = false).shouted().html

    private fun plain(text: String) = TranslatableText.ofPlain(text).shouted().text

    @Test
    fun `inline code in HTML is kept`() {
        val text = TranslatableText.ofHtml("run <code>git push</code> now", literal = false)
        assertEquals(listOf("run", "now"), text.parts)
        assertEquals("RUN <code>git push</code> NOW", text.shouted().html)
    }

    @Test
    fun `code blocks in HTML are kept`() =
        assertEquals(
            "<p>LOOK</p><pre><code>val a = 1\nval b = 2</code></pre><p>NICE</p>",
            html("<p>look</p><pre><code>val a = 1\nval b = 2</code></pre><p>nice</p>"),
        )

    @Test
    fun `code between backticks as typed is kept`() = assertEquals("RUN `git push` NOW", plain("run `git push` now"))

    @Test
    fun `a fence as typed is kept, over several lines`() = assertEquals("LOOK\n```\nval a\nval b\n```\nNICE", plain("look\n```\nval a\nval b\n```\nnice"))

    @Test
    fun `a fence never closed runs to the end`() = assertEquals("LOOK ```val a\nval b", plain("look ```val a\nval b"))

    @Test
    fun `a fence is kept across a link and line breaks`() {
        val fenced = "```<br>curl <a href=\"https://a.example\">https://a.example</a> now<br>```"
        assertEquals("TRY $fenced DONE", html("try $fenced done"))
    }

    @Test
    fun `a lone backtick keeps nothing`() = assertEquals("IT` S FINE\nOK` YES", plain("it` s fine\nok` yes"))

    @Test
    fun `links, addresses, Matrix IDs and shortcodes are kept`() =
        assertEquals(
            "SEE https://a.example/b?c=d OR me@a.example OR @ana:a.example :wave: BYE",
            plain("see https://a.example/b?c=d or me@a.example or @ana:a.example :wave: bye"),
        )

    @Test
    fun `a link's own label is translated, its address is not`() = assertEquals("<a href=\"https://a.example\">THE SITE</a>", html("<a href=\"https://a.example\">the site</a>"))

    @Test
    fun `mentions and custom emoji are kept`() {
        val mention = "<a class=\"hicli-matrix-uri hicli-matrix-uri-user\" href=\"matrix:u/ana:a.example\">Ana</a>"
        val emoji = "<img class=\"hicli-custom-emoji\" src=\"mxc://a/b\" alt=\"blob\">"
        assertEquals("HI $mention, LOOK $emoji", html("hi $mention, look $emoji"))
    }

    @Test
    fun `a sentence goes whole, without its styles`() {
        val text = TranslatableText.ofHtml("I <b>really</b> want <i>that</i>", literal = false)
        assertEquals(listOf("I really want that"), text.parts)
    }

    @Test
    fun `a line styled from end to end stays so`() = assertEquals("<p><strong>TITLE</strong></p>", html("<p><strong>title</strong></p>"))

    @Test
    fun `a spoiler's text stays hidden`() =
        assertEquals(
            "HE <span class=\"hicli-spoiler\">DIES</span> THEN",
            html("he <span class=\"hicli-spoiler\">dies</span> then"),
        )

    @Test
    fun `nothing to translate`() {
        assertEquals(emptyList<String>(), TranslatableText.ofPlain("`code` 123 👍 https://a.example").parts)
    }

    @Test
    fun `HTML gives its plain text too`() =
        assertEquals(
            "ONE\nTWO",
            TranslatableText.ofHtml("<p>one</p><p>two</p>", literal = false).shouted().text,
        )

    @Test
    fun `what needs escaping stays escaped`() = assertEquals("A &lt; B &amp; C", html("a &lt; b &amp; c"))
}
