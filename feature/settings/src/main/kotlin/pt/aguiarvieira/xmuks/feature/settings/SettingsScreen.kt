package pt.aguiarvieira.xmuks.feature.settings

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pt.aguiarvieira.xmuks.core.data.contacts.ContactsStatus
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenBody
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCard
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCards
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenHeader

/** xmuks' own settings: this device's, global (gomuks' preferences are [PreferencesRoute]'s). */
@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PreferencesViewModel =
        hiltViewModel<PreferencesViewModel, PreferencesViewModel.Factory>(key = "settings") { it.create(null) },
) {
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val edits =
        remember(viewModel) {
            PrefEdits(
                setBool = { pref, scope, value -> viewModel.set(pref, scope, value) },
                setNumber = { pref, scope, value -> viewModel.set(pref, scope, value) },
                setChoice = { pref, scope, value -> viewModel.set(pref, scope, value) },
                clear = viewModel::clear,
            )
        }
    val contacts by viewModel.contactsStatus.collectAsStateWithLifecycle()
    val notes = contacts?.let { mapOf(Prefs.syncContacts.key to contactsNote(it)) }.orEmpty()
    val account by viewModel.account.collectAsStateWithLifecycle()
    SettingsScreen(layers ?: PrefLayers.EMPTY, edits, error, viewModel::errorShown, onBack, modifier, notes, account) {
        DownloadedLanguages()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    layers: PrefLayers,
    edits: PrefEdits,
    error: String?,
    onErrorShow: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A line of how things stand under a preference's explanation, by its key. */
    notes: Map<String, String> = emptyMap(),
    /** The Matrix user whose settings these are (each account has its own); null before it's known. */
    account: String? = null,
    /** The languages downloaded for translating, under the setting for it. */
    downloadedLanguages: @Composable () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    val failed = error?.let { stringResource(R.string.action_failed, it) }
    val errorShown by rememberUpdatedState(onErrorShow)
    LaunchedEffect(failed) {
        if (failed != null) {
            errorShown()
            snackbar.showSnackbar(failed)
        }
    }
    Scaffold(
        modifier = modifier,
        containerColor = ScreenCards.ground,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            ScreenHeader {
                TopAppBar(
                    windowInsets = WindowInsets(0),
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                        }
                    },
                    title = { Text(stringResource(R.string.settings)) },
                )
            }
        },
    ) { padding ->
        ScreenBody(
            Modifier
                .padding(padding)
                .navigationBarsPadding()
                .fillMaxSize(),
        ) {
            val whose =
                account?.let { stringResource(R.string.settings_per_account, it) }
                    ?: stringResource(R.string.settings_per_account_shown)
            PrefList(
                ENTRIES.filter { it.own },
                layers,
                PrefScope.Device,
                edits,
                plain = true,
                notes = notes,
                header = whose,
                downloadedLanguages = downloadedLanguages,
            )
        }
    }
}

/** How many DM partners are in the phone's Contacts, and why some aren't, when a pass failed. */
@Composable
private fun contactsNote(status: ContactsStatus): String {
    val count = pluralStringResource(R.plurals.contacts_status, status.people, status.inContacts, status.people)
    return status.error?.let { stringResource(R.string.contacts_status_failed, count, it) } ?: count
}
