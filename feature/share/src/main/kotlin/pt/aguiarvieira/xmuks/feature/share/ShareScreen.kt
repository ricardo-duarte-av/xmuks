package pt.aguiarvieira.xmuks.feature.share

import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.data.account.AccountSummary
import pt.aguiarvieira.xmuks.core.data.media.ImageSize
import pt.aguiarvieira.xmuks.core.data.media.MediaKind
import pt.aguiarvieira.xmuks.core.data.media.SizeOption
import pt.aguiarvieira.xmuks.core.data.roominfo.SendBlock
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import pt.aguiarvieira.xmuks.core.data.scheduled.Scheduling
import pt.aguiarvieira.xmuks.core.designsystem.component.NetworkBadge
import pt.aguiarvieira.xmuks.core.designsystem.component.RoomAvatar
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenBody
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCard
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCards
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenHeader
import pt.aguiarvieira.xmuks.feature.room.CaptionMentions
import pt.aguiarvieira.xmuks.feature.room.MentionHints
import pt.aguiarvieira.xmuks.feature.room.MentionHintsUi
import pt.aguiarvieira.xmuks.feature.room.RoomPing
import pt.aguiarvieira.xmuks.feature.room.RoomPingChip
import pt.aguiarvieira.xmuks.feature.room.RoomPingUi
import pt.aguiarvieira.xmuks.feature.room.ScheduleSend

/**
 * Something shared to xmuks from another app: pick a room (unless it was shared straight to
 * one), give each file its own caption, send. Text alone goes to the room's composer. A message
 * forwarded whole goes as soon as its room is picked.
 */
