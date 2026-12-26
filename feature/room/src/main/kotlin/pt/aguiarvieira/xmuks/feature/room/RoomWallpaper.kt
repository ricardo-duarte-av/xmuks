package pt.aguiarvieira.xmuks.feature.room

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlin.math.max

/** Whether what's drawn sits on a wallpaper: text with no bubble of its own then needs a [wallpaperPill]. */
internal val LocalOnWallpaper = staticCompositionLocalOf { false }

/** [content] (the timeline) over the wallpaper at [url], if there's one. */
@Composable
internal fun OnWallpaper(
    url: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // One layout with or without: a wallpaper arriving a moment later doesn't rebuild the timeline.
    Box(modifier.fillMaxSize(), propagateMinConstraints = true) {
        if (url != null) Picture(url)
        CompositionLocalProvider(LocalOnWallpaper provides (url != null), content)
    }
}

/** The picture, filling the space, under a veil of the theme's surface that keeps it behind the messages. */
@Composable
private fun Picture(url: String) {
    val veil = MaterialTheme.colorScheme.surface.copy(alpha = VEIL_ALPHA)
    Box(Modifier.clipToBounds()) {
        AsyncImage(url, null, Modifier.steady(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(veil))
    }
}

/**
 * Sized to the tallest space it has had at this width: the keyboard (or a growing composer) covers
 * the picture's bottom instead of cropping it anew.
 */
@Composable
private fun Modifier.steady(): Modifier {
    val size = remember { SteadySize() }
    return layout { measurable, constraints ->
        val height = size.heightFor(constraints.maxWidth, constraints.maxHeight)
        val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
    }
}

private class SteadySize {
    private var width = 0
    private var height = 0

    fun heightFor(
        width: Int,
        height: Int,
    ): Int {
        this.height = if (width == this.width) max(this.height, height) else height
        this.width = width
        return this.height
    }
}

/** On a wallpaper, a surface behind text that has none, like the day's; without one, nothing. */
@Composable
internal fun Modifier.wallpaperPill(
    shape: Shape = MaterialTheme.shapes.large,
    horizontal: Dp = 8.dp,
    vertical: Dp = 2.dp,
): Modifier =
    if (LocalOnWallpaper.current) {
        clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = horizontal, vertical = vertical)
    } else {
        this
    }

private const val VEIL_ALPHA = 0.35f
