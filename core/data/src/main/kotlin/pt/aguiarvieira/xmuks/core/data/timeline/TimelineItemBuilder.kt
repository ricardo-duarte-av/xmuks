package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import pt.aguiarvieira.xmuks.core.data.profile.ProfileOverrides
import pt.aguiarvieira.xmuks.core.data.roominfo.SendBlock
import pt.aguiarvieira.xmuks.core.protocol.Event
import pt.aguiarvieira.xmuks.core.protocol.Galleries
import pt.aguiarvieira.xmuks.core.protocol.Receipt
import pt.aguiarvieira.xmuks.core.protocol.rtc.RtcTypes
import java.time.Instant
import java.time.ZoneId

/**
 * Turns a [TimelineSnapshot] into what the screen shows. Pure: same input, same output.
 *
 * Sender names/avatars, in order: the message's own per-message profile (MSC4144), the sender's
 * `m.room.member` in this room ([profiles], newest member events in the timeline winning), then
 * the Matrix ID's localpart. The name and avatar we gave the sender (MSC4529) replace their member event's.
 */
class TimelineItemBuilder(
    internal val me: String?,
    private val options: TimelineOptions = TimelineOptions(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    /**
     * Thread sizes seen in the snapshot being built, by root. Roots show the larger of this and
     * what the server said (unsigned m.relations): neither alone is always complete.
     */
    private var threadSizes: Map<String?, Int> = emptyMap()

    /** Our messages confirmed received, by a later delivery report or read receipt (see deliveredThrough). */
    private var delivered: Set<String> = emptySet()

    /** The calls in the snapshot, by the event their card sits on. */
    private var calls: Map<String, CallSessionInfo> = emptyMap()

    /** What we hold that references each event (poll votes and ends among them), by that event. */
    private var references: Map<String?, List<Event>> = emptyMap()

    /** The networks the room is bridged to, by protocol ID (see [networksOf]). */
    private var networks: Map<String, SenderNetwork> = emptyMap()

    fun build(
        snapshot: TimelineSnapshot,
        profiles: Map<String, MemberProfile>,
        networks: Map<String, SenderNetwork> = emptyMap(),
        /** The room's service members: their read receipts go when that's preferred. */
        serviceMembers: Set<String> = emptySet(),
        /** The names and avatars we gave people: over whatever the room says. */
        overrides: ProfileOverrides = ProfileOverrides.NONE,
    ): List<TimelineItem> {
        this.networks = networks
        val byEventId = snapshot.eventsByRowId.values.associateBy { it.eventId }
        val members = overrides.applyTo(profiles + membersFromTimeline(snapshot.events))
        val myReactions = myReactions(snapshot.eventsByRowId.values)
        val hiddenReaders = if (options.hideServiceReceipts) serviceMembers else emptySet()
        val readers =
            if (options.showReadReceipts) readersByEvent(snapshot, hiddenReaders) { it.isShown() } else emptyMap()
        threadSizes =
            snapshot.events
                .filter { it.relationType == THREAD }
                .groupingBy { it.relatesTo }
                .eachCount()
        references =
            snapshot.eventsByRowId.values
                .filter { it.relationType == REFERENCE }
                .groupBy { it.relatesTo }
        delivered = deliveredThrough(snapshot.events, references, snapshot.receiptsByEventId, me)
        calls = callSessions(snapshot.events)

        val out = ArrayList<TimelineItem>(snapshot.events.size + DAY_SEPARATOR_SLACK)
        var previous: Event? = null
        var previousGroup: String? = null
        // What's shown: left out by preference (or unrenderable) is as if it weren't there, so the
        // messages around it still group, and a day of only such events gets no separator.
        val shown =
            snapshot.events.mapNotNull { event ->
                itemFor(event, snapshot, byEventId, members, myReactions, readers)
                    ?.takeIf(options::shows)
                    ?.let { event to it }
            }
        for ((event, item) in shown) {
            val day = Instant.ofEpochMilli(event.timestamp).atZone(zone).toLocalDate()
            val previousDay = previous?.let { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
            if (day != previousDay && options.showDateSeparators) out += TimelineItem.DaySeparator("day:$day", day)
            // Messages from the same sender (and profile) within minutes of each other form a
            // group; emotes and state changes stand alone and end the group around them.
            val group = (item as? TimelineItem.Message)?.takeUnless { it.isEmote }?.let { groupKey(event, it) }
            val gap = previous?.let { event.timestamp - it.timestamp } ?: Long.MAX_VALUE
            val continues = group != null && group == previousGroup && day == previousDay && gap < GROUP_GAP_MS
            out.appendGrouped(item, continues)
            previousGroup = group
            previous = event
        }
        return out
    }

    private fun itemFor(
        event: Event,
        snapshot: TimelineSnapshot,
        byEventId: Map<String, Event>,
        members: Map<String, MemberProfile>,
        myReactions: Map<String, Map<String, String>>,
        readers: Map<String, List<Receipt>>,
    ): TimelineItem? {
        val shown =
            when {
                event.effectiveType in RtcTypes.SIGNALLING -> calls[event.eventId]?.let { callItem(it, members) }
                !event.isShown() -> null
                event.stateKey != null -> stateChange(event, members, myReactions, readers)
                else -> message(event, snapshot, byEventId, members, myReactions, readers)
            }
        // Whatever has nothing of its own to show (a reaction, an edit, a state change that changed
        // nothing, a type we don't render) is a hidden event.
        return shown ?: hidden(event, members, myReactions)
    }

    private fun hidden(
        event: Event,
        members: Map<String, MemberProfile>,
        myReactions: Map<String, Map<String, String>>,
    ) = TimelineItem.Hidden(
        key = "hidden:${event.eventId}",
        eventId = event.eventId,
        sender = event.sender,
        senderName = members[event.sender]?.displayName ?: localpart(event.sender),
        type = event.effectiveType,
        timestamp = event.timestamp,
        senderAvatarMxc = members[event.sender]?.avatarMxc,
        fromMe = event.sender == me,
        reactions = reactionsOf(event, myReactions),
        softFailed = event.softFailed,
    )

    private fun callItem(
        call: CallSessionInfo,
        members: Map<String, MemberProfile>,
    ) = TimelineItem.Call(
        key = "call:${call.anchorEventId}",
        eventId = call.anchorEventId,
        starter = call.starter,
        starterName = members[call.starter]?.displayName ?: localpart(call.starter),
        startedAt = call.startedAt,
        endedAt = call.endedAt,
        video = call.video,
        participants = call.participants.size,
    )

    // --- visibility ---------------------------------------------------------------------------

    private fun Event.isShown(): Boolean =
        when {
            relationType == "m.replace" -> false

            // edits are folded into the original
            effectiveType in HIDDEN_TYPES -> false

            stateKey != null -> effectiveType in STATE_TYPES

            else -> effectiveType in MESSAGE_TYPES
        }

    // --- messages -------------------------------------------------------------------------------

    private fun message(
        event: Event,
        snapshot: TimelineSnapshot,
        byEventId: Map<String, Event>,
        members: Map<String, MemberProfile>,
        myReactions: Map<String, Map<String, String>>,
        readers: Map<String, List<Receipt>>,
    ): TimelineItem.Message {
        val edit = event.lastEditRowId?.let(snapshot.eventsByRowId::get)
        val content = (edit?.effectiveContent?.obj("m.new_content")) ?: event.effectiveContent
        val local = (edit ?: event).localContent
        val html = htmlOf(local?.sanitizedHtml, content)
        val perMessage = content.obj(PER_MESSAGE_PROFILE) ?: content.obj(PER_MESSAGE_PROFILE_STABLE)
        val profile = members[event.sender]
        return TimelineItem.Message(
            key = "e:${event.rowId}",
            eventId = event.eventId,
            sender = event.sender,
            label = senderLabel(perMessage, event.sender, members),
            senderAvatarMxc = perMessage?.str("avatar_url")?.takeIf { it.startsWith("mxc://") } ?: profile?.avatarMxc,
            fromMe = event.sender == me,
            timestamp = event.timestamp,
            content = contentOf(event, content, html, local?.bigEmoji == true).withPlainText(local),
            // A deletion takes the message with it, what it answered included.
            reply = if (event.redactedBy == null) replyOf(content, event, byEventId, members) else null,
            reactions = reactionsOf(event, myReactions),
            edited = edit != null,
            firstInGroup = true,
            lastInGroup = true,
            readBy = readers[event.eventId].orEmpty().toReaders(me, event.sender, members),
            sendError = event.sendError?.takeIf { it.isNotBlank() && it != NOT_SENT },
            sendState = event.sendState(),
            editSource = editSourceOf(event, local, content),
            thread = threadOf(event, byEventId, members),
            threadReplies = maxOf(threadSizes[event.eventId] ?: 0, event.threadCount()),
            linkPreviews = if (options.showUrlPreviews) linkPreviewsOf(content) else emptyList(),
            mentionsMe = event.sender != me && highlights(event, content, me),
            senderNetwork = senderNetworkOf(profile, perMessage, networks),
            softFailed = event.softFailed,
            buttons = buttonsFor(event, content, me),
            bridgeDelivery =
                if (event.sender != me) {
                    null
                } else {
                    // Its own reports, raised to delivered when a later message's report or a read receipt says so.
                    bridgeDeliveryOf(references[event.eventId].orEmpty()).let { own ->
                        if (event.eventId in delivered &&
                            own != BridgeDelivery.Failed
                        ) {
                            BridgeDelivery.Delivered
                        } else {
                            own
                        }
                    }
                },
        )
    }

    /** For a message in a thread: its root, as a reply preview is. */
    private fun threadOf(
        event: Event,
        byEventId: Map<String, Event>,
        members: Map<String, MemberProfile>,
    ): ReplyPreview? {
        if (event.relationType != THREAD) return null
        val rootId = event.relatesTo ?: return null
        return previewOf(rootId, byEventId, members)
    }

    private fun previewOf(
        eventId: String,
        byEventId: Map<String, Event>,
        members: Map<String, MemberProfile>,
    ): ReplyPreview {
        val original = byEventId[eventId] ?: return ReplyPreview(eventId, sender = null, text = null)
        val originalProfile =
            original.effectiveContent.obj(PER_MESSAGE_PROFILE)
                ?: original.effectiveContent.obj(PER_MESSAGE_PROFILE_STABLE)
        val text =
            (original.localContent?.previewText ?: original.effectiveContent.str("body"))
                ?.takeIf { it.isNotBlank() }
                ?: galleryPreview(original.effectiveContent)
        val html = htmlOf(original.localContent?.sanitizedHtml, original.effectiveContent)
        return ReplyPreview(
            eventId = eventId,
            sender = senderLabel(originalProfile, original.sender, members),
            text = text,
            html = html,
            kind = if (text.isNullOrBlank() && html == null) replyKind(original, members) else null,
        )
    }

    private fun contentOf(
        event: Event,
        content: JsonObject,
        html: String?,
        bigEmoji: Boolean,
    ): MessageContent {
        if (event.redactedBy != null) return MessageContent.Redacted
        if (event.type == "m.room.encrypted" &&
            event.decrypted == null
        ) {
            return MessageContent.Undecryptable(event.decryptionError)
        }
        if (event.effectiveType in PollTypes.starts) {
            pollOf(content)?.let { poll ->
                val related = references[event.eventId].orEmpty()
                return MessageContent.Poll(poll, tally(event.eventId, event.sender, poll, related, me))
            }
        }
        val body = content.str("body").orEmpty()
        if (event.effectiveType == "m.sticker") {
            return media(content)?.let { MessageContent.Sticker(it, body) }
                ?: MessageContent.Unsupported("m.sticker", body)
        }
        return byMsgtype(content, body, html, bigEmoji)
            ?: MessageContent.Unsupported(content.str("msgtype") ?: event.effectiveType, body)
    }

    private fun byMsgtype(
        content: JsonObject,
        body: String,
        html: String?,
        bigEmoji: Boolean,
    ): MessageContent? =
        when (val msgtype = content.str("msgtype")) {
            "m.text", null -> {
                MessageContent.Text(body, html, TextKind.Text, bigEmoji)
            }

            "m.notice" -> {
                MessageContent.Text(body, html, TextKind.Notice, bigEmoji)
            }

            "m.emote" -> {
                MessageContent.Text(body, html, TextKind.Emote, bigEmoji)
            }

            "m.image", "m.video", "m.audio", "m.file" -> {
                mediaMessage(msgtype, content, body, html = html)
            }

            in Galleries.msgtypes -> {
                galleryMessage(content, body, html)
            }

            "m.location" -> {
                MessageContent.Location(body, content.str("geo_uri"))
            }

            // Unknown msgtypes still render their fallback body when they have one.
            else -> {
                if (body.isNotEmpty()) {
                    MessageContent.Text(
                        body,
                        html,
                        TextKind.Text,
                        bigEmoji
                    )
                } else {
                    MessageContent.Unsupported(msgtype, null)
                }
            }
        }

    private fun replyOf(
        content: JsonObject,
        event: Event,
        byEventId: Map<String, Event>,
        members: Map<String, MemberProfile>,
    ): ReplyPreview? {
        val relatesTo = content.obj("m.relates_to") ?: event.content.obj("m.relates_to") ?: return null
        // In a thread, a reply to its latest message is only a fallback for clients without threads.
        if (relatesTo.str("rel_type") == THREAD &&
            (relatesTo["is_falling_back"] as? JsonPrimitive)?.booleanOrNull == true
        ) {
            return null
        }
        val target = relatesTo.obj("m.in_reply_to")?.str("event_id") ?: return null
        return previewOf(target, byEventId, members)
    }

    private fun groupKey(
        event: Event,
        item: TimelineItem.Message,
    ): String {
        val profileId =
            event.effectiveContent.obj(PER_MESSAGE_PROFILE)?.str("id")
                ?: event.effectiveContent.obj(PER_MESSAGE_PROFILE_STABLE)?.str("id")
        return "${item.sender}|${profileId.orEmpty()}"
    }

    // --- state ----------------------------------------------------------------------------------

    private fun stateChange(
        event: Event,
        members: Map<String, MemberProfile>,
        myReactions: Map<String, Map<String, String>>,
        readers: Map<String, List<Receipt>>,
    ): TimelineItem.StateChange? {
        val content = event.effectiveContent
        val actor = members[event.sender]?.displayName ?: localpart(event.sender)
        val change = roomChange(event, content, members) ?: return null
        return TimelineItem.StateChange(
            key = "e:${event.rowId}",
            eventId = event.eventId,
            actor = event.sender,
            actorName = actor,
            actorAvatarMxc = members[event.sender]?.avatarMxc,
            change = change,
            timestamp = event.timestamp,
            reactions = reactionsOf(event, myReactions),
            readBy = readers[event.eventId].orEmpty().toReaders(me, event.sender, members),
            softFailed = event.softFailed,
        )
    }

    /** Member events loaded with the timeline are newer than any fetched snapshot: they win. */
    private fun membersFromTimeline(events: List<Event>): Map<String, MemberProfile> =
        events
            .filter {
                it.effectiveType == "m.room.member" && it.stateKey != null &&
                    it.effectiveContent.str("membership") == "join"
            }.associate {
                it.stateKey!! to
                    MemberProfile(
                        it.effectiveContent.str("displayname"),
                        it.effectiveContent.str("avatar_url"),
                        bridgeNetworkOf(it.effectiveContent),
                    )
            }

    /** Our reactions, from the reaction events we happen to hold: target event → key → our event. */
    private fun myReactions(events: Collection<Event>): Map<String, Map<String, String>> =
        events
            .filter { it.sender == me && it.effectiveType == "m.reaction" && it.redactedBy == null }
            .mapNotNull { r ->
                val relates = r.effectiveContent.obj("m.relates_to") ?: return@mapNotNull null
                val target = relates.str("event_id") ?: return@mapNotNull null
                val key = relates.str("key") ?: return@mapNotNull null
                Triple(target, key, r.eventId)
            }.groupBy({ it.first }) { it.second to it.third }
            .mapValues { it.value.toMap() }

    private companion object {
        const val GROUP_GAP_MS = 5 * 60 * 1000L
        const val DAY_SEPARATOR_SLACK = 16
        const val PER_MESSAGE_PROFILE = "com.beeper.per_message_profile"

        /** gomuks' placeholder while it has no send result: not an error. */
        const val NOT_SENT = "not sent"
        const val PER_MESSAGE_PROFILE_STABLE = "m.per_message_profile"
        val MESSAGE_TYPES = setOf("m.room.message", "m.sticker", "m.room.encrypted") + PollTypes.starts
        val STATE_TYPES =
            setOf(
                "m.room.member",
                "m.room.name",
                "m.room.topic",
                "m.room.avatar",
                "m.room.create",
                "m.room.encryption",
                SendBlock.TOMBSTONE,
            )
        val HIDDEN_TYPES = setOf("m.reaction", "m.room.redaction")
    }
}

/** gomuks' `unread_type` bit for an event a push rule highlighted. */
private const val UNREAD_HIGHLIGHT = 0b0100

/** gomuks' push rules highlighted [event] (a keyword, say), or it names [me] in m.mentions. */
private fun highlights(
    event: Event,
    content: JsonObject,
    me: String?,
) = event.unreadType and UNREAD_HIGHLIGHT != 0 || mentions(content, me)

/** A message's buttons (MSC4604), from its latest [content]; a deleted message keeps none. */
private fun buttonsFor(
    event: Event,
    content: JsonObject,
    me: String?,
): List<MessageButton> = if (event.redactedBy == null) buttonsOf(content, event.sender, me) else emptyList()
