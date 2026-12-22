package pt.aguiarvieira.xmuks.feature.profile

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.MutableStateFlow
import pt.aguiarvieira.xmuks.core.data.profile.PerMessageProfiles
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.profile.RoomProfile
import pt.aguiarvieira.xmuks.core.data.profile.UserProfile
import pt.aguiarvieira.xmuks.core.data.roominfo.MemberStanding
import pt.aguiarvieira.xmuks.core.data.roominfo.SentEvent
import pt.aguiarvieira.xmuks.core.designsystem.component.RoomAvatar
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCard
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCards
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenHeader
import pt.aguiarvieira.xmuks.core.designsystem.component.ViewerMedia
import pt.aguiarvieira.xmuks.core.designsystem.theme.senderColor
import pt.aguiarvieira.xmuks.core.network.ConnectionState
import pt.aguiarvieira.xmuks.core.richtext.SafeUriHandler

/** What we can change on our own profile; absent on anyone else's. */
@Immutable
class ProfileEdits(
    val setDisplayName: (String) -> Unit,
    val setBio: (String) -> Unit,
    val setStatus: (text: String, emoji: String) -> Unit,
    val setPronouns: (String) -> Unit,
    val setTimezone: (String?) -> Unit,
    val setAvatar: (Uri?) -> Unit,
    val setBanner: (Uri?) -> Unit,
    val personas: PersonaEdits,
    val logout: () -> Unit,
)

/** `mxc://` to loadable URLs: a thumbnail, and the full image for the viewer. */
@Immutable
class ProfileMedia(
    val thumbnail: (String?) -> String?,
    val full: (String?) -> String?,
) {
    fun viewer(
        mxc: String?,
        title: String?,
    ): ViewerMedia? =
        full(mxc)?.let { ViewerMedia(ViewerMedia.Kind.Image, it, previewUrl = thumbnail(mxc), title = title) }
}