@Composable
fun ShareRoute(
    request: ShareRequest,
    onDone: (roomId: String?) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ShareViewModel =
        hiltViewModel<ShareViewModel, ShareViewModel.Factory>(
            key = request.hashCode().toString()
        ) { it.create(request) },
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val rooms by viewModel.rooms.collectAsStateWithLifecycle()
    val room by viewModel.room.collectAsStateWithLifecycle()
    val unreadable by viewModel.unreadable.collectAsStateWithLifecycle()
    val needsPhotos by viewModel.needsPhotos.collectAsStateWithLifecycle()
    val allowPhotos = rememberPhotoAccess(viewModel::retryUnreadable)
    val gallery by viewModel.gallery.collectAsStateWithLifecycle()
    val sizes by viewModel.sizes.collectAsStateWithLifecycle()
    val size by viewModel.size.collectAsStateWithLifecycle()
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    val account by viewModel.account.collectAsStateWithLifecycle()
    val captionMentions by viewModel.captionMentions.collectAsStateWithLifecycle()
    val scheduling by viewModel.scheduling.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val chosen = room?.let { id -> rooms?.firstOrNull { it.roomId == id } }
    // Forwarding a message whole: the tap on a room sends it (once).
    var forwarding by rememberSaveable { mutableStateOf(false) }
    // Sending the files: once, however often Send is tapped while they're prepared.
    var sending by rememberSaveable { mutableStateOf(false) }
    if (request.message != null) {
        RoomPicker(
            rooms,
            { viewModel.query.value = it },
            { roomId ->
                if (!forwarding) {
                    forwarding = true
                    scope.launch {
                        val block = viewModel.blockIn(roomId)
                        if (block != null) {
                            Toast.makeText(context, blockText(context, block), Toast.LENGTH_LONG).show()
                            forwarding = false
                            return@launch
                        }
                        val sent = viewModel.forwardMessage(roomId)
                        if (sent == null) {
                            Toast.makeText(context, R.string.forward_failed, Toast.LENGTH_LONG).show()
                        }
                        onDone(sent)
                    }
                }
            },
            { onDone(null) },
            modifier,
            title = stringResource(R.string.forward_to),
        )
    } else if (room == null) {
        RoomPicker(
            rooms,
            { viewModel.query.value = it },
            { roomId ->
                scope.launch {
                    val block = viewModel.blockIn(roomId)
                    if (block == null) {
                        viewModel.choose(roomId)
                    } else {
                        Toast.makeText(context, blockText(context, block), Toast.LENGTH_LONG).show()
                    }
                }
            },
            { onDone(null) },
            modifier,
            title = stringResource(if (viewModel.forwarding) R.string.forward_to else R.string.share_to),
            accounts = AccountChoice(choices, account, viewModel::chooseAccount),
        )
    } else {
        // Back from the captions goes to the picker, unless the room was given by the share.
        BackHandler { if (request.roomId == null) viewModel.choose(null) else onDone(null) }
        CaptionScreen(
            room = chosen,
            items = items,
            text = viewModel.text,
            unreadable = unreadable,
            gallery = gallery,
            onChangeRoom = { viewModel.choose(null) },
            onRemove = viewModel::remove,
            sizes = Sizes(sizes, size, viewModel::chooseSize).takeIf { sizes.size > 1 },
            sending = sending,
            scheduling = scheduling,
            onSend = { captions, sendAt ->
                if (!sending) {
                    sending = true
                    scope.launch {
                        val sent = viewModel.send(captions, sendAt)
                        // Sent as an account not shown: it's shown, with the room open.
                        val elsewhere = sent?.let(viewModel::elsewhere)
                        if (elsewhere == null) {
                            onDone(sent)
                        } else {
                            onDone(null)
                            context.startActivity(elsewhere)
                        }
                    }
                }
            },
            onBack = { if (request.roomId == null) viewModel.choose(null) else onDone(null) },
            modifier = modifier,
            mentions = captionMentions,
            onAllowPhotos = allowPhotos.takeIf { needsPhotos },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoomPicker(
    rooms: List<RoomSummary>?,
    onQuery: (String) -> Unit,
    onChoose: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.share_to),
    accounts: AccountChoice? = null,
) {
    val search = rememberTextFieldState()
    val query by rememberUpdatedState(onQuery)
    LaunchedEffect(search) { snapshotFlow { search.text.toString() }.collect { query(it) } }
    Scaffold(
        modifier = modifier,
        containerColor = ScreenCards.ground,
        topBar = {
            ScreenHeader {
                Column {
                    TopBar(title, onBack)
                    TextField(
                        state = search,
                        placeholder = { Text(stringResource(R.string.share_search)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        shape = CircleShape,
                        colors = ScreenCards.pillColors,
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    )
                    accounts?.takeIf { it.accounts.isNotEmpty() }?.let { AccountChips(it) }
                }
            }
        },
    ) { padding ->
        ScreenBody(
            Modifier
                .padding(padding)
                .imePadding()
                .navigationBarsPadding()
                .fillMaxSize(),
        ) {
            RoomList(rooms, onChoose)
        }
    }
}

/** The accounts a share could go as, which one it goes as, and choosing another. */
@Immutable
internal data class AccountChoice(
    val accounts: List<AccountSummary>,
    val chosen: String,
    val onChoose: (String) -> Unit,
)

/** One chip per signed-in account, the one shared as selected: its rooms are the ones listed. */
@Composable
private fun AccountChips(choice: AccountChoice) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
    ) {
        choice.accounts.forEach { account ->
            val name = account.profile?.displayName ?: account.login
            FilterChip(
                selected = account.id == choice.chosen,
                onClick = { choice.onChoose(account.id) },
                label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = {
                    RoomAvatar(
                        name,
                        account.profile?.userId ?: account.login,
                        account.profile?.avatarUrl,
                        size = FilterChipDefaults.IconSize,
                    )
                },
            )
        }
    }
}

/** A room's avatar, with its bridged network's logo bottom right: the same person on two networks tells apart. */
@Composable
private fun PickerAvatar(room: RoomSummary) {
    Box {
        RoomAvatar(room.name, room.roomId, room.avatarUrl, size = PICKER_AVATAR)
        room.bridgeProtocol?.let { protocol ->
            NetworkBadge(
                protocol,
                room.bridgeAvatarUrl,
                size = PICKER_AVATAR * BADGE_FRACTION,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = BADGE_OFFSET, y = BADGE_OFFSET),
            )
        }
    }
}

@Composable
private fun RoomList(
    rooms: List<RoomSummary>?,
    onChoose: (String) -> Unit,
) {
    when {
        rooms == null -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }

        rooms.isEmpty() -> {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.share_no_rooms), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        else -> {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                items(rooms, key = { it.roomId }) { room ->
                    ListItem(
                        leadingContent = { PickerAvatar(room) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { onChoose(room.roomId) },
                    ) { Text(room.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(
    title: String,
    onBack: () -> Unit,
) {
    TopAppBar(
        windowInsets = WindowInsets(0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = {
            IconButton(
                onClick = onBack
            ) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) }
        },
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}

/** The chosen room, each file with its own caption (or a gallery's one), and Send. */
@Composable
internal fun CaptionScreen(
    room: RoomSummary?,
    items: List<SharedItem>?,
    text: String?,
    unreadable: List<String>,
    /** The files go as one gallery: one caption for them all, under [ShareViewModel.GALLERY_CAPTION]. */
    gallery: Boolean,
    onChangeRoom: () -> Unit,
    onRemove: (String) -> Unit,
    /** The captions, sent now (null) or scheduled for then (MSC4140, from holding Send). */
    onSend: (Map<String, ShareCaption>, sendAt: Long?) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** A forwarded picture's sizes to choose from; null when there's no choice. */
    sizes: Sizes? = null,
    /** Send was tapped: it shrinks to a spinner and takes no more taps. */
    sending: Boolean = false,
    /** Completing @people, #rooms and :emoji: in the captions, as in the room's composer; null for none. */
    mentions: CaptionMentions? = null,
    /** Asks to read the phone's photos, when that's what an unreadable file needs; null when it isn't. */
    onAllowPhotos: (() -> Unit)? = null,
    /** Whether the account can schedule: holding Send asks when, or says why it can't. */
    scheduling: Scheduling = Scheduling.Unknown,
) {
    // Captions by item; the shared text starts as the first one's.
    val captions = remember { mutableStateMapOf<String, TextFieldState>() }
    items?.forEachIndexed { index, item ->
        if (item.id !in captions) captions[item.id] = TextFieldState(if (index == 0) text.orEmpty() else "")
    }
    val galleryCaption = remember { TextFieldState(text.orEmpty()) }
    // Each box's @room switch, for the room shared to (made as a box shows, or as it's sent).
    val scope = rememberCoroutineScope()
    val pings = remember(mentions) { HashMap<TextFieldState, RoomPing>() }
    val pingOf: (TextFieldState) -> RoomPing? =
        remember(mentions) {
            { field: TextFieldState -> mentions?.ping?.let { start -> pings.getOrPut(field) { start(field, scope) } } }
        }
    val captionOf = { field: TextFieldState ->
        val typed = field.text.toString()
        ShareCaption(typed, pingOf(field)?.take(typed) == true)
    }
    Scaffold(
        modifier = modifier,
        containerColor = ScreenCards.ground,
        topBar = {
            ScreenHeader {
                Column {
                    TopBar(room?.name.orEmpty(), onBack)
                    RoomLine(room, items?.size, onChangeRoom)
                }
            }
        },
        floatingActionButton = {
            if (sendable(items, text)) {
                val send = { sendAt: Long? ->
                    onSend(
                        if (gallery) {
                            mapOf(ShareViewModel.GALLERY_CAPTION to captionOf(galleryCaption))
                        } else {
                            captions.mapValues { captionOf(it.value) }
                        },
                        sendAt,
                    )
                }
                ScheduleSend(onSchedule = { at -> send(at) }, availability = scheduling) { hold ->
                    ExtendedFloatingActionButton(
                        onClick = hold.click { send(null) },
                        icon = {
                            if (sending) {
                                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(painterResource(R.drawable.ic_send), null)
                            }
                        },
                        text = { Text(stringResource(R.string.share_send)) },
                        expanded = !sending,
                        modifier = Modifier.imePadding().then(hold.modifier),
                        interactionSource = hold.interactionSource,
                    )
                }
            }
        },
    ) { padding ->
        when {
            items == null -> {
                Column(
                    Modifier.padding(padding).fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.share_preparing))
                }
            }

            else -> {
                LazyColumn(
                    Modifier
                        .padding(
                            padding
                        ).padding(horizontal = ScreenCards.Gap)
                        .imePadding()
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(ScreenCards.Gap),
                    contentPadding = PaddingValues(bottom = 96.dp),
                ) {
                    unreadableItems(unreadable, onAllowPhotos)
                    if (items.isEmpty() && text != null) {
                        item(
                            key = "text"
                        ) { ScreenCard(Modifier.fillMaxWidth()) { Text(text, Modifier.padding(20.dp)) } }
                    }
                    if (gallery) item(key = "gallery") { GalleryCaptionCard(galleryCaption, mentions, pingOf) }
                    items(items, key = { it.id }) { item ->
                        captions[item.id]?.let {
                            ItemCard(item, it.takeUnless { gallery }, { onRemove(item.id) }, mentions, pingOf)
                        }
                    }
                    if (sizes != null) item(key = "sizes") { SizeCard(sizes) }
                }
            }
        }
    }
}

@Composable
private fun RoomLine(
    room: RoomSummary?,
    count: Int?,
    onChange: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (room != null) RoomAvatar(room.name, room.roomId, room.avatarUrl, size = 28.dp)
        Text(
            count?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.share_count, it, it) }.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onChange) { Text(stringResource(R.string.share_change_room)) }
    }
}

/** Sending as a gallery: what says so, and its one caption. */
@Composable
private fun GalleryCaptionCard(
    caption: TextFieldState,
    mentions: CaptionMentions?,
    pingOf: (TextFieldState) -> RoomPing?,
) {
    ScreenCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.share_as_gallery),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CaptionField(caption, R.string.share_gallery_caption, mentions, pingOf)
        }
    }
}

