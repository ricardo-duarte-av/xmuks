package pt.aguiarvieira.xmuks.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.translate.MessageTranslator
import javax.inject.Inject

/** The languages downloaded for translating messages: the phone's, whichever account is shown. */
@HiltViewModel
class DownloadedLanguagesViewModel
    @Inject
    constructor(
        private val translator: MessageTranslator,
    ) : ViewModel() {
        private val _languages = MutableStateFlow<List<String>>(emptyList())
        val languages: StateFlow<List<String>> = _languages.asStateFlow()

        init {
            change { }
        }

        fun delete(language: String) = change { translator.delete(language) }

        /** Does [work], then lists what's there; if ML Kit fails, the list stays as it was. */
        private fun change(work: suspend () -> Unit) {
            viewModelScope.launch {
                runCatching {
                    work()
                    _languages.value = translator.downloaded().sortedBy(MessageTranslator::nameOf)
                }.onFailure { if (it is CancellationException) throw it }
            }
        }
    }

/** The downloaded languages, each with a way to remove it. */
@Composable
internal fun DownloadedLanguages(
    modifier: Modifier = Modifier,
    viewModel: DownloadedLanguagesViewModel = hiltViewModel(),
) {
    val languages by viewModel.languages.collectAsStateWithLifecycle()
    Column(modifier) {
        languages.forEach { language ->
            ListItem(
                supportingContent = { Text(stringResource(R.string.language_downloaded)) },
                trailingContent = {
                    TextButton(onClick = { viewModel.delete(language) }) { Text(stringResource(R.string.remove)) }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) { Text(MessageTranslator.nameOf(language)) }
        }
    }
}
