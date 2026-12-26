package pt.aguiarvieira.xmuks.core.translate

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** What language a text is in, for translating it. */
sealed interface Detected {
    /** In [language], one we can translate from. */
    data class From(
        val language: String,
    ) : Detected

    /** It's in the language it would be translated to. */
    data object AlreadyThere : Detected

    /** Can't tell (too short, say), or not one we can translate from. */
    data object Unknown : Detected
}

/**
 * Translates on this phone, with ML Kit: the text never leaves it. Each language is a model of some
 * 30 MB, downloaded once; English comes with the library, and every translation goes through it.
 * Languages are ML Kit's codes (ISO 639-1, mostly).
 */
@Singleton
class MessageTranslator
    @Inject
    constructor() {
        private val models get() = RemoteModelManager.getInstance()

        /** The language of [text], to translate it to [target]. */
        suspend fun detect(
            text: String,
            target: String,
        ): Detected {
            val guesses =
                LanguageIdentification.getClient().use { identifier ->
                    identifier.identifyPossibleLanguages(text).await().mapNotNull { guess ->
                        supported(guess.languageTag)?.let { it to guess.confidence }
                    }
                }
            val (likeliest, confidence) = guesses.firstOrNull() ?: return Detected.Unknown
            if (likeliest == target && confidence >= SURE) return Detected.AlreadyThere
            // Asked to translate it, so a doubtful guess is still worth a try.
            return guesses.firstOrNull { it.first != target }?.let { Detected.From(it.first) } ?: Detected.AlreadyThere
        }

        /** Which of [languages] still have to be downloaded. */
        suspend fun missing(vararg languages: String): List<String> =
            languages.filter { it != TranslateLanguage.ENGLISH && !models.isModelDownloaded(model(it)).await() }

        /** [parts] from [source] to [target], downloading what's missing first. */
        suspend fun translate(
            parts: List<String>,
            source: String,
            target: String,
        ): List<String> =
            clientFor(source, target).use { translator ->
                withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) {
                    translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
                    true
                } ?: throw IOException("the language download took too long")
                parts.map { translator.translate(it).await() }
            }

        /** For translating many messages in a row, with what's on the phone; to be closed after. */
        fun offline() = Offline()

        /**
         * Translates without ever downloading, and only what's surely in another language: for messages
         * nobody asked to translate. Keeps its models loaded between messages, until it's closed.
         */
        inner class Offline internal constructor() : AutoCloseable {
            private val identifier = lazy { LanguageIdentification.getClient() }
            private val translators = mutableMapOf<Pair<String, String>, Translator>()

            /** The language [text] is in, when there's little doubt and it's one we translate from. */
            suspend fun languageOf(text: String): String? =
                identifier.value
                    .identifyPossibleLanguages(text)
                    .await()
                    .maxByOrNull { it.confidence }
                    ?.takeIf { it.confidence >= CERTAIN }
                    ?.let { supported(it.languageTag) }

            /** [parts] from [source] to [target]; fails when either isn't downloaded. */
            suspend fun translate(
                parts: List<String>,
                source: String,
                target: String,
            ): List<String> {
                val translator = translators.getOrPut(source to target) { clientFor(source, target) }
                return parts.map { translator.translate(it).await() }
            }

            override fun close() {
                if (identifier.isInitialized()) identifier.value.close()
                translators.values.forEach { it.close() }
                translators.clear()
            }
        }

        /** The languages on this phone that can be removed (English can't). */
        suspend fun downloaded(): List<String> =
            models
                .getDownloadedModels(TranslateRemoteModel::class.java)
                .await()
                .map { it.language }
                .filter { it != TranslateLanguage.ENGLISH }

        suspend fun delete(language: String) {
            models.deleteDownloadedModel(model(language)).await()
        }

        private fun clientFor(
            source: String,
            target: String,
        ): Translator =
            Translation.getClient(
                TranslatorOptions
                    .Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(target)
                    .build(),
            )

        private fun model(language: String) = TranslateRemoteModel.Builder(language).build()

        companion object {
            /** The phone's own language, or English when it can't be translated to. */
            fun deviceLanguage(): String = supported(Locale.getDefault().toLanguageTag()) ?: TranslateLanguage.ENGLISH

            /** [language]'s name in the phone's own. */
            fun nameOf(language: String): String =
                Locale.forLanguageTag(language).displayLanguage.replaceFirstChar { it.titlecase(Locale.getDefault()) }

            /** ML Kit's code for a BCP 47 [tag], if it translates that language (in its own script). */
            private fun supported(tag: String): String? {
                // "ru-Latn": romanised, which the models for the language's own script can't read.
                if (tag.endsWith("-Latn", ignoreCase = true)) return null
                val language = tag.substringBefore('-')
                return TranslateLanguage.fromLanguageTag(if (language == "nb") "no" else language)
            }

            private const val SURE = 0.5f

            /** Surer than [SURE]: nobody asked, so a wrong guess would garble a message for nothing. */
            private const val CERTAIN = 0.7f
            private const val DOWNLOAD_TIMEOUT_MS = 5 * 60_000L
        }
    }