@Composable
fun UserInfoRoute(
    userId: String,
    roomId: String?,
    onBack: () -> Unit,
    onOpenMedia: (ViewerMedia) -> Unit,
    modifier: Modifier = Modifier,
    onOpenLink: (uri: String) -> Unit = {},
    onOpenRoom: (roomId: String) -> Unit = {},
    onOpenIgnoredUsers: () -> Unit = {},
    onOpenPreferences: () -> Unit = {},
    onOpenPushRules: () -> Unit = {},
    viewModel: UserInfoViewModel =
        hiltViewModel<UserInfoViewModel, UserInfoViewModel.Factory>(
            key = "$userId@$roomId"
        ) { it.create(userId, roomId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isMe by viewModel.isMe.collectAsStateWithLifecycle()
    val personas by viewModel.perMessageProfiles.collectAsStateWithLifecycle()
    val connection by viewModel.connection.collectAsStateWithLifecycle()
    val busy by viewModel.tasks.busy.collectAsStateWithLifecycle()
    val error by viewModel.tasks.error.collectAsStateWithLifecycle()
    val ignored by viewModel.ignored.collectAsStateWithLifecycle()
    val mutualRooms by viewModel.mutualRooms.collectAsStateWithLifecycle()
    val directRoom by viewModel.directRoom.collectAsStateWithLifecycle()
    val roomProfile by viewModel.roomProfile.collectAsStateWithLifecycle()
    val phoneContact by viewModel.phoneContact.state.collectAsStateWithLifecycle()
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()
    val note by viewModel.note.collectAsStateWithLifecycle()
    val me by viewModel.me.collectAsStateWithLifecycle()
    val actions = viewModel.moderation
    val standing by (actions?.standing ?: NO_STANDING).collectAsStateWithLifecycle()
    val recent by (actions?.recent ?: NO_RECENT).collectAsStateWithLifecycle()
    val openRoom by rememberUpdatedState(onOpenRoom)
    LaunchedEffect(viewModel) { viewModel.openRoom.collect { openRoom(it) } }
    val media = remember(viewModel) { ProfileMedia(viewModel.media::avatar, viewModel.media::full) }
    val edits =
        remember(viewModel) {
            ProfileEdits(
                setDisplayName = viewModel::setDisplayName,
                setBio = viewModel::setBio,
                setStatus = viewModel::setStatus,
                setPronouns = viewModel::setPronouns,
                setTimezone = viewModel::setTimezone,
                setAvatar = viewModel::setAvatar,
                setBanner = viewModel::setBanner,
                personas = PersonaEdits.of(viewModel.personas),
                logout = viewModel::logout,
            )
        }
    val moderation =
        actions?.takeUnless { isMe }?.let {
            val name = roomProfile?.displayName ?: (state as? ProfileState.Loaded)?.profile?.displayName
            roomModeration(it, standing, me, userId, overrides.name(userId, name) ?: userId, recent)
        }
    val context = LocalContext.current
    val uriHandler = remember(context, onOpenLink) { SafeUriHandler(context, onOpenLink) }
    CompositionLocalProvider(LocalUriHandler provides uriHandler) {
        UserInfoScreen(
            userId = userId,
            state = state,
            media = media,
            busy = busy,
            error = error,
            onErrorShow = viewModel.tasks::errorShown,
            onRetry = viewModel::refresh,
            onBack = onBack,
            onOpenMedia = onOpenMedia,
            modifier = modifier,
            roomProfile = roomProfile,
            own =
                if (isMe) {
                    OwnProfile(
                        edits,
                        personas,
                        viewModel.account,
                        connection,
                        onOpenIgnoredUsers,
                        onOpenPreferences,
                        onOpenPushRules,
                    )
                } else {
                    null
                },
            other =
                if (isMe) {
                    null
                } else {
                    OtherProfile(
                        hasDirectRoom = directRoom != null,
                        ignored = ignored,
                        mutualRooms = mutualRooms,
                        onMessage = viewModel::message,
                        onSetIgnored = viewModel::setIgnored,
                        onOpenRoom = onOpenRoom,
                        phoneContact = phoneContact,
                        onLinkPhoneContact = viewModel.phoneContact::link,
                        personal =
                            PersonalProfile(
                                overrides,
                                note,
                                viewModel.personal::setNickname,
                                viewModel.personal::setPicture,
                                viewModel.personal::setNote,
                            ),
                    )
                },
            moderation = moderation,
        )
    }
}

/** Moderating them, once we know where they stand and who we are. */
private fun roomModeration(
    actions: MemberModerationActions,
    standing: MemberStanding?,
    me: String?,
    userId: String,
    name: String,
    recent: List<SentEvent>?,
): RoomModeration? {
    if (standing == null || me == null) return null
    return RoomModeration(
        standing = standing,
        me = me,
        userId = userId,
        name = name,
        recent = recent,
        onSetLevel = actions::setLevel,
        onMembership = actions::setMembership,
        onBan = actions::ban,
        onFindRecent = actions::findRecent,
        onDeleteRecent = actions::deleteRecent,
    )
}

/** Only on our own profile: the edits, our per-message profiles and the account. */
@Immutable
class OwnProfile(
    val edits: ProfileEdits,
    val personas: PerMessageProfiles,
    val account: String,
    val connection: ConnectionState,
    val onOpenIgnoredUsers: () -> Unit = {},
    val onOpenPreferences: () -> Unit = {},
    val onOpenPushRules: () -> Unit = {},
)

/**
 * Anyone's profile: banner, avatar, name, status, pronouns, local time and biography. On our own,
 * every one of them can be changed, and our per-message profiles and the account (log out) are here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserInfoScreen(
    userId: String,
    state: ProfileState,
    media: ProfileMedia,
    busy: Boolean,
    error: String?,
    onErrorShow: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onOpenMedia: (ViewerMedia) -> Unit,
    modifier: Modifier = Modifier,
    /** Their profile in the room this was opened from, if any. */
    roomProfile: RoomProfile? = null,
    own: OwnProfile? = null,
    other: OtherProfile? = null,
    /** Opened from a room, on someone else: moderating them there. */
    moderation: RoomModeration? = null,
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
                Column {
                    TopAppBar(
                        windowInsets = WindowInsets(0),
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                            }
                        },
                        title = {
                            val name =
                                roomProfile?.displayName ?: (state as? ProfileState.Loaded)?.profile?.displayName
                            val shown = (other?.personal?.overrides ?: ProfileOverrides.NONE).name(userId, name)
                            Text(shown ?: userId, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                    )
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
                }
            }
        },
    ) { padding ->
        when (state) {
            ProfileState.Loading -> {
                Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            is ProfileState.Failed -> {
                Column(
                    Modifier.padding(padding).fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.profile_load_failed, state.message))
                    Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
            }

            is ProfileState.Loaded -> {
                ProfileCards(state.profile, roomProfile, media, own, other, moderation, onOpenMedia, padding)
            }
        }
    }
}

@Composable
private fun ProfileCards(
    profile: UserProfile,
    roomProfile: RoomProfile?,
    media: ProfileMedia,
    own: OwnProfile?,
    other: OtherProfile?,
    moderation: RoomModeration?,
    onOpenMedia: (ViewerMedia) -> Unit,
    padding: PaddingValues,
) {
    val cardModifier = Modifier.fillMaxWidth()
    LazyColumn(
        modifier = Modifier.padding(padding).padding(horizontal = ScreenCards.Gap).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(ScreenCards.Gap),
        contentPadding = PaddingValues(bottom = ScreenCards.Gap),
    ) {
        item(key = "hero") {
            HeroCard(
                profile,
                roomProfile.differingFrom(profile),
                media,
                own?.edits,
                onOpenMedia,
                cardModifier,
                other?.personal?.overrides ?: ProfileOverrides.NONE,
            )
        }
        if (other != null) item(key = "contact") { ContactCard(other, cardModifier) }
        if (other != null) {
            item(key = "personal") {
                PersonalCard(profile.userId, other.personal, media, onOpenMedia, cardModifier)
            }
        }
        item(key = "details") { DetailsCard(profile, own?.edits, cardModifier) }
        item(key = "about") { AboutCard(profile, media, own?.edits, onOpenMedia, cardModifier) }
        other?.mutualRooms?.let { rooms ->
            item(key = "mutual") { MutualRoomsCard(rooms, other.onOpenRoom, cardModifier) }
        }
        if (moderation != null) item(key = "moderation") { ModerationCard(moderation, cardModifier) }
        if (own != null) {
            item(key = "personas") { PersonasCard(own.personas, media, own.edits.personas, cardModifier) }
            item(key = "links") {
                OwnLinksCard(
                    own.onOpenPreferences,
                    own.onOpenIgnoredUsers,
                    cardModifier,
                    own.onOpenPushRules
                )
            }
            item(key = "account") { AccountCard(own.account, own.connection, own.edits.logout, cardModifier) }
        }
    }
}

