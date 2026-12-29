package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import pt.aguiarvieira.xmuks.core.data.commands.BotCommand
import pt.aguiarvieira.xmuks.core.data.emoji.PackImage
import pt.aguiarvieira.xmuks.core.data.outbox.Outbox
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.network.ExecClient
import pt.aguiarvieira.xmuks.core.network.ExecMode
import pt.aguiarvieira.xmuks.core.protocol.Galleries

/**
 * What an open room sends. Messages and deletions go through the durable [Outbox] (never lost,
 * never doubled); read receipts and typing are fire-and-forget.
 */
class RoomWriter(
    private val roomId: String,
    private val exec: ExecClient,
    private val outbox: Outbox,
    /** gomuks' preferences here: whether receipts are public, whether we say we're typing. */
    private val preferences: Flow<PrefLayers> = flowOf(PrefLayers.EMPTY),
) {
    /**
     * Sends [text] (markdown, `/me`, `/notice`…; gomuks renders it) through the durable outbox,
     * as a reply to [replyTo] or as an edit of [editing] (our own message).
     */
    suspend fun send(
        text: String,
        replyTo: ReplyTarget? = null,
        editing: String? = null,
        /** Link previews to bundle (fetched in the composer). */
        previews: List<BundledPreview> = emptyList(),
        /** Ping everyone here (`m.mentions.room`): the text says @room and we chose to. */
        mentionRoom: Boolean = false,
        /** Scheduled: when the homeserver sends it (MSC4140); null for now. Not for edits. */
        sendAt: Long? = null,
    ) {
        val params = messageParams(roomId, text, replyTo, editing, mentionRoom = mentionRoom)
        val bundled =
            if (previews.isEmpty()) {
                params
            } else {
                JsonObject(params + ("url_previews" to JsonArray(previews.map { it.json })))
            }
        outbox.sendMessage(roomId, bundled, sendAt.takeIf { editing == null })
    }

    /**
     * A new [caption] (markdown; blank removes it) for our media message [eventId], whose content
     * now reads [current]: the same file(s), as an edit.
     */
    suspend fun editCaption(
        eventId: String,
        current: JsonObject,
        caption: String,
        /** The new caption's @room pings everyone. */
        mentionRoom: Boolean = false,
    ) {
        val (base, extra) = captionEdit(current)
        outbox.sendMessage(
            roomId,
            messageParams(
                roomId,
                caption,
                editing = eventId,
                baseContent = base,
                extra = extra,
                mentionRoom = mentionRoom,
            ),
        )
    }

    /**
     * A location (`m.location`, its MSC3488 form in `extra` since `base_content` drops it): our
     * own position ([self]) or a pin dropped on the map, with the fix's [accuracy] in metres when
     * there is one.
     */
    suspend fun sendLocation(
        latitude: Double,
        longitude: Double,
        accuracy: Float?,
        self: Boolean,
        replyTo: ReplyTarget? = null,
    ) {
        val coordinates = "%.6f,%.6f".format(java.util.Locale.ROOT, latitude, longitude)
        val geoUri = "geo:$coordinates" + (accuracy?.let { ";u=${it.toInt()}" } ?: "")
        val body = "Location: $coordinates"
        val content =
            buildJsonObject {
                put("msgtype", JsonPrimitive("m.location"))
                put("body", JsonPrimitive(body))
                put("geo_uri", JsonPrimitive(geoUri))
            }
        val extra =
            buildJsonObject {
                put("org.matrix.msc3488.location", buildJsonObject { put("uri", JsonPrimitive(geoUri)) })
                put(
                    "org.matrix.msc3488.asset",
                    buildJsonObject { put("type", JsonPrimitive(if (self) "m.self" else "m.pin")) },
                )
                put("org.matrix.msc3488.ts", JsonPrimitive(System.currentTimeMillis()))
            }
        outbox.sendMessage(roomId, messageParams(roomId, "", replyTo, baseContent = content, extra = extra))
    }

    suspend fun resend(localId: String) = outbox.resend(localId)

    suspend fun discard(localId: String) = outbox.discard(localId)

    /**
     * Runs a structured command (MSC4391): a message addressed to the command's source — gomuks
     * itself for its built-ins, else the bot — carrying typed [arguments]. [typed] is what the user
     * wrote, kept as the body so other clients show something readable.
     */
    suspend fun sendCommand(
        command: BotCommand,
        arguments: JsonObject,
        typed: String,
    ) {
        outbox.sendMessage(
            roomId,
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("text", JsonPrimitive(""))
                put(
                    "base_content",
                    buildJsonObject {
                        put("msgtype", JsonPrimitive("m.text"))
                        put("body", JsonPrimitive(typed))
                        put(
                            COMMAND_KEY,
                            buildJsonObject {
                                put("command", JsonPrimitive(command.command))
                                put("arguments", arguments)
                            },
                        )
                    },
                )
                put(
                    "mentions",
                    buildJsonObject {
                        put("user_ids", JsonArray(listOf(JsonPrimitive(command.source))))
                        put("room", JsonPrimitive(false))
                    },
                )
            },
        )
    }

    /**
     * Reacts to [target] with [key] — an emoji, or an `mxc://` URI for a custom one (then with its
     * [shortcode], like gomuks web) — through the outbox.
     */
    suspend fun react(
        target: String,
        key: String,
        shortcode: String? = null,
    ) {
        val content =
            buildJsonObject {
                put(
                    "m.relates_to",
                    buildJsonObject {
                        put("rel_type", JsonPrimitive("m.annotation"))
                        put("event_id", JsonPrimitive(target))
                        put("key", JsonPrimitive(key))
                    },
                )
                if (shortcode != null) put("com.beeper.reaction.shortcode", JsonPrimitive(":$shortcode:"))
            }
        outbox.enqueue(
            roomId,
            "send_event",
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("type", JsonPrimitive("m.reaction"))
                put("content", content)
            },
        )
    }

    /** Sends a sticker from a pack (gomuks turns an m.sticker msgtype into an m.sticker event). */
    suspend fun sendSticker(
        image: PackImage,
        /** Where it goes: a reply, or into a thread. */
        replyTo: ReplyTarget? = null,
    ) {
        val content =
            buildJsonObject {
                put("msgtype", JsonPrimitive("m.sticker"))
                put("body", JsonPrimitive(image.body))
                put("url", JsonPrimitive(image.mxc))
                put("info", image.info ?: JsonObject(emptyMap()))
            }
        outbox.sendMessage(roomId, messageParams(roomId, "", replyTo, baseContent = content))
    }

    /** Sets account data ([room] null = global); last write wins, so no outbox needed. */
    suspend fun setAccountData(
        type: String,
        content: JsonObject,
        room: Boolean = false,
    ) {
        val params =
            buildJsonObject {
                if (room) put("room_id", JsonPrimitive(roomId))
                put("type", JsonPrimitive(type))
                put("content", content)
            }
        exec.exec("set_account_data", params, ExecMode.Write)
    }

    /** Deletes (redacts) [eventId] for everyone, through the outbox like any other send. */
    suspend fun redact(eventId: String) {
        outbox.enqueue(
            roomId,
            "redact_event",
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("event_id", JsonPrimitive(eventId))
            },
        )
    }

    /** Marks everything up to [eventId] read: a public read receipt, or a private one if we don't send those. */
    suspend fun markRead(eventId: String) {
        val public = preferences.first().get(Prefs.sendReadReceipts)
        val params =
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("event_id", JsonPrimitive(eventId))
                put("receipt_type", JsonPrimitive(if (public) "m.read" else "m.read.private"))
            }
        exec.exec("mark_read", params, ExecMode.Write)
    }

    /** Typing for [timeoutMs] from now; 0 stops it. Not at all if we don't send typing notifications. */
    suspend fun setTyping(timeoutMs: Int) {
        if (timeoutMs > 0 && !preferences.first().get(Prefs.sendTypingNotifications)) return
        val params =
            buildJsonObject {
                put("room_id", JsonPrimitive(roomId))
                put("timeout", JsonPrimitive(timeoutMs))
            }
        exec.exec("set_typing", params, ExecMode.Write)
    }
}

