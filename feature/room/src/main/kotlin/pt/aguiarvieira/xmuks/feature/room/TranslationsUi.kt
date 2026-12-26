package pt.aguiarvieira.xmuks.feature.room

import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineItem
import pt.aguiarvieira.xmuks.core.translate.MessageTranslator

/** Translating messages nobody asked about; a new one gives those on screen another try. */
@Stable
class AutoTranslation(
    val translate: suspend (TimelineItem.Message) -> Unit,
)

/** Translates [message] while it's on screen, where [auto] says to. */
@Composable
internal fun AutoTranslateEffect(
    message: TimelineItem.Message,
    auto: AutoTranslation?,
) {
    if (auto == null) return
    LaunchedEffect(auto, message.eventId, message.content.words) { auto.translate(message) }
}

/** Messages translated in place: how each is shown, and translating one (or going back). */
@Stable
class TranslationsUi(
    /** The message as it's to be shown; read where it's drawn, so it follows its translation. */
    val shown: (TimelineItem.Message) -> TimelineItem.Message = { it },
    /** Null where translating isn't offered. */
    val onToggle: ((TimelineItem.Message) -> Unit)? = null,
    /** Translates messages as they come on screen; null where that's off. */
    val auto: AutoTranslation? = null,
) {
    companion object {
        /** Nothing translated, nor offered. */
        val None = TranslationsUi()
    }
}

/**
 * The room's translations, with the question before a download and a toast when one can't be done.
 * [auto]: messages are translated as they come on screen, if their language is on the phone.
 */
@Composable
internal fun rememberTranslations(
    auto: Boolean,
    viewModel: TranslationViewModel = hiltViewModel(),
): TranslationsUi {
    val context = LocalContext.current
    val resources = LocalResources.current
    LaunchedEffect(viewModel, context, resources) {
        viewModel.problems.collect { problem ->
            val text =
                when (problem) {
                    TranslationProblem.UnknownLanguage -> {
                        resources.getString(R.string.translate_unknown)
                    }

                    is TranslationProblem.AlreadyIn -> {
                        resources.getString(R.string.translate_already, MessageTranslator.nameOf(problem.language))
                    }

                    is TranslationProblem.Failed -> {
                        resources.getString(R.string.translate_failed, problem.reason)
                    }
                }
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }
    viewModel.asking?.let { request ->
        DownloadLanguagesDialog(
            request.missing.map(MessageTranslator::nameOf),
            onConfirm = { viewModel.download(request) },
            onDismiss = viewModel::dontDownload,
        )
    }
    LaunchedEffect(viewModel, auto) { if (!auto) viewModel.forgetAuto() }
    val round = viewModel.autoRound
    return remember(viewModel, auto, round) {
        TranslationsUi(
            viewModel::shown,
            viewModel::toggle,
            if (auto) AutoTranslation(viewModel::autoTranslate) else null,
        )
    }
}

@Composable
private fun DownloadLanguagesDialog(
    languages: List<String>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.translate_download_title, languages.joinToString())) },
        text = {
            Text(pluralStringResource(R.plurals.translate_download, languages.size, languages.size * MODEL_MB))
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm
            ) { Text(stringResource(R.string.translate_download_action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** About what a language takes, by ML Kit's documentation. */
private const val MODEL_MB = 30
