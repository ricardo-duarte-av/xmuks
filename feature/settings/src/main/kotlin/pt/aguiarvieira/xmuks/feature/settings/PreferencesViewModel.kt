package pt.aguiarvieira.xmuks.feature.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.data.contacts.ContactsStatus
import pt.aguiarvieira.xmuks.core.data.contacts.ContactsSync
import pt.aguiarvieira.xmuks.core.data.prefs.Pref
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope
import pt.aguiarvieira.xmuks.core.data.prefs.PreferenceStore
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.rooms.RoomListRepository
import pt.aguiarvieira.xmuks.core.data.wallpaper.Wallpapers

/** The preferences of one room's scopes ([roomId]), or the global ones (null). */
@HiltViewModel(assistedFactory = PreferencesViewModel.Factory::class)
class PreferencesViewModel
    @AssistedInject
    constructor(
        @Assisted val roomId: String?,
        private val store: PreferenceStore,
        private val wallpapers: Wallpapers,
        contactsSync: ContactsSync,
        rooms: RoomListRepository,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(roomId: String?): PreferencesViewModel
        }

        val layers: StateFlow<PrefLayers?> =
            store
                .layers(
                    roomId
                ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        /** The Matrix user of the account shown, whose settings these are. */
        val account: StateFlow<String?> =
            rooms
                .ownProfile()
                .map { it?.userId }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        /** How the phone's Contacts stand for the account shown, under its switch. */
        val contactsStatus: StateFlow<ContactsStatus?> = contactsSync.status

        /** The wallpaper that applies here, ready to load; null for none. */
        val wallpaper: StateFlow<String?> =
            store
                .layers(roomId)
                .map { wallpapers.url(it.get(Prefs.wallpaper)) }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        /** A wallpaper is being uploaded or saved. */
        private val _settingWallpaper = MutableStateFlow(false)
        val settingWallpaper: StateFlow<Boolean> = _settingWallpaper.asStateFlow()

        /** Why the last change failed; cleared once shown. */
        private val _error = MutableStateFlow<String?>(null)
        val error: StateFlow<String?> = _error.asStateFlow()

        fun <T> set(
            pref: Pref<T>,
            scope: PrefScope,
            value: T,
        ) = run { store.set(pref, scope, value, roomId) }

        fun clear(
            pref: Pref<*>,
            scope: PrefScope,
        ) = run { store.clear(pref, scope, roomId) }

        /** Sets [picked] as the wallpaper: uploaded for every device, or kept on this one. */
        fun setWallpaper(
            picked: Uri,
            upload: Boolean,
        ) = changeWallpaper { if (upload) wallpapers.upload(picked, roomId) else wallpapers.keepLocal(picked, roomId) }

        /** None in this room, whatever the global one. */
        fun noWallpaper() {
            if (roomId != null) changeWallpaper { wallpapers.none(roomId) }
        }

        fun removeWallpaper() = changeWallpaper { wallpapers.remove(roomId) }

        private fun changeWallpaper(block: suspend () -> Result<Unit>) =
            run {
                _settingWallpaper.value = true
                block().also { _settingWallpaper.value = false }
            }

        fun errorShown() {
            _error.value = null
        }

        private fun run(block: suspend () -> Result<Unit>) {
            viewModelScope.launch { block().onFailure { _error.value = it.message ?: it.javaClass.simpleName } }
        }
    }