/** Banner, avatar over its lower edge, name and Matrix ID (tap to copy). */
@Composable
private fun HeroCard(
    profile: UserProfile,
    /** Their profile in the room this was opened from, when it differs: shown first, the global one under it. */
    inRoom: RoomProfile?,
    media: ProfileMedia,
    edits: ProfileEdits?,
    onOpenMedia: (ViewerMedia) -> Unit,
    modifier: Modifier = Modifier,
    /** The name and avatar we gave them: shown first, with their own under it. */
    overrides: ProfileOverrides = ProfileOverrides.NONE,
) {
    val globalName = profile.displayName ?: profile.userId
    val ownName = inRoom?.displayName ?: globalName
    val ownAvatar = if (inRoom != null) inRoom.avatarMxc else profile.avatarMxc
    val name = overrides.name(profile.userId, ownName) ?: profile.userId
    val avatarMxc = overrides.avatar(profile.userId, ownAvatar)
    var editingName by rememberSaveable { mutableStateOf(false) }
    ScreenCard(modifier) {
        Column {
            Box(Modifier.fillMaxWidth().height(BANNER_HEIGHT + AVATAR_SIZE / 2)) {
                ImageSlot(
                    mxc = profile.bannerMxc,
                    title = stringResource(R.string.banner),
                    viewer = { media.viewer(profile.bannerMxc, name) },
                    onOpenMedia = onOpenMedia,
                    onChange = edits?.setBanner,
                    modifier = Modifier.fillMaxWidth().height(BANNER_HEIGHT),
                ) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(topStart = ScreenCards.Radius, topEnd = ScreenCards.Radius))
                            .background(senderColor(profile.userId).copy(alpha = BANNER_TINT)),
                    ) {
                        profile.bannerMxc?.let {
                            AsyncImage(media.full(it), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    }
                }
                ImageSlot(
                    mxc = avatarMxc,
                    title = stringResource(R.string.avatar),
                    viewer = { media.viewer(avatarMxc, name) },
                    onOpenMedia = onOpenMedia,
                    // The room's is changed in the room; here, the global one is.
                    onChange = edits?.setAvatar?.takeIf { inRoom == null },
                    modifier =
                        Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 20.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(4.dp),
                ) {
                    RoomAvatar(
                        name,
                        profile.userId,
                        media.thumbnail(avatarMxc),
                        size = AVATAR_SIZE,
                        // Animated avatars only move in the original; the thumbnail shows until it's here.
                        fullUrl = media.full(avatarMxc),
                    )
                }
            }
            NameBlock(profile, name, onEditName = edits?.takeIf { inRoom == null }?.let { { editingName = true } })
            if (name != ownName || avatarMxc != ownAvatar) {
                Box(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp)) {
                    ProfileLine(R.string.personal_own_profile, ownName, profile.userId, ownAvatar, media)
                }
            }
            if (inRoom != null) GlobalProfileLine(inRoom.roomName, globalName, profile, media)
        }
    }
    if (editingName && edits != null) {
        TextDialog(
            title = stringResource(R.string.display_name),
            initial = profile.displayName.orEmpty(),
            singleLine = true,
            onSave = edits.setDisplayName,
            onDismiss = { editingName = false },
        )
    }
}

@Composable
private fun NameBlock(
    profile: UserProfile,
    name: String,
    onEditName: (() -> Unit)?,
) {
    @Suppress("DEPRECATION") // The suspend Clipboard API needs ClipEntry plumbing for plain text.
    val clipboard = LocalClipboardManager.current
    Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                name,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (onEditName != null) {
                IconButton(onClick = onEditName) {
                    Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.edit))
                }
            }
        }
        Text(
            profile.userId,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
                Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                    clipboard.setText(AnnotatedString(profile.userId))
                },
        )
    }
}

private val NO_STANDING = MutableStateFlow<MemberStanding?>(null)
private val NO_RECENT = MutableStateFlow<List<SentEvent>?>(null)
private val BANNER_HEIGHT = 140.dp
private val AVATAR_SIZE = 120.dp
private const val BANNER_TINT = 0.35f
