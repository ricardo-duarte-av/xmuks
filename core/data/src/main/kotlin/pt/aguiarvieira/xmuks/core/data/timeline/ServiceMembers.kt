package pt.aguiarvieira.xmuks.core.data.timeline

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import pt.aguiarvieira.xmuks.core.protocol.Event

/** Where a room names its service members: MSC4171's stable type, and Element's older one. */
private val SERVICE_MEMBER_TYPES = setOf("m.member_hints", "io.element.functional_members")

/**
 * A room's service members (bots, such as a bridge's), as its [state] names them: the
 * `service_members` of its `m.member_hints` or `io.element.functional_members` (MSC4171).
 */
fun serviceMembersOf(state: List<Event>): Set<String> =
    state
        .filter { it.effectiveType in SERVICE_MEMBER_TYPES && it.stateKey == "" && it.redactedBy == null }
        .flatMap { event ->
            (event.effectiveContent["service_members"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }
                .orEmpty()
        }.toSet()
