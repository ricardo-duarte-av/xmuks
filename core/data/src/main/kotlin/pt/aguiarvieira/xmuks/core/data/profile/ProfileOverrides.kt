package pt.aguiarvieira.xmuks.core.data.profile

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import pt.aguiarvieira.xmuks.core.data.timeline.MemberProfile
import pt.aguiarvieira.xmuks.core.data.timeline.localpart

/**
 * The names and avatars we gave other people (MSC4529), shown instead of their own everywhere.
 * Only ever for showing: whatever we send names people as they are, so a private label never
 * reaches a room. A null value means "shown as if they had none".
 */
data class ProfileOverrides(
    private val names: Map<String, String?> = emptyMap(),
    private val avatars: Map<String, String?> = emptyMap(),
) {
    fun isEmpty() = names.isEmpty() && avatars.isEmpty()

    fun hasName(userId: String) = userId in names

    fun hasAvatar(userId: String) = userId in avatars

    /** The name to show for [userId], whose own is [real]; null for none (their ID stands in). */
    fun name(
        userId: String,
        real: String?,
    ): String? = if (userId in names) names[userId] else real

    /** The avatar (`mxc://`) to show for [userId], whose own is [real]. */
    fun avatar(
        userId: String,
        real: String?,
    ): String? = if (userId in avatars) avatars[userId] else real

    /** These without [userId]'s: our own profile is never overridden. */
    fun without(userId: String?) = if (userId == null) this else ProfileOverrides(names - userId, avatars - userId)

    /** A room's [members] as we call them; people not among them are added, as they may be named in it. */
    internal fun applyTo(members: Map<String, MemberProfile>): Map<String, MemberProfile> {
        if (isEmpty()) return members
        return members +
            (names.keys + avatars.keys).associateWith { userId ->
                val real = members[userId] ?: MemberProfile(null, null)
                real.copy(
                    displayName = name(userId, real.displayName),
                    avatarMxc = avatar(userId, real.avatarMxc),
                    renamed = hasName(userId),
                )
            }
    }

    companion object {
        val NONE = ProfileOverrides()

        const val TYPE_STABLE = "m.profile_overrides"
        const val TYPE_UNSTABLE = "org.matrix.msc4529.profile_overrides"

        /** From the account data's [content]; values of the wrong type (or for no user ID) don't count. */
        fun parse(content: JsonObject?): ProfileOverrides {
            val people =
                content
                    .orEmpty()
                    .filterKeys(::isUserId)
                    .mapNotNull { (userId, fields) -> (fields as? JsonObject)?.let { userId to it } }
            return ProfileOverrides(
                names = people.field(ProfileFields.DISPLAY_NAME) { true },
                avatars = people.field(ProfileFields.AVATAR) { it.startsWith("mxc://") },
            )
        }

        /** Everyone's [name] field: text that's [valid], or null where it's null (or blank). */
        private fun List<Pair<String, JsonObject>>.field(
            name: String,
            valid: (String) -> Boolean,
        ): Map<String, String?> =
            mapNotNull { (userId, fields) ->
                val value = fields[name] as? JsonPrimitive ?: return@mapNotNull null
                when {
                    value is JsonNull -> userId to null
                    !value.isString -> null
                    value.content.isBlank() -> userId to null
                    valid(value.content) -> userId to value.content
                    else -> null
                }
            }.toMap()
    }
}

/** [name] as shown for [userId]: ours for them, else their own, else their ID's localpart. */
internal fun ProfileOverrides.shownName(
    userId: String,
    real: String?,
): String = name(userId, real)?.takeIf { it.isNotBlank() } ?: localpart(userId)

internal fun isUserId(value: String) = value.startsWith("@") && value.indexOf(':') > 1