private const val COMMAND_KEY = "org.matrix.msc4391.command"

/**
 * What a caption edit sends for media whose content reads [current]: gomuks' content (`body`
 * taken by the new caption, the file's name kept in `filename`) and, beside it, every key as it
 * was (gomuks drops those it doesn't know: gallery items, spoiler marks) but the old caption's.
 */
internal fun captionEdit(current: JsonObject): Pair<JsonObject, JsonObject> {
    val kept = JsonObject(current - CAPTION_KEYS)
    val named =
        if (current.str("msgtype") in Galleries.msgtypes) {
            // A gallery's body is only ever its caption.
            mapOf("body" to JsonPrimitive(""))
        } else {
            // Uncaptioned, the body is the file's name.
            val filename = JsonPrimitive(current.str("filename") ?: current.str("body").orEmpty())
            mapOf("body" to filename, "filename" to filename)
        }
    return JsonObject(kept + named) to kept
}

/** The old caption, and what belonged to that message only (whom it mentioned, what it answered). */
private val CAPTION_KEYS =
    setOf("body", "format", "formatted_body", "m.mentions", "m.relates_to", "m.new_content", "com.beeper.linkpreviews")

/**
 * `send_message`'s parameters: [text] (markdown, or a caption when there's [baseContent]), an edit
 * of [editing], or a reply to [replyTo] — which, like gomuks web, pings who wrote the original.
 */
