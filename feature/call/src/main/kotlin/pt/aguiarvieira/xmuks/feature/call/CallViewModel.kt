package pt.aguiarvieira.xmuks.feature.call

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.call.CallManager
import pt.aguiarvieira.xmuks.core.call.CallParticipant
import pt.aguiarvieira.xmuks.core.call.CallPhase
import pt.aguiarvieira.xmuks.core.call.CallReaction
import pt.aguiarvieira.xmuks.core.call.CallSession
import pt.aguiarvieira.xmuks.core.call.system.AudioRoute
import pt.aguiarvieira.xmuks.core.call.system.CallAudio
import pt.aguiarvieira.xmuks.core.call.system.TelecomCall
import pt.aguiarvieira.xmuks.core.data.calls.RoomCall
import pt.aguiarvieira.xmuks.core.data.calls.RoomCalls
import pt.aguiarvieira.xmuks.core.data.media.MediaUrls
import pt.aguiarvieira.xmuks.core.data.profile.PersonalProfiles
import pt.aguiarvieira.xmuks.core.data.profile.RoomProfiles
import pt.aguiarvieira.xmuks.core.data.rooms.RoomListRepository

/** A participant as the call screen draws them. */
@Immutable
data class CallTile(
    val participant: CallParticipant,
    val name: String,
    val avatarUrl: String?,
)

@Immutable
data class CallUi(
    val roomName: String = "",
    val roomAvatarUrl: String? = null,
    val isDirect: Boolean = false,
    /** Null until this room's call is the active one. */
    val phase: CallPhase? = null,
    val tiles: List<CallTile> = emptyList(),
    val microphoneOn: Boolean = true,
    val cameraOn: Boolean = false,
    val connectedAt: Long? = null,
    /** Where audio can go (empty when the system isn't routing this call). */
    val routes: List<AudioRoute> = emptyList(),
    val route: AudioRoute? = null,
) {
    val local: CallTile? get() = tiles.firstOrNull { it.participant.isLocal }

    /** Our hand is up. */
    val handRaised: Boolean get() = local?.participant?.handRaisedAt != null
    val remote: List<CallTile> get() = tiles.filterNot { it.participant.isLocal }

    /** Anyone's camera is on: the video layouts take over from the avatar ones. */
    val anyVideo: Boolean get() = tiles.any { it.participant.video != null }
}

/** What the lobby will join with: chosen here, applied when joining. */
@Immutable
data class LobbyChoice(
    val microphoneOn: Boolean = true,
    val cameraOn: Boolean = false,
    /** Null: wherever the system starts call audio. */
    val route: AudioRoute? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = CallViewModel.Factory::class)
class CallViewModel
    @AssistedInject
    constructor(
        @Assisted val roomId: String,
        private val manager: CallManager,
        private val audio: CallAudio,
        private val telecom: TelecomCall,
        private val roomCalls: RoomCalls,
        private val profiles: RoomProfiles,
        private val media: MediaUrls,
        rooms: RoomListRepository,
        personal: PersonalProfiles,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(roomId: String): CallViewModel
        }

        /** Everyone's own name and avatar (`mxc://`) in the room, once asked for. */
        private val names = MutableStateFlow<Map<String, Pair<String?, String?>>>(emptyMap())

        private val session =
            manager.active
                .stateIn(viewModelScope, SharingStarted.Eagerly, manager.active.value)

        val ui: StateFlow<CallUi> =
            combine(
                rooms.room(roomId),
                session.flatMapLatest { s -> s?.takeIf { it.room.roomId == roomId }?.let(::sessionUi) ?: flowOf(null) },
                combine(names, personal.overrides, ::Pair),
                combine(audio.routes, audio.current) { routes, current -> routes to current },
            ) { room, live, (known, overrides), (routes, current) ->
                val base =
                    CallUi(
                        roomName = room?.name.orEmpty(),
                        roomAvatarUrl = room?.avatarUrl,
                        isDirect = room?.isDirect == true,
                    )
                if (live == null) {
                    base
                } else {
                    base.copy(
                        phase = live.phase,
                        tiles =
                            live.participants
                                .map { p ->
                                    val (name, avatar) = known[p.userId] ?: (null to null)
                                    CallTile(
                                        p,
                                        overrides.name(p.userId, name) ?: p.userId,
                                        media.avatar(overrides.avatar(p.userId, avatar)),
                                    )
                                }
                                // Raised hands first, longest-waiting first; everyone else as they joined.
                                .sortedBy { it.participant.handRaisedAt ?: Long.MAX_VALUE },
                        microphoneOn = live.microphoneOn,
                        cameraOn = live.cameraOn,
                        connectedAt = live.connectedAt,
                        routes = routes,
                        route = current,
                    )
                }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), CallUi())

        private data class Live(
            val phase: CallPhase,
            val participants: List<CallParticipant>,
            val microphoneOn: Boolean,
            val cameraOn: Boolean,
            val connectedAt: Long?,
        )

        private fun sessionUi(s: CallSession) =
            combine(
                s.phase,
                s.participants.onEach(::resolveNames),
                s.microphoneOn,
                s.cameraOn
            ) { phase, people, mic, cam ->
                Live(phase, people, mic, cam, s.connectedAt)
            }

        private fun resolveNames(people: List<CallParticipant>) {
            val missing = people.map { it.userId }.distinct().filterNot { it in names.value }
            if (missing.isEmpty()) return
            names.value = names.value + missing.associateWith { null to null }
            viewModelScope.launch {
                missing.forEach { userId ->
                    val profile = profiles.of(roomId, userId) ?: return@forEach
                    names.value = names.value + (userId to (profile.displayName to profile.avatarMxc))
                }
            }
        }

        /** Joins this room's call unless we're already in it; audio starts on [route] (null: the system's pick). */
        fun join(
            video: Boolean,
            answer: Boolean = false,
            microphone: Boolean = true,
            route: AudioRoute? = null,
        ) {
            audio.startingRoute = route
            manager.join(roomId, video, answer = answer, microphone = microphone)
        }

        /** The room's call as the lobby shows it: going on, and we're not in it from here. */
        val ongoing: StateFlow<RoomCall?> =
            roomCalls.of(roomId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), null)

        /** Someone's in this room's call already (so joining is a choice to make, not a call to start). */
        suspend fun callGoingOn(): Boolean = roomCalls.of(roomId).first()?.joinedHere == false

        /** Where audio could start, before joining (empty: the system routes it, no choice). */
        val startingRoutes: StateFlow<List<AudioRoute>> =
            telecom.startingRoutes().stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

        fun setMicrophone(on: Boolean) = session.value?.setMicrophone(on)

        fun setCamera(on: Boolean) = session.value?.setCamera(on)

        fun flipCamera() = session.value?.flipCamera()

        fun hangUp() = manager.hangUp()

        fun selectRoute(route: AudioRoute) = audio.select(route)

        fun raiseHand(up: Boolean) = session.value?.raiseHand(up)

        fun react(reaction: CallReaction) = session.value?.react(reaction)

        private companion object {
            const val STOP_MS = 5_000L
        }
    }
