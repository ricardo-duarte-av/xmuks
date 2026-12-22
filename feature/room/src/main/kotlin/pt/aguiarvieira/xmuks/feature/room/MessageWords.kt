package pt.aguiarvieira.xmuks.feature.room

import pt.aguiarvieira.xmuks.core.data.timeline.MessageContent
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineItem
import pt.aguiarvieira.xmuks.core.data.timeline.Translation
import pt.aguiarvieira.xmuks.core.translate.TranslatableText

/** What a message says, or its caption: what a translation replaces. */
internal data class MessageWords(
    val text: String,
    val html: String?,
    /** [html] is plain text with links made in it: its line breaks are meant literally. */
    val plainText: Boolean = false,
) {
    fun translatable(): TranslatableText =
        html?.let { TranslatableText.ofHtml(it, literal = plainText) } ?: TranslatableText.ofPlain(text)

    fun replacedBy(translated: TranslatableText.Translated) =
        copy(text = translated.text, html = translated.html.takeIf { html != null })
}

/** The message's text, or its caption; null when it has neither. */
internal val MessageContent.words: MessageWords?
    get() =
        when (this) {
            is MessageContent.Text -> MessageWords(body, html, plainText).takeUnless { bigEmoji }
            is MessageContent.Image -> caption?.let { MessageWords(it, html) }
            is MessageContent.Video -> caption?.let { MessageWords(it, html) }
            is MessageContent.File -> caption?.let { MessageWords(it, html) }
            is MessageContent.Gallery -> caption?.let { MessageWords(it, html) }
            else -> null
        }

/** The same, saying [words] instead. */
internal fun MessageContent.saying(words: MessageWords): MessageContent =
    when (this) {
        is MessageContent.Text -> copy(body = words.text, html = words.html)
        is MessageContent.Image -> copy(caption = words.text, html = words.html)
        is MessageContent.Video -> copy(caption = words.text, html = words.html)
        is MessageContent.File -> copy(caption = words.text, html = words.html)
        is MessageContent.Gallery -> copy(caption = words.text, html = words.html)
        else -> this
    }

/** The message as it was sent, when it's shown translated. */
internal val TimelineItem.Message.untranslated: TimelineItem.Message
    get() =
        when (val shown = translation) {
            null -> this
            Translation.Working -> copy(translation = null)
            is Translation.Done -> copy(content = shown.original, translation = null)
        }
