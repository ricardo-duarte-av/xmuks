package pt.aguiarvieira.xmuks.feature.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.prefs.Wallpaper

/**
 * The wallpaper preference: a thumbnail of the one that applies, and a sheet to change it. Where a
 * picture goes (the account or this device) is its answer to "upload it?", not the [scope] shown.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WallpaperRow(
    entry: PrefEntry,
    layers: PrefLayers,
    scope: PrefScope,
    wallpaper: WallpaperUi,
) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked = it }
    ListItem(
        supportingContent = {
            Supporting(
                entry,
                layers,
                scope,
                setHere = layers.lookup(entry.pref, scope) != null,
                plain = false,
                note = null,
            )
        },
        trailingContent = {
            when {
                wallpaper.busy -> {
                    LoadingIndicator(Modifier.size(THUMBNAIL))
                }

                wallpaper.url != null -> {
                    AsyncImage(
                        wallpaper.url,
                        null,
                        Modifier.size(THUMBNAIL).clip(MaterialTheme.shapes.medium),
                        contentScale = ContentScale.Crop,
                    )
                }

                else -> {
                    Text(stringResource(R.string.wallpaper_none), style = MaterialTheme.typography.labelLarge)
                }
            }
        },
        verticalAlignment = Alignment.CenterVertically,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.tappable({ choosing = true }.takeUnless { wallpaper.busy }),
    ) { Text(stringResource(entry.title)) }
    if (choosing) {
        WallpaperSheet(
            layers,
            forRoom = scope.isRoom,
            wallpaper,
            onChoose = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onDismiss = { choosing = false },
        )
    }
    picked?.let { uri -> UploadQuestion({ upload -> wallpaper.onSet(uri, upload) }, onDismiss = { picked = null }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WallpaperSheet(
    layers: PrefLayers,
    forRoom: Boolean,
    wallpaper: WallpaperUi,
    onChoose: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            WallpaperOptions(layers, forRoom, wallpaper, onChoose, onDismiss)
        }
    }
}

/** What can be done: pick one, have none in this room, or take back what was set. */
@Composable
internal fun ColumnScope.WallpaperOptions(
    layers: PrefLayers,
    forRoom: Boolean,
    wallpaper: WallpaperUi,
    onChoose: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val global = layers.lookup(Prefs.wallpaper, PrefScope.Device) ?: layers.lookup(Prefs.wallpaper, PrefScope.Account)
    val ofRoom =
        layers.lookup(Prefs.wallpaper, PrefScope.RoomDevice) ?: layers.lookup(Prefs.wallpaper, PrefScope.RoomAccount)
    val own = if (forRoom) ofRoom else global
    Text(
        stringResource(R.string.pref_wallpaper),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
    Option(R.string.wallpaper_choose, onClick = {
        onDismiss()
        onChoose()
    })
    if (forRoom && own != Wallpaper.None) {
        val possible = global is Wallpaper.Image
        val none = {
            if (possible) {
                onDismiss()
                wallpaper.onNone()
            } else {
                Toast.makeText(context, R.string.wallpaper_no_why, Toast.LENGTH_LONG).show()
            }
        }
        Option(R.string.wallpaper_no, none, Modifier.alpha(if (possible) 1f else DISABLED_ALPHA))
    }
    if (own != null) {
        Option(if (own == Wallpaper.None) R.string.wallpaper_use_global else R.string.wallpaper_remove, onClick = {
            onDismiss()
            wallpaper.onRemove()
        })
    }
}

@Composable
private fun Option(
    label: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier.tappable(onClick),
    ) { Text(stringResource(label)) }
}

/** Uploaded (unencrypted) and synced, or kept on this phone? */
@Composable
private fun UploadQuestion(
    onAnswer: (upload: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val answer = { upload: Boolean ->
        onDismiss()
        onAnswer(upload)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wallpaper_upload_title)) },
        text = { Text(stringResource(R.string.wallpaper_upload_text)) },
        confirmButton = { TextButton(onClick = { answer(true) }) { Text(stringResource(R.string.wallpaper_upload)) } },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            TextButton(onClick = { answer(false) }) { Text(stringResource(R.string.wallpaper_keep)) }
        },
    )
}

private val THUMBNAIL = 48.dp
private const val DISABLED_ALPHA = 0.38f