internal fun messageParams(
    roomId: String,
    text: String,
    replyTo: ReplyTarget? = null,
    editing: String? = null,
    baseContent: JsonObject? = null,
    /** Content keys gomuks' `base_content` type doesn't know (it drops those): sent as they are. */
    extra: JsonObject? = null,
    /** An @room that pings everyone (`m.mentions.room`), as gomuks web's "Mention @room". */
    mentionRoom: Boolean = false,
): JsonObject =
    buildJsonObject {
        put("room_id", JsonPrimitive(roomId))
        put("text", JsonPrimitive(text))
        baseContent?.let { put("base_content", it) }
        extra?.let { put("extra", it) }
        when {
            editing != null -> {
                put(
                    "relates_to",
                    buildJsonObject {
                        put("rel_type", JsonPrimitive("m.replace"))
                        put("event_id", JsonPrimitive(editing))
                    },
                )
            }

            replyTo != null -> {
                val inReplyTo = buildJsonObject { put("event_id", JsonPrimitive(replyTo.eventId)) }
                put(
                    "relates_to",
                    buildJsonObject {
                        replyTo.threadRoot?.let { root ->
                            put("rel_type", JsonPrimitive("m.thread"))
                            put("event_id", JsonPrimitive(root))
                            put("is_falling_back", JsonPrimitive(replyTo.fallback))
                        }
                        put("m.in_reply_to", inReplyTo)
                    },
                )
            }
        }
        // A real reply pings who wrote the original; a thread's fallback one doesn't.
        val pinged = replyTo?.takeIf { editing == null && !it.fallback }?.sender
        if (pinged != null || mentionRoom) {
            put(
                "mentions",
                buildJsonObject {
                    pinged?.let { put("user_ids", JsonArray(listOf(JsonPrimitive(it)))) }
                    if (mentionRoom) put("room", JsonPrimitive(true))
                },
            )
        }
    }

/** Whether [text] says `@room` (a word of its own, not `@roomie` or `x@room.org`): it may ping everyone. */
fun mentionsRoom(text: String): Boolean = ROOM_MENTION.containsMatchIn(text)

private val ROOM_MENTION = Regex("""(?<![\w@.])@room(?![\w-])""")
