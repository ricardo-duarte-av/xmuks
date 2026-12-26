package pt.aguiarvieira.xmuks.core.data.wallpaper

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import pt.aguiarvieira.xmuks.core.account.AccountScoped
import pt.aguiarvieira.xmuks.core.data.media.MediaUrls
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope
import pt.aguiarvieira.xmuks.core.data.prefs.PreferenceStore
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.prefs.Wallpaper
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Room wallpapers ([Prefs.wallpaper]): every room's (a null room ID) or one room's, either uploaded
 * and kept in account data, or a file of ours in [dir], known to this device only. Changes run in
 * the account's [scope]: leaving the screen that asked doesn't cut an upload short.
 */
class Wallpapers(
    private val preferences: PreferenceStore,
    private val media: MediaUrls,
    private val dir: File,
    private val scope: CoroutineScope,
    /** Uploads a picture unencrypted; the result is its `mxc://` URI. */
    private val send: suspend (filename: String, mimeType: String, bytes: ByteArray) -> Result<String>,
    /** The picked picture as it will be kept (see [wallpaperReader]). */
    private val read: (Uri) -> ByteArray,
) : AccountScoped {
    /** Where to load [wallpaper] from; null for none, or for a file that isn't one of ours. */
    fun url(wallpaper: Wallpaper?): String? {
        val uri = (wallpaper as? Wallpaper.Image)?.uri ?: return null
        return if (uri.startsWith("file:")) uri.takeIf { ownFile(it) != null } else media.full(uri)
    }

    /**
     * Uploads [picked] (unencrypted) and sets it on every device. This device's own, which would
     * hide it, goes only once the account has the new one.
     */
    suspend fun upload(
        picked: Uri,
        roomId: String?,
    ): Result<Unit> =
        change {
            val mxc = send(FILENAME, MIME, withContext(Dispatchers.IO) { read(picked) }).getOrThrow()
            preferences.set(Prefs.wallpaper, synced(roomId), Wallpaper.Image(mxc), roomId).getOrThrow()
            clearLocal(roomId)
        }

    /** Keeps a copy of [picked] on this device (the picker's own URI wouldn't outlive the app) and sets it here. */
    suspend fun keepLocal(
        picked: Uri,
        roomId: String?,
    ): Result<Unit> =
        change {
            val old = localFile(roomId)
            val file =
                withContext(Dispatchers.IO) {
                    val bytes = read(picked)
                    dir.mkdirs()
                    File(dir, "${UUID.randomUUID()}.webp").apply { writeBytes(bytes) }
                }
            val image = Wallpaper.Image(Uri.fromFile(file).toString())
            preferences.set(Prefs.wallpaper, local(roomId), image, roomId).getOrThrow()
            delete(old)
        }

    /** No wallpaper in [roomId], on every device, whatever the one for every room. */
    suspend fun none(roomId: String): Result<Unit> =
        change {
            preferences.set(Prefs.wallpaper, PrefScope.RoomAccount, Wallpaper.None, roomId).getOrThrow()
            clearLocal(roomId)
        }

    /** Removes the wallpaper that applies: this device's own if there's one, else the account's. */
    suspend fun remove(roomId: String?): Result<Unit> =
        change {
            if (preferences.layers(roomId).first().lookup(Prefs.wallpaper, local(roomId)) != null) {
                clearLocal(roomId)
            } else {
                preferences.clear(Prefs.wallpaper, synced(roomId), roomId).getOrThrow()
            }
        }

    override suspend fun clearAccountData() {
        withContext(Dispatchers.IO) { dir.deleteRecursively() }
    }

    private suspend fun change(block: suspend () -> Unit): Result<Unit> =
        scope.async { runCatching { block() } }.await()

    private suspend fun clearLocal(roomId: String?) {
        val old = localFile(roomId)
        preferences.clear(Prefs.wallpaper, local(roomId), roomId).getOrThrow()
        delete(old)
    }

    private suspend fun localFile(roomId: String?): File? {
        val image = preferences.layers(roomId).first().lookup(Prefs.wallpaper, local(roomId)) as? Wallpaper.Image
        return image?.let { ownFile(it.uri) }
    }

    private suspend fun delete(file: File?) {
        if (file != null) withContext(Dispatchers.IO) { file.delete() }
    }

    /** The file at [uri] if it's directly in [dir]: anything can write account data, and it mustn't point elsewhere. */
    private fun ownFile(uri: String): File? =
        Uri
            .parse(uri)
            .path
            ?.let { File(it).normalize() }
            ?.takeIf { it.parentFile == dir.normalize() }

    private fun synced(roomId: String?) = if (roomId == null) PrefScope.Account else PrefScope.RoomAccount

    private fun local(roomId: String?) = if (roomId == null) PrefScope.Device else PrefScope.RoomDevice

    private companion object {
        const val FILENAME = "wallpaper.webp"
        const val MIME = "image/webp"
    }
}

/**
 * Reads a picked picture for a wallpaper: no larger than a screen needs, and encoded afresh, so
 * nothing the photo carried (where it was taken, say) is left in what may be uploaded in the clear.
 */
internal fun wallpaperReader(resolver: ContentResolver): (Uri) -> ByteArray =
    { uri ->
        val bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val size = info.size
                val scale = minOf(1f, MAX_SIDE.toFloat() / max(size.width, size.height))
                decoder.setTargetSize(
                    max(1, (size.width * scale).roundToInt()),
                    max(1, (size.height * scale).roundToInt()),
                )
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        val out = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, QUALITY, out)) { "Can't encode the picture" }
        out.toByteArray()
    }

private const val MAX_SIDE = 2560
private const val QUALITY = 85
