package pt.aguiarvieira.xmuks.feature.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pt.aguiarvieira.xmuks.core.data.account.AccountGraph
import pt.aguiarvieira.xmuks.core.data.account.AccountSummary
import pt.aguiarvieira.xmuks.core.data.account.Accounts
import pt.aguiarvieira.xmuks.core.data.emoji.ImagePack
import pt.aguiarvieira.xmuks.core.data.emoji.PackImage
import pt.aguiarvieira.xmuks.core.data.media.ImageSize
import pt.aguiarvieira.xmuks.core.data.media.MediaKind
import pt.aguiarvieira.xmuks.core.data.media.MediaPreparer
import pt.aguiarvieira.xmuks.core.data.media.MediaShares
import pt.aguiarvieira.xmuks.core.data.media.PickedFile
import pt.aguiarvieira.xmuks.core.data.media.SizeOption
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.roominfo.SendBlock
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import pt.aguiarvieira.xmuks.core.data.scheduled.Scheduling
import pt.aguiarvieira.xmuks.core.data.timeline.MediaForwarder
import pt.aguiarvieira.xmuks.core.data.timeline.RoomSession
import pt.aguiarvieira.xmuks.core.designsystem.component.ViewerMedia
import pt.aguiarvieira.xmuks.feature.room.CaptionMentions
import pt.aguiarvieira.xmuks.feature.room.ComposerMentions
import pt.aguiarvieira.xmuks.feature.room.RoomPing
import pt.aguiarvieira.xmuks.feature.room.expandShortcodes
import java.io.File
import java.util.UUID

/** One shared file, ready to send: what it is, and what to show of it. */
data class SharedItem(
    val id: String,
    val file: PickedFile,
    /** An image to show for it (the image itself, a video's frame); null for other files. */
    val preview: Uri?,
)

/**
 * What a share brought: files (as content URIs), text, and a room when shared straight to one —
 * or a message's media to [forward] with a caption of its own (at its size, the same file again:
 * nothing copied or uploaded), or a whole [message] to forward as it is.
 */
data class ShareRequest(
    val uris: List<String>,
    val text: String?,
    val roomId: String?,
    val forward: ViewerMedia? = null,
    val message: ForwardedMessage? = null,
)

/** A message to forward whole: where it is. */
data class ForwardedMessage(
    val roomId: String,
    val eventId: String,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = ShareViewModel.Factory::class)
