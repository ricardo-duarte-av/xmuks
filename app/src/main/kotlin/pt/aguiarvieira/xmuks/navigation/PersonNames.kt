package pt.aguiarvieira.xmuks.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import pt.aguiarvieira.xmuks.core.data.commands.MatrixLink
import pt.aguiarvieira.xmuks.core.data.profile.PersonalProfiles
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.richtext.LocalPersonNames
import javax.inject.Inject

/** The account's screens, with people mentioned in messages called what we call them. */
@Composable
internal fun PersonNames(
    names: PersonNamesViewModel = hiltViewModel(key = "person-names"),
    content: @Composable () -> Unit,
) {
    val overrides by names.overrides.collectAsStateWithLifecycle()
    val nameOf =
        remember(overrides) {
            if (overrides.isEmpty()) null else { href: String -> nameOf(href, overrides) }
        }
    CompositionLocalProvider(LocalPersonNames provides nameOf, content)
}

/** The name we gave whoever [href] (a Matrix link) points at; null for none. */
private fun nameOf(
    href: String,
    overrides: ProfileOverrides,
): String? =
    runCatching { MatrixLink.parse(href) }
        .getOrNull()
        ?.let { overrides.name(it.id, null) }

@HiltViewModel
internal class PersonNamesViewModel
    @Inject
    constructor(
        personal: PersonalProfiles,
    ) : ViewModel() {
        val overrides: StateFlow<ProfileOverrides> =
            personal.overrides.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileOverrides.NONE)
    }
