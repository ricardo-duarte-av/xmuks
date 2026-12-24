package pt.aguiarvieira.xmuks.feature.share

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCard

/** Asks to read the phone's photos (all, or ones picked there and then), then calls [onAllow]. */
@Composable
internal fun rememberPhotoAccess(onAllow: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.values.any { it }) {
                onAllow()
            } else {
                // Refused for good, Android no longer asks: say where it can still be allowed.
                Toast.makeText(context, R.string.share_photos_denied, Toast.LENGTH_LONG).show()
            }
        }
    return { ask.launch(photoPermissions()) }
}

/** Whether there's anything to send: a file that could be read, or text. */
internal fun sendable(
    items: List<SharedItem>?,
    text: String?,
): Boolean = items != null && (items.isNotEmpty() || text != null)

/** The names of what couldn't be read; and, when access to photos would do, asking for it. */
internal fun LazyListScope.unreadableItems(
    names: List<String>,
    onAllowPhotos: (() -> Unit)?,
) {
    items(names) { name ->
        Text(
            stringResource(R.string.share_unreadable, name),
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
    if (onAllowPhotos != null) item(key = "photos") { PhotoAccessCard(onAllowPhotos) }
}

/** Why a photo couldn't be read, and allowing it. */
@Composable
private fun PhotoAccessCard(onAllow: () -> Unit) {
    ScreenCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                stringResource(R.string.share_photos_why),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onAllow) { Text(stringResource(R.string.share_photos_allow)) }
        }
    }
}

private fun photoPermissions(): Array<String> =
    when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        }

        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
        }

        else -> {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
