package pt.aguiarvieira.xmuks.feature.room

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.data.timeline.Media
import pt.aguiarvieira.xmuks.core.designsystem.component.ViewerMedia

/**
 * Opens a bare `mxc://` link from a message's text the way tapping that media in the timeline
 * would: the link says nothing about what it is, so gomuks is asked first (its type and name).
 * Pictures, videos, audio and PDFs open in the viewer; any other file is offered to save. If
 * gomuks can't say, it's tried as a picture (the viewer shows why it can't load).
 */
@Composable
internal fun rememberMxcLinks(
    resolver: MediaResolver,
    onOpenMedia: (ViewerMedia) -> Unit,
    save: (Media) -> Unit,
    viewModel: MediaSaverViewModel = hiltViewModel(),
): (mxc: String) -> Unit {
    val scope = rememberCoroutineScope()
    val open by rememberUpdatedState(onOpenMedia)
    val saveFile by rememberUpdatedState(save)
    return remember<(String) -> Unit>(resolver, viewModel, scope) {
        { mxc ->
            scope.launch {
                val media = viewModel.downloads.probe(mxc)
                val kind = if (media == null) ViewerMedia.Kind.Image else viewerKind(media)
                val url = resolver.media(mxc, encrypted = false)
                when {
                    url == null -> {}

                    kind == null && media != null -> {
                        saveFile(media)
                    }

                    else -> {
                        open(linkedMedia(kind ?: ViewerMedia.Kind.Image, url, mxc, media, resolver))
                    }
                }
            }
        }
    }
}

/** How the viewer shows [media] by its type; null for a file it doesn't show (saved instead). */
internal fun viewerKind(media: Media): ViewerMedia.Kind? {
    val type = media.mimeType.orEmpty()
    return when {
        type.startsWith("image/") -> ViewerMedia.Kind.Image
        type.startsWith("video/") -> ViewerMedia.Kind.Video
        type.startsWith("audio/") -> ViewerMedia.Kind.Audio
        media.isPdf -> ViewerMedia.Kind.Pdf
        else -> null
    }
}

private fun linkedMedia(
    kind: ViewerMedia.Kind,
    url: String,
    mxc: String,
    media: Media?,
    resolver: MediaResolver,
) = ViewerMedia(
    kind,
    url,
    // gomuks' thumbnail, shown while a picture loads; it only makes them of pictures.
    previewUrl = if (kind == ViewerMedia.Kind.Image) resolver.avatar(mxc) else null,
    title = media?.name ?: mxc,
    name = media?.name,
    mimeType = media?.mimeType,
)
