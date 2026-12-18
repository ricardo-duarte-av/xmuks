package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import pt.aguiarvieira.xmuks.core.data.commands.BotCommand
import java.text.BreakIterator

/**
 * A button under a message (MSC4604): what it says, how it looks, where it sits, what pressing
 * it does, and whether it's offered to us.
 */
data class MessageButton(
    /** Unique within its message; what a press names. */
    val id: String,
    val label: String?,
    val icon: ButtonIcon?,
    val style: ButtonStyle,
    /** The 1-based row it's laid out on; null when the message gives no (valid) row hints. */
    val row: Int?,
    /** What pressing it does; null when the sender turned it off. */
    val action: ButtonAction?,
    /** Its `target_users` (if any) name us: anyone else sees it dimmed. */
    val forMe: Boolean = true,
) {
    /** What it's called where only text will do: its label, else its emoji, else its ID. */
    val name: String get() = label ?: icon?.emoji ?: id
}

/** A button's picture: an emoji, an image (which wins once loaded), or both. */
data class ButtonIcon(
    val emoji: String?,
    val image: Media?,
)

/** MSC4604's styles; anything else (or none) is [Neutral]. */
enum class ButtonStyle { Neutral, Primary, Secondary, Success, Warning, Danger }

sealed interface ButtonAction {
    /** Opens [url], as a link in a message would (matrix.to links inside the app). */
    data class Link(
        val url: String,
    ) : ButtonAction

    /** Copies [text] to the clipboard. */
    data class Copy(
        val text: String,
    ) : ButtonAction

    /**
     * Runs an MSC4391 [command] (its source: the message's sender), asking for its parameters
     * first. [hidden] sends a command invocation event rather than a visible message; [stable]
     * presses with the stable keys, as the message's buttons came.
     */
    data class Command(
        val command: BotCommand,
        val hidden: Boolean,
        val stable: Boolean = false,
    ) : ButtonAction {
        /** The event a press sends: what the room's power levels must allow us. */
        val eventType: String
            get() =
                when {
                    !hidden -> "m.room.message"
                    stable -> ButtonKeys.INVOCATION_STABLE
                    else -> ButtonKeys.INVOCATION
                }
    }

    /** An action this client doesn't know (or a malformed one): the button can't be pressed. */
    data class Unsupported(
        val type: String,
    ) : ButtonAction
}

/** MSC4604's keys and events, unstable (what's sent today) and stable. */
object ButtonKeys {
    const val BUTTONS = "com.beeper.msc4604.buttons"
    const val BUTTONS_STABLE = "m.buttons"
    const val PRESS = "com.beeper.msc4604.button_press"
    const val PRESS_STABLE = "m.button_press"
    const val COMMAND = "org.matrix.msc4391.command"
    const val COMMAND_STABLE = "m.bot.command"
    const val INVOCATION = "org.matrix.msc4391.command_invocation"
    const val INVOCATION_STABLE = "m.bot.command_invocation"
}

/**
 * The buttons a message's (latest) [content] carries; [sender] is who runs their commands, [me]
 * who's looking. Buttons without an ID, or with neither label nor icon, are dropped.
 */
internal fun buttonsOf(
    content: JsonObject,
    sender: String,
    me: String?,
): List<MessageButton> {
    val stable = content[ButtonKeys.BUTTONS_STABLE] is JsonArray
    val list =
        (content[if (stable) ButtonKeys.BUTTONS_STABLE else ButtonKeys.BUTTONS] as? JsonArray) ?: return emptyList()
    val buttons =
        list
            .mapNotNull { (it as? JsonObject)?.let { obj -> buttonOf(obj, sender, me, stable) } }
            .distinctBy { it.id }
    // Row hints count only when every button has one and they run 1, then same or +1.
    val rows = buttons.map { it.row }
    val valid =
        rows.firstOrNull() == 1 &&
            rows.zipWithNext().all { (a, b) -> a != null && b != null && (b == a || b == a + 1) }
    return if (valid) buttons else buttons.map { it.copy(row = null) }
}