class ShareViewModel
    @AssistedInject
    constructor(
        @Assisted private val request: ShareRequest,
        @ApplicationContext private val context: Context,
        private val accounts: Accounts,
        private val preparer: MediaPreparer,
        private val forwarder: MediaForwarder,
        private val shares: MediaShares,
    ) : ViewModel() {
        @AssistedFactory
        interface Factory {
            fun create(request: ShareRequest): ShareViewModel
        }

        /** The files, once copied in (null while that happens). */
        private val _items = MutableStateFlow<List<SharedItem>?>(null)
        val items: StateFlow<List<SharedItem>?> = _items.asStateFlow()

        /** What couldn't be read. */
        private val failed = MutableStateFlow<List<Unreadable>>(emptyList())

        /** Names of what couldn't be read. */
        val unreadable: StateFlow<List<String>> =
            failed
                .map { list -> list.map { it.name } }
                .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

        /**
         * Some of that is in the phone's photos: being allowed to read those would do. A room
         * suggested on Pixel's screenshot preview is shared to without leave to read the screenshot.
         */
        val needsPhotos: StateFlow<Boolean> =
            failed
                .map { list -> list.any { it.inPhotos } }
                .stateIn(viewModelScope, SharingStarted.Eagerly, false)

        val query = MutableStateFlow("")

        /**
         * The rooms' order when the share opened (most recently active first): kept while the list
         * is up, so a room moving under a finger never gets the tap meant for another.
         */
        private var order: Map<String, Int>? = null

        /** The account it's shared as: the one shown, unless another is chosen. */
        private val _account = MutableStateFlow(accounts.current().id)
        val account: StateFlow<String> = _account.asStateFlow()

        private val graph get() = accounts.graph(_account.value)

        /** Whether the [account] can schedule messages (MSC4140): holding Send asks when. */
        val scheduling: StateFlow<Scheduling> =
            _account
                .flatMapLatest { id ->
                    val scheduled = accounts.graph(id).scheduledMessages
                    // Asked once per account: a gomuks without the commands says so up front.
                    if (scheduled.availability.value ==
                        Scheduling.Unknown
                    ) {
                        viewModelScope.launch { scheduled.refresh() }
                    }
                    scheduled.availability
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Scheduling.Unknown)

        /** Forwarding a message or its media, not sharing files from another app. */
        val forwarding: Boolean = request.forward != null || request.message != null

        /**
         * The accounts it could go as: a share from another app, with more than one signed in.
         * Forwarding stays in the account it's forwarded from, as does a share to a given room.
         */
        val choices: StateFlow<List<AccountSummary>> =
            accounts
                .summaries()
                .map { all -> if (forwarding || request.roomId != null || all.size < 2) emptyList() else all }
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

        /** Every room (DMs too) of the [account], in [order], narrowed by [query]. */
        val rooms: StateFlow<List<RoomSummary>?> =
            combine(_account.flatMapLatest { accounts.graph(it).roomListRepository.chats() }, query) { all, q ->
                val fixed = order ?: all.withIndex().associate { (i, room) -> room.roomId to i }.also { order = it }
                val stable = all.sortedBy { fixed[it.roomId] ?: Int.MAX_VALUE }
                val needle = q.trim()
                if (needle.isEmpty()) stable else stable.filter { it.name.contains(needle, ignoreCase = true) }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

        /** The room to send to; chosen, or given by a direct share. */
        private val _room = MutableStateFlow(request.roomId)
        val room: StateFlow<String?> = _room.asStateFlow()

        /** The account and room shared to, together: what the captions' completion is for. */
        private val target = combine(_account, _room, ::Pair)

        /** The room shared to, opened as the account sharing; its state (emoji, power levels) loads as it's chosen. */
        private val sharedTo: StateFlow<SharedTo?> =
            target
                .map { (account, roomId) ->
                    roomId?.let { id ->
                        val graph = accounts.graph(account)
                        val session = graph.roomSessions.open(id)
                        viewModelScope.launch { session.loadState() }
                        SharedTo(graph, id, session)
                    }
                }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

        /**
         * The emoji packs usable in the chosen room (ours, the room's, subscribed ones): offered as
         * `:shortcode`s are typed in a caption, and expanded when it's sent, as in the room.
         */
        private val packs: StateFlow<List<ImagePack>> =
            sharedTo
                .flatMapLatest { shared -> shared?.session?.emoji?.packs ?: flowOf(emptyList()) }
                .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

        private val customEmoji: StateFlow<List<PackImage>> =
            packs
                .map { list -> list.flatMap { it.emojis } }
                .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

        /** Completing @people, #rooms and :emoji: in the captions, as the room's composer does; null with no room. */
        val captionMentions: StateFlow<CaptionMentions?> =
            sharedTo
                .map { shared ->
                    shared?.let { (graph, id, session) ->
                        val tone =
                            graph.preferences
                                .value(
                                    Prefs.skinTone
                                ).stateIn(viewModelScope, SharingStarted.Eagerly, null)
                        val smileys =
                            graph.preferences
                                .value(Prefs.replaceSmileys)
                                .stateIn(viewModelScope, SharingStarted.Eagerly, false)
                        CaptionMentions(
                            {
                                field,
                                scope,
                                ->
                                ComposerMentions(scope, field, id, graph.mentionTargets, customEmoji, tone, smileys)
                            },
                            graph.mediaUrls::avatar,
                            { field, scope -> RoomPing(scope, field, session.roomMention) },
                        )
                    }
                }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

        /** Several files go as one gallery (xmuks' setting), with one caption: [GALLERY_CAPTION]. */
        val gallery: StateFlow<Boolean> =
            combine(
                _account.flatMapLatest { accounts.graph(it).preferences.value(Prefs.sendGallery) },
                _items
            ) { on, list ->
                on && (list?.size ?: 0) > 1
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

        /** The text that came with the share: the first file's caption, or the message itself. */
        val text: String? = request.text?.takeIf { it.isNotBlank() }

        /** A forwarded picture's sizes: Original, then the smaller ones (once its copy is here). */
        private val _sizes = MutableStateFlow<List<SizeOption>>(emptyList())
        val sizes: StateFlow<List<SizeOption>> = _sizes.asStateFlow()

        /** Original goes again as it is; a smaller size is made from a copy, and uploaded. */
        private val _size = MutableStateFlow(ImageSize.Original)
        val size: StateFlow<ImageSize> = _size.asStateFlow()

        /** The forwarded picture's copy here, and the smaller versions made of it. */
        private var downloaded: PickedFile? = null
        private val resized = HashMap<ImageSize, File>()

        init {
            val forward = request.forward
            if (request.message != null) {
                _items.value = emptyList()
            } else if (forward != null) {
                val item = forwarded(forward)
                _items.value = listOf(item)
                if (preparer.resizable(item.file)) offerSizes(forward, item.file)
            } else {
                viewModelScope.launch { _items.value = copyIn(request.uris.map(Uri::parse)) }
            }
        }

        /** Reads again what couldn't be (we may read the phone's photos now). */
        fun retryUnreadable() {
            val again = failed.value.map { it.uri }
            failed.value = emptyList()
            viewModelScope.launch {
                val read = copyIn(again)
                _items.update { it.orEmpty() + read }
            }
        }

        fun choose(roomId: String?) {
            _room.value = roomId
        }

        /** Shares as [id] instead: its rooms to choose from (in their own order). */
        fun chooseAccount(id: String) {
            if (id == _account.value) return
            order = null
            _room.value = null
            _account.value = id
        }

        /**
         * Opening [roomId] as the account shared as, when that isn't the one shown (it's shown
         * first); null when it is, and the room opens here.
         */
        fun elsewhere(roomId: String): Intent? = graph.takeIf { it.id != accounts.active.value }?.roomIntent(roomId)

        fun chooseSize(size: ImageSize) {
            _size.value = size
        }

        /**
         * Sizes for a forwarded picture, as sending one offers: a copy is downloaded, then each
         * smaller size made, largest first, so the choice shows what each weighs.
         */
        private fun offerSizes(
            media: ViewerMedia,
            file: PickedFile,
        ) {
            viewModelScope.launch {
                val local = runCatching { shares.file(media.url, safeName(file.name)) }.getOrNull() ?: return@launch
                val picked = file.copy(uri = Uri.fromFile(local), size = local.length())
                downloaded = picked
                val (w, h) = preparer.dimensions(picked) ?: return@launch
                val longest = maxOf(w, h)
                val smaller = ImageSize.entries.filter { (it.maxSide ?: Int.MAX_VALUE) < longest }
                _sizes.value =
                    listOf(SizeOption(ImageSize.Original, w, h, picked.size)) +
                    smaller.map { size ->
                        val scale = (size.maxSide ?: longest).toFloat() / longest
                        SizeOption(size, (w * scale).toInt(), (h * scale).toInt(), null)
                    }
                smaller.forEach { size ->
                    val out = runCatching { preparer.resized(picked, size) }.getOrNull() ?: return@forEach
                    resized[size] = out
                    _sizes.update { list -> list.map { if (it.size == size) it.copy(bytes = out.length()) else it } }
                }
            }
        }

        /**
         * What keeps us (as the account sharing) from posting in [roomId], if anything: its
         * state is loaded to see. The room list stays whole; picking such a room says why.
         */
        suspend fun blockIn(roomId: String): SendBlock? {
            val session = graph.roomSessions.open(roomId)
            session.loadState()
            return session.sendBlock.first()
        }

        /** Forwards the whole message to [roomId]; the room, to open, or null when it couldn't be had. */
        suspend fun forwardMessage(roomId: String): String? {
            val message = request.message ?: return null
            return roomId.takeIf { forwarder.forwardMessage(message.roomId, message.eventId, roomId) }
        }

        fun remove(id: String) = _items.update { list -> list?.filterNot { it.id == id } }

        /**
         * Sends every file with its caption (in order, each its own message) or, as a [gallery],
         * all in one message with its one caption; with no files, puts the text in the room's
         * composer. With [sendAt], it's all scheduled for then (MSC4140), text included. The result
         * is the room, to open.
         */
        suspend fun send(
            captions: Map<String, ShareCaption>,
            sendAt: Long? = null,
        ): String? {
            val roomId = _room.value ?: return null
            val sender = graph.mediaSender
            request.forward?.let { return sendForwarded(it, roomId, captions, sendAt) }
            val files = _items.value.orEmpty()
            val encrypted = rooms.value?.firstOrNull { it.roomId == roomId }?.encrypted == true
            when {
                files.isEmpty() -> {
                    // Text alone: into the room's composer, or (scheduled) straight to the outbox.
                    val shared = text
                    if (shared != null && sendAt != null) {
                        graph.roomSessions
                            .open(roomId)
                            .writer
                            .send(shared, sendAt = sendAt)
                    } else if (shared != null) {
                        graph.drafts.save(roomId, shared)
                    }
                }

                gallery.value -> {
                    val prepared = files.mapNotNull { runCatching { preparer.prepare(it.file) }.getOrNull() }
                    val caption = captions[GALLERY_CAPTION]
                    sender.sendGallery(
                        roomId,
                        prepared,
                        captionOf(caption),
                        null,
                        encrypted,
                        mentionRoom = caption?.mentionRoom == true,
                        sendAt = sendAt,
                    )
                }

                else -> {
                    files.forEach { item ->
                        runCatching { preparer.prepare(item.file) }.onSuccess { prepared ->
                            val caption = captions[item.id]
                            sender.send(
                                roomId,
                                prepared,
                                captionOf(caption),
                                null,
                                encrypted,
                                mentionRoom = caption?.mentionRoom == true,
                                sendAt = sendAt,
                            )
                        }
                    }
                }
            }
            return roomId
        }

        /** A forwarded file, with its own caption: the same upload, or (at a smaller size) a new one. */
        private suspend fun sendForwarded(
            forward: ViewerMedia,
            roomId: String,
            captions: Map<String, ShareCaption>,
            sendAt: Long?,
        ): String? {
            val sender = graph.mediaSender
            val from = forward.roomId ?: return null
            val event = forward.eventId ?: return null
            val caption = captionOf(captions[FORWARDED])
            val ping = captions[FORWARDED]?.mentionRoom == true
            val size = _size.value
            val local = downloaded
            if (size == ImageSize.Original || local == null) {
                return roomId.takeIf {
                    forwarder.forward(
                        from,
                        event,
                        forward.index,
                        roomId,
                        caption,
                        ping,
                        sendAt
                    )
                }
            }
            val encrypted = rooms.value?.firstOrNull { it.roomId == roomId }?.encrypted == true
            return runCatching { preparer.prepare(local, resized[size] ?: preparer.resized(local, size)) }
                .getOrNull()
                ?.let { prepared ->
                    sender.send(roomId, prepared, caption, null, encrypted, mentionRoom = ping, sendAt = sendAt)
                    roomId
                }
        }

        /** A caption as it's sent: trimmed, our custom emoji's `:shortcode:`s expanded. */
        private fun captionOf(typed: ShareCaption?): String =
            expandShortcodes(typed?.text.orEmpty().trim(), packs.value)

        /**
         * Copies each shared file into our cache first: the sending app's permission to read it can
         * end (with its task) before the upload does. Names, types and sizes come from the original.
         */
        private suspend fun copyIn(uris: List<Uri>): List<SharedItem> =
            withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, SHARED).apply { mkdirs() }
                dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > KEEP_MS }?.forEach {
                    it
                        .deleteRecursively()
                }
                uris.mapNotNull { uri ->
                    val id = UUID.randomUUID().toString()
                    val picked =
                        runCatching { preparer.inspect(uri) }
                            .onFailure { Log.w(TAG, "Couldn't look at $uri", it) }
                            .getOrNull()
                    val copy =
                        picked?.let {
                            runCatching {
                                val target = File(File(dir, id).apply { mkdirs() }, safeName(it.name))
                                context.contentResolver.openInputStream(uri)?.use { input ->
                                    target.outputStream().use { input.copyTo(it) }
                                } ?: error("No stream")
                                target
                            }.onFailure { e -> Log.w(TAG, "Couldn't copy $uri", e) }.getOrNull()
                        }
                    if (picked == null || copy == null) {
                        failed.update { it + Unreadable(uri, picked?.name ?: uri.lastPathSegment ?: "?") }
                        return@mapNotNull null
                    }
                    val file = picked.copy(uri = Uri.fromFile(copy), size = copy.length())
                    val preview =
                        when (file.kind) {
                            MediaKind.Image -> file.uri
                            MediaKind.Video -> preparer.videoPreview(file)?.let(Uri::fromFile)
                            else -> null
                        }
                    SharedItem(id, file, preview)
                }
            }

        /** The forwarded media as the caption screen shows a file: its picture, name and kind. */
        private fun forwarded(media: ViewerMedia): SharedItem {
            val kind =
                when (media.kind) {
                    ViewerMedia.Kind.Image -> MediaKind.Image
                    ViewerMedia.Kind.Video -> MediaKind.Video
                    ViewerMedia.Kind.Audio -> MediaKind.Audio
                    ViewerMedia.Kind.Pdf, ViewerMedia.Kind.File -> MediaKind.File
                }
            val file = PickedFile(Uri.parse(media.url), media.name ?: media.title.orEmpty(), media.mimeType, 0, kind)
            val picture = media.previewUrl ?: media.url.takeIf { kind == MediaKind.Image }
            return SharedItem(FORWARDED, file, picture?.let(Uri::parse))
        }

        private fun safeName(name: String) = name.replace('/', '_').ifBlank { "file" }

        companion object {
            /** The caption's key in [send]'s captions when it's a gallery. */
            const val GALLERY_CAPTION = ""

            /** The forwarded media's item ID, and so its caption's key. */
            const val FORWARDED = "forwarded"
            private const val TAG = "Share"
            private const val SHARED = "shared"
            private const val KEEP_MS = 24L * 60 * 60 * 1000
        }
    }

/** A caption as written, and whether its @room pings everyone. */
data class ShareCaption(
    val text: String,
    val mentionRoom: Boolean = false,
)

/** A shared file that couldn't be read. */
private data class Unreadable(
    val uri: Uri,
    val name: String,
) {
    /** In the phone's photos and media; the authority may start with a user (`0@media`). */
    val inPhotos: Boolean get() = uri.authority?.substringAfterLast('@') == MediaStore.AUTHORITY
}

/** The room shared to, as the account sharing sees it. */
private data class SharedTo(
    val graph: AccountGraph,
    val roomId: String,
    val session: RoomSession,
)
