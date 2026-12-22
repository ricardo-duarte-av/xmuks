package pt.aguiarvieira.xmuks.core.data.push

import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.profile.shownName
import pt.aguiarvieira.xmuks.core.data.rooms.RoomSummary
import pt.aguiarvieira.xmuks.core.notify.PushInvite
import pt.aguiarvieira.xmuks.core.notify.PushMessage
import pt.aguiarvieira.xmuks.core.notify.PushPayload
import pt.aguiarvieira.xmuks.core.notify.PushUser

/**
 * This push with people as we call them ([overrides]): gomuks sends their own names and avatars.
 * [room] is a room as the room list shows it, which has a DM's name and avatar settled already;
 * [mediaUrl] makes an `mxc://` avatar loadable.
 */
suspend fun PushPayload.personalised(
    overrides: ProfileOverrides,
    room: suspend (roomId: String) -> RoomSummary?,
    mediaUrl: (mxc: String?) -> String?,
): PushPayload {
    if (overrides.isEmpty()) return this
    return copy(
        messages = messages.map { it.personalised(overrides, room, mediaUrl) },
        invites = invites.map { it.personalised(overrides, mediaUrl) },
    )
}

private suspend fun PushMessage.personalised(
    overrides: ProfileOverrides,
    room: suspend (roomId: String) -> RoomSummary?,
    mediaUrl: (mxc: String?) -> String?,
): PushMessage {
    val shown = copy(sender = sender.personalised(overrides, mediaUrl))
    val known = room(roomId)
    val partner = known?.dmUserId
    return when {
        partner != null -> {
            shown.copy(
                roomName = if (overrides.hasName(partner)) known.name else roomName,
                roomAvatar = if (overrides.hasAvatar(partner)) mediaUrl(known.avatarMxc) else roomAvatar,
            )
        }

        // A room we don't hold yet, called after its sender: an unnamed DM.
        known == null && roomName == sender.name -> {
            shown.copy(roomName = shown.sender.name)
        }

        else -> {
            shown
        }
    }
}

private fun PushInvite.personalised(
    overrides: ProfileOverrides,
    mediaUrl: (mxc: String?) -> String?,
) = copy(inviter = inviter.personalised(overrides, mediaUrl))

private fun PushUser.personalised(
    overrides: ProfileOverrides,
    mediaUrl: (mxc: String?) -> String?,
) = copy(
    name = overrides.shownName(id, name),
    avatar = if (overrides.hasAvatar(id)) mediaUrl(overrides.avatar(id, null)) else avatar,
)
