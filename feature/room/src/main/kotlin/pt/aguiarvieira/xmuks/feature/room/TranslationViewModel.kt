package pt.aguiarvieira.xmuks.feature.room

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.data.prefs.PreferenceStore
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineItem
import pt.aguiarvieira.xmuks.core.data.timeline.Translation
import pt.aguiarvieira.xmuks.core.translate.Detected
import pt.aguiarvieira.xmuks.core.translate.MessageTranslator
import javax.inject.Inject

/** Why a message wasn't translated. */
internal sealed interface TranslationProblem {
    data object UnknownLanguage : TranslationProblem

    data class AlreadyIn(
        val language: String,
    ) : TranslationProblem

    data class Failed(
        val reason: String,
    ) : TranslationProblem
}

/** A translation waiting for the user's word to download the [missing] languages. */
internal class LanguageDownload(
    val eventId: String,
    val words: MessageWords,
    val source: String,
    val target: String,
    val missing: List<String>,
)

/**
 * The messages translated on this screen, by request: kept while the room is open, never stored or
 * sent. A message edited meanwhile shows its new text, untranslated.
 */
@HiltViewModel
class TranslationViewModel
    @Inject
    constructor(
        private val translator: MessageTranslator,
        private val preferences: PreferenceStore,
    ) : ViewModel() {
        /** What was translated, and to what (null while it's on its way). */
        private class Entry(
            val source: MessageWords,
            val result: MessageWords? = null,
        )

        private val entries = mutableStateMapOf<String, Entry>()
        private val jobs = mutableMapOf<String, Job>()
        private val problemQueue = Channel<TranslationProblem>(Channel.BUFFERED)

        internal val problems: Flow<TranslationProblem> = problemQueue.receiveAsFlow()

        /** Languages to download before going on, if the user agrees. */
        internal var asking by mutableStateOf<LanguageDownload?>(null)
            private set

        /** [message] as it's to be shown: with its translation in place, if it has one. */
        internal fun shown(message: TimelineItem.Message): TimelineItem.Message {
            val entry = entries[message.eventId]?.takeIf { it.source == message.content.words } ?: return message
            val result = entry.result ?: return message.copy(translation = Translation.Working)
            return message.copy(
                content = message.content.saying(result),
                translation = Translation.Done(message.content),
            )
        }

        /** Translates [message], or goes back to the original when it's shown translated. */
        internal fun toggle(message: TimelineItem.Message) {
            if (message.translation != null) {
                entries.remove(message.eventId)
                jobs.remove(message.eventId)?.cancel()
            } else {
                message.content.words?.let { translate(message.eventId, it) }
            }
        }

        internal fun download(request: LanguageDownload) {
            asking = null
            run(request.eventId, request.words) { finish(request) }
        }

        internal fun dontDownload() {
            asking = null
        }

        private fun translate(
            eventId: String,
            words: MessageWords,
        ) = run(eventId, words) {
            val chosen = preferences.value(Prefs.translateTo).first()
            val target = chosen?.takeIf { it != Prefs.DEVICE_LANGUAGE } ?: MessageTranslator.deviceLanguage()
            val text = words.translatable().parts.joinToString("\n")
            when (val detected = translator.detect(text, target)) {
                Detected.Unknown -> {
                    giveUp(eventId, TranslationProblem.UnknownLanguage)
                }

                Detected.AlreadyThere -> {
                    giveUp(eventId, TranslationProblem.AlreadyIn(target))
                }

                is Detected.From -> {
                    val missing = translator.missing(detected.language, target)
                    val request = LanguageDownload(eventId, words, detected.language, target, missing)
                    if (missing.isEmpty()) {
                        finish(request)
                    } else {
                        entries.remove(eventId)
                        asking = request
                    }
                }
            }
        }

        private suspend fun finish(request: LanguageDownload) {
            val text = request.words.translatable()
            val translated = text.with(translator.translate(text.parts, request.source, request.target))
            entries[request.eventId] = Entry(request.words, request.words.replacedBy(translated))
        }

        private fun giveUp(
            eventId: String,
            problem: TranslationProblem,
        ) {
            entries.remove(eventId)
            problemQueue.trySend(problem)
        }

        private fun run(
            eventId: String,
            words: MessageWords,
            work: suspend () -> Unit,
        ) {
            jobs[eventId]?.cancel()
            entries[eventId] = Entry(words)
            jobs[eventId] =
                viewModelScope.launch {
                    runCatching { work() }.onFailure {
                        if (it is CancellationException) throw it
                        giveUp(eventId, TranslationProblem.Failed(it.message ?: it.javaClass.simpleName))
                    }
                }
        }
    }