/** One file: a look at it, its name, its caption (none in a gallery); and taking it out of the share. */
@Composable
private fun ItemCard(
    item: SharedItem,
    caption: TextFieldState?,
    onRemove: () -> Unit,
    mentions: CaptionMentions?,
    pingOf: (TextFieldState) -> RoomPing?,
) {
    ScreenCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Thumbnail(item)
                Text(
                    item.file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onRemove
                ) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.share_remove)) }
            }
            if (caption != null) CaptionField(caption, R.string.share_caption, mentions, pingOf)
        }
    }
}

/**
 * A caption's box, with the composer's suggestions above it while a mention or `:shortcode` is
 * typed: @ the room's members, # our rooms, : emoji (ours first). Picking one puts it in.
 */
@Composable
private fun CaptionField(
    caption: TextFieldState,
    placeholder: Int,
    mentions: CaptionMentions?,
    pingOf: (TextFieldState) -> RoomPing?,
) {
    val scope = rememberCoroutineScope()
    // Once per box and room: a new one would fetch the members again.
    val completing = remember(caption, mentions) { mentions?.start?.invoke(caption, scope) }
    val pinging = remember(caption, pingOf) { pingOf(caption) }
    Column {
        if (completing != null && mentions != null) {
            val people by completing.suggestions.collectAsStateWithLifecycle()
            val emoji by completing.emoji.collectAsStateWithLifecycle()
            MentionHints(
                MentionHintsUi(people, mentions.avatar, completing::pick, emoji, completing::pickEmoji),
                Modifier.padding(bottom = 4.dp),
            )
        }
        if (pinging != null) {
            val ping by pinging.state.collectAsStateWithLifecycle()
            RoomPingChip(RoomPingUi(ping, pinging::toggle), Modifier.padding(bottom = 4.dp))
        }
        OutlinedTextField(
            state = caption,
            placeholder = { Text(stringResource(placeholder)) },
            lineLimits = TextFieldLineLimits.MultiLine(1, CAPTION_LINES),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A picture's sizes, as sending one offers: [chosen] of [options], each with its pixels and weight. */
class Sizes(
    val options: List<SizeOption>,
    val chosen: ImageSize,
    val onChoose: (ImageSize) -> Unit,
)

/** The forwarded picture's sizes: Original (the same file again) or a smaller copy, uploaded. */
@Composable
private fun SizeCard(sizes: Sizes) {
    val context = LocalContext.current
    ScreenCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                sizes.options.forEach { option ->
                    val name = stringResource(sizeName(option.size))
                    val weight = option.bytes?.let { Formatter.formatShortFileSize(context, it) } ?: "…"
                    FilterChip(
                        selected = sizes.chosen == option.size,
                        onClick = { sizes.onChoose(option.size) },
                        label = { Text("$name · ${option.width}×${option.height} · $weight") },
                    )
                }
            }
            val note =
                if (sizes.chosen ==
                    ImageSize.Original
                ) {
                    R.string.size_original_forward
                } else {
                    R.string.size_smaller_forward
                }
            Text(
                stringResource(note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun sizeName(size: ImageSize) =
    when (size) {
        ImageSize.Original -> R.string.size_original
        ImageSize.Large -> R.string.size_large
        ImageSize.Medium -> R.string.size_medium
        ImageSize.Small -> R.string.size_small
    }

@Composable
private fun Thumbnail(item: SharedItem) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(THUMB).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (item.preview != null) {
            AsyncImage(item.preview, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        val icon =
            when (item.file.kind) {
                MediaKind.Video -> R.drawable.ic_play
                MediaKind.Audio -> R.drawable.ic_audio
                MediaKind.File -> R.drawable.ic_file
                MediaKind.Image -> null
            }
        // White over a picture, the card's muted colour on its own.
        val tint = if (item.preview != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
        if (icon != null) Icon(painterResource(icon), null, tint = tint)
    }
}

private val THUMB = 72.dp
private val PICKER_AVATAR = 40.dp
private val BADGE_OFFSET = 2.dp
private const val BADGE_FRACTION = 0.42f
private const val CAPTION_LINES = 5

/** Why a room picked to share to can't take it. */
private fun blockText(
    context: Context,
    block: SendBlock,
): String =
    when (block) {
        is SendBlock.Replaced -> context.getString(R.string.share_room_replaced)
        is SendBlock.NoPermission -> context.getString(R.string.share_no_permission, block.needed, block.mine)
    }
