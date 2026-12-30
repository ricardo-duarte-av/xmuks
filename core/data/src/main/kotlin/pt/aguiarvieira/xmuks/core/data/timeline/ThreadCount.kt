package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import pt.aguiarvieira.xmuks.core.protocol.Event

/**
 * How many messages this root's thread has: gomuks' own count (`thread_count`), or the server's
 * summary (`unsigned.m.relations.m.thread.count`) where an event still carries one.
 */
internal fun Event.threadSize(): Int =
    maxOf(
        threadCount,
        ((unsigned?.obj("m.relations")?.obj(THREAD)?.get("count")) as? JsonPrimitive)?.intOrNull ?: 0,
    )
