package pt.aguiarvieira.xmuks.feature.profile

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import pt.aguiarvieira.xmuks.core.data.profile.PersonalProfiles
import pt.aguiarvieira.xmuks.core.data.profile.ProfileNote
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.designsystem.component.RoomAvatar
import pt.aguiarvieira.xmuks.core.designsystem.component.ScreenCard
import pt.aguiarvieira.xmuks.core.designsystem.component.ViewerMedia
import pt.aguiarvieira.xmuks.core.richtext.HtmlContent

/** Changing what we alone see about [userId]: the name and picture we gave them, and our note. */
class PersonalActions(
    private val personal: PersonalProfiles,
    private val uploader: ImageUploader,
    private val tasks: ProfileTasks,
    private val userId: String,
) {
    /** Blank goes back to their own name. */
    fun setNickname(name: String) = tasks.run({ personal.setName(userId, name) })

    /** A picture from the photo picker, or null for their own. */
    fun setPicture(uri: Uri?) =
        tasks.run({
            if (uri == null) {
                personal.setAvatar(userId, null)
            } else {
                uploader.upload(uri).mapCatching { personal.setAvatar(userId, it).getOrThrow() }
            }
        })

    fun setNote(text: String) = tasks.run({ personal.setNote(userId, text) })
}

/** What we alone see about someone, and changing it. */
@Immutable
class PersonalProfile(
    val overrides: ProfileOverrides = ProfileOverrides.NONE,
    val note: ProfileNote? = null,
    val setNickname: (String) -> Unit = {},
    val setPicture: (Uri?) -> Unit = {},
    val setNote: (String) -> Unit = {},
)

private enum class Personal { Nickname, Note }

/** Our nickname, picture and note for them: tap one to change it. */
@Composable
internal fun PersonalCard(
    userId: String,
    personal: PersonalProfile,
    media: ProfileMedia,
    onOpenMedia: (ViewerMedia) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by rememberSaveable { mutableStateOf<Personal?>(null) }
    val nickname = personal.overrides.name(userId, null)
    val picture = personal.overrides.avatar(userId, null)
    val title = stringResource(R.string.personal_picture)
    ScreenCard(modifier) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(
                stringResource(R.string.personal),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            PersonalRow(R.string.personal_nickname, Modifier.clickable { editing = Personal.Nickname }) {
                ValueText(nickname)
            }
            ImageSlot(
                mxc = picture,
                title = title,
                viewer = { media.viewer(picture, nickname ?: userId) },
                onOpenMedia = onOpenMedia,
                onChange = personal.setPicture,
            ) {
                PersonalRow(R.string.personal_picture) {
                    if (picture == null) {
                        ValueText(null)
                    } else {
                        RoomAvatar(nickname ?: userId, userId, media.thumbnail(picture), size = 48.dp)
                    }
                }
            }
            PersonalRow(R.string.personal_note, Modifier.clickable { editing = Personal.Note }) {
                val note = personal.note
                if (note == null) {
                    ValueText(null)
                } else {
                    HtmlContent(
                        note.html,
                        MaterialTheme.colorScheme.onSurface,
                        MaterialTheme.typography.bodyLarge,
                        mediaUrl = { media.full(it) },
                        onOpenImage = { mxc, alt -> media.viewer(mxc, alt)?.let(onOpenMedia) },
                    )
                }
            }
            Text(
                stringResource(R.string.personal_caption),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
    when (editing) {
        Personal.Nickname -> {
            TextDialog(
                title = stringResource(R.string.personal_nickname),
                initial = nickname.orEmpty(),
                singleLine = true,
                hint = stringResource(R.string.personal_nickname_hint),
                onSave = personal.setNickname,
                onDismiss = { editing = null },
            )
        }

        Personal.Note -> {
            TextDialog(
                title = stringResource(R.string.personal_note),
                initial = personal.note?.text.orEmpty(),
                singleLine = false,
                hint = stringResource(R.string.personal_note_hint),
                onSave = personal.setNote,
                onDismiss = { editing = null },
            )
        }

        null -> {}
    }
}

@Composable
private fun PersonalRow(
    label: Int,
    modifier: Modifier = Modifier,
    value: @Composable () -> Unit,
) {
    ListItem(
        overlineContent = { Text(stringResource(label)) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier,
    ) { value() }
}

@Composable
private fun ValueText(value: String?) =
    Text(
        value ?: stringResource(R.string.not_set),
        color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
    )