private fun buttonOf(
    obj: JsonObject,
    sender: String,
    me: String?,
    stable: Boolean,
): MessageButton? {
    val id = obj.str("id")?.takeIf { it.isNotEmpty() } ?: return null
    val label =
        obj
            .str("label")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_LABEL)
    val icon = obj.obj("icon")?.let(::iconOf)
    if (label == null && icon == null) return null
    val targets = (obj["target_users"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    return MessageButton(
        id = id,
        label = label,
        icon = icon,
        style = STYLES[obj.str("style")] ?: ButtonStyle.Neutral,
        row = (obj["row"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull,
        action = obj.obj("action")?.let { actionOf(it, sender, stable) },
        forMe = targets == null || me in targets,
    )
}

private fun iconOf(obj: JsonObject): ButtonIcon? {
    val emoji = obj.str("emoji")?.let(::firstGrapheme)?.takeIf { it.isNotBlank() }
    val image = media(obj, withKeys = true)?.takeIf { it.mxc.startsWith("mxc://") }?.copy(name = null)
    return if (emoji == null && image == null) null else ButtonIcon(emoji, image)
}

private fun actionOf(
    obj: JsonObject,
    sender: String,
    stable: Boolean,
): ButtonAction {
    val type = obj.str("type") ?: return ButtonAction.Unsupported("")
    return when (type) {
        "link" -> {
            obj.str("url")?.let(ButtonAction::Link)
        }

        "copy" -> {
            obj.str("text")?.let(ButtonAction::Copy)
        }

        "command" -> {
            BotCommand.parse(obj, sender)?.let {
                ButtonAction.Command(it, obj.bool("hide_invocation") == true, stable)
            }
        }

        else -> {
            null
        }
    } ?: ButtonAction.Unsupported(type)
}

/** The first grapheme cluster: MSC4604 icons are a single emoji. */
private fun firstGrapheme(text: String): String {
    val it = BreakIterator.getCharacterInstance()
    it.setText(text)
    val end = it.next()
    return if (end == BreakIterator.DONE) text else text.substring(0, end)
}

/** [buttons] laid out in rows: by their hints, else all in one (wrapping) row. */
fun rowsOf(buttons: List<MessageButton>): List<List<MessageButton>> =
    if (buttons.all { it.row != null }) {
        buttons.groupBy { it.row }.values.toList()
    } else {
        listOf(buttons)
    }

private val STYLES =
    mapOf(
        "primary" to ButtonStyle.Primary,
        "secondary" to ButtonStyle.Secondary,
        "success" to ButtonStyle.Success,
        "warning" to ButtonStyle.Warning,
        "danger" to ButtonStyle.Danger,
    )

/** Labels are plain and meant to be short (under 40); longer ones are cut. */
private const val MAX_LABEL = 80

/** Which message's button was pressed, by whom it's run, and where. */
data class ButtonPress(
    /** The message carrying the button. */
    val eventId: String,
    /** Its sender: the one whose command runs, and the only one mentioned. */
    val sender: String,
    val button: MessageButton,
    val command: ButtonAction.Command,
    /** The parameters' values; empty when the command has none. */
    val arguments: JsonObject = JsonObject(emptyMap()),
    /** The message is in a thread: the press goes there too. */
    val threadRoot: String? = null,
)

/** The press's `m.button_press` and `m.bot.command` (each under its prefix) and its mention. */
private fun pressFields(press: ButtonPress): Map<String, JsonElement> {
    val stable = press.command.stable
    val command =
        buildJsonObject {
            put("command", JsonPrimitive(press.command.command.command))
            if (press.arguments.isNotEmpty()) put("arguments", press.arguments)
        }
    return mapOf(
        (if (stable) ButtonKeys.PRESS_STABLE else ButtonKeys.PRESS) to
            buildJsonObject {
                put("event_id", JsonPrimitive(press.eventId))
                put("button_id", JsonPrimitive(press.button.id))
            },
        (if (stable) ButtonKeys.COMMAND_STABLE else ButtonKeys.COMMAND) to command,
    )
}

private fun mentionOf(sender: String) = buildJsonObject { put("user_ids", JsonArray(listOf(JsonPrimitive(sender)))) }

/** In a thread, the press joins it (as a thread message that falls back to replying to the button's). */
private fun threadRelation(press: ButtonPress): JsonObject? =
    press.threadRoot?.let { root ->
        buildJsonObject {
            put("rel_type", JsonPrimitive("m.thread"))
            put("event_id", JsonPrimitive(root))
            put("is_falling_back", JsonPrimitive(true))
            put("m.in_reply_to", buildJsonObject { put("event_id", JsonPrimitive(press.eventId)) })
        }
    }

/** The event type a hidden press is sent as. */
internal fun invocationType(press: ButtonPress) = press.command.copy(hidden = true).eventType

/** A hidden press: the command invocation event's content. */
internal fun hiddenPressContent(press: ButtonPress): JsonObject =
    JsonObject(
        buildMap<String, JsonElement> {
            put("m.mentions", mentionOf(press.sender))
            putAll(pressFields(press))
            threadRelation(press)?.let { put("m.relates_to", it) }
        },
    )

/**
 * A visible press: `send_message`'s parameters for an `m.text` saying what was pressed, carrying
 * the press and the command beside it (`extra`: gomuks' `base_content` drops keys it doesn't know).
 */
internal fun visiblePressParams(
    roomId: String,
    press: ButtonPress,
): JsonObject =
    buildJsonObject {
        put("room_id", JsonPrimitive(roomId))
        put("text", JsonPrimitive(""))
        put(
            "base_content",
            buildJsonObject {
                put("msgtype", JsonPrimitive("m.text"))
                put("body", JsonPrimitive(pressBody(press)))
            },
        )
        put("extra", JsonObject(pressFields(press)))
        threadRelation(press)?.let { put("relates_to", it) }
        put(
            "mentions",
            buildJsonObject {
                put("user_ids", JsonArray(listOf(JsonPrimitive(press.sender))))
                put("room", JsonPrimitive(false))
            },
        )
    }

/** What a visible press says: `Clicked "OK"`, plus any parameters (`with count=5`). */
internal fun pressBody(press: ButtonPress): String {
    val args =
        press.arguments.entries
            .filter { it.value !is JsonNull }
            .joinToString(", ") { (k, v) -> "$k=${(v as? JsonPrimitive)?.contentOrNull ?: v}" }
    return "Clicked \"${press.button.name}\"" + if (args.isEmpty()) "" else " with $args"
}

/** The key a press is tracked under while it's on its way. */
fun pressKey(
    eventId: String,
    buttonId: String,
): String = "$eventId\u0000$buttonId"
