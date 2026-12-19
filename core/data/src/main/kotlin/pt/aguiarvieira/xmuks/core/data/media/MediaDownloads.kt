package pt.aguiarvieira.xmuks.core.data.media

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import pt.aguiarvieira.xmuks.core.data.timeline.Media
import java.io.IOException

/** How a download ended, for the screen to say. */
sealed interface DownloadResult {
    val name: String

    data class Saved(
        override val name: String,
    ) : DownloadResult

    data class Failed(
        override val name: String,
        val reason: String,
    ) : DownloadResult
}

/**
 * Saves media where the user chose (a document from the system's "save as": no storage
 * permission needed). gomuks decrypts encrypted media as it serves it. Runs in the app's scope, so
 * leaving the room doesn't cut a download short.
 */
class MediaDownloads(
    private val http: OkHttpClient,
    private val urls: MediaUrls,
    private val resolver: ContentResolver,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val _results = MutableSharedFlow<DownloadResult>(extraBufferCapacity = RESULTS)
    val results: SharedFlow<DownloadResult> = _results.asSharedFlow()

    /** Where [media] downloads from: what [save] takes. */
    fun urlOf(media: Media): String? = urls.file(media)

    /**
     * What unencrypted [mxc] is, asked of gomuks without downloading it (a HEAD: its type, name and
     * size), for a bare `mxc://` link that says nothing about itself. Null if it can't be had.
     */
    suspend fun probe(mxc: String): Media? =
        withContext(io) {
            val url = urls.media(mxc, encrypted = false) ?: return@withContext null
            runCatching {
                http
                    .newCall(
                        Request
                            .Builder()
                            .url(url)
                            .head()
                            .build()
                    ).execute()
                    .use { response ->
                        if (!response.isSuccessful) return@use null
                        Media(
                            mxc = mxc,
                            encrypted = false,
                            mimeType =
                                response
                                    .header("Content-Type")
                                    ?.substringBefore(';')
                                    ?.trim()
                                    ?.lowercase(),
                            width = null,
                            height = null,
                            size = response.header("Content-Length")?.toLongOrNull(),
                            blurhash = null,
                            thumbnailMxc = null,
                            thumbnailEncrypted = false,
                            name = response.header("Content-Disposition")?.let(::dispositionName),
                        )
                    }
            }.getOrNull()
        }

    fun save(
        url: String,
        name: String,
        target: Uri,
    ) {
        scope.launch {
            val result =
                runCatching { download(url, target) }
                    .fold(
                        onSuccess = { DownloadResult.Saved(name) },
                        onFailure = { DownloadResult.Failed(name, it.message ?: it.javaClass.simpleName) },
                    )
            _results.emit(result)
        }
    }

    private suspend fun download(
        url: String,
        target: Uri,
    ) = withContext(io) {
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                val out = resolver.openOutputStream(target, "wt") ?: throw IOException("Can't write there")
                out.use { response.body.byteStream().copyTo(it) }
            }
        } catch (e: IOException) {
            // Nothing half-written left behind under the chosen name.
            runCatching { android.provider.DocumentsContract.deleteDocument(resolver, target) }
            throw e
        }
    }

    private companion object {
        const val RESULTS = 8
    }
}

/** The file name in a `Content-Disposition` header (`filename*=UTF-8''…` preferred, else `filename=`). */
internal fun dispositionName(header: String): String? {
    val params =
        header
            .split(';')
            .drop(1)
            .mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq < 0) null else part.substring(0, eq).trim().lowercase() to part.substring(eq + 1).trim()
            }.toMap()
    val extended =
        params["filename*"]?.substringAfter("''", "")?.takeIf { it.isNotEmpty() }?.let {
            runCatching { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrNull()
        }
    return (extended ?: params["filename"]?.removeSurrounding("\""))?.takeIf { it.isNotBlank() }
}
