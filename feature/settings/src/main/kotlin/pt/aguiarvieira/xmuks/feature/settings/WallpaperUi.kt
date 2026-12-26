package pt.aguiarvieira.xmuks.feature.settings

import android.net.Uri
import androidx.compose.runtime.Immutable

/** The wallpaper that applies here ([url], ready to load), and changing it. */
@Immutable
class WallpaperUi(
    val url: String? = null,
    /** One is being uploaded or saved. */
    val busy: Boolean = false,
    /** A picked picture: uploaded for every device, or kept on this one. */
    val onSet: (picked: Uri, upload: Boolean) -> Unit = { _, _ -> },
    /** None in this room, whatever the global one. */
    val onNone: () -> Unit = {},
    val onRemove: () -> Unit = {},
)
