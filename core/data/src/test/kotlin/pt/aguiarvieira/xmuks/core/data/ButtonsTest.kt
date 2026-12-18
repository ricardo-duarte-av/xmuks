package pt.aguiarvieira.xmuks.core.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.commands.BotCommand
import pt.aguiarvieira.xmuks.core.data.commands.CommandParser
import pt.aguiarvieira.xmuks.core.data.timeline.ButtonAction
import pt.aguiarvieira.xmuks.core.data.timeline.ButtonKeys
import pt.aguiarvieira.xmuks.core.data.timeline.ButtonPress
import pt.aguiarvieira.xmuks.core.data.timeline.ButtonStyle
import pt.aguiarvieira.xmuks.core.data.timeline.buttonsOf
import pt.aguiarvieira.xmuks.core.data.timeline.hiddenPressContent
import pt.aguiarvieira.xmuks.core.data.timeline.invocationType
import pt.aguiarvieira.xmuks.core.data.timeline.pressBody
import pt.aguiarvieira.xmuks.core.data.timeline.rowsOf
import pt.aguiarvieira.xmuks.core.data.timeline.visiblePressParams
import pt.aguiarvieira.xmuks.core.protocol.GomuksJson

class ButtonsTest {
    private fun json(s: String) = GomuksJson.parseToJsonElement(s) as JsonObject

    private val bot = "@recompbot:example.org"

    /** What the recomps bot sends on a prompt: OK/Cancel for the moderators. */
    private val prompt =
        json(
            """{"msgtype":"m.text","body":"Adding x","com.beeper.msc4604.buttons":[
            {"id":"ok","label":"OK","style":"success","action":{"type":"command","command":"ok","hide_invocation":true},"target_users":["@mod:example.org"]},
            {"id":"cancel","label":"Cancel","style":"danger","action":{"type":"command","command":"cancel","hide_invocation":true},"target_users":["@mod:example.org"]}]}""",
        )

    @Test
    fun parsesTheBotsPrompt() {
        val buttons = buttonsOf(prompt, bot, "@mod:example.org")
        assertEquals(listOf("ok", "cancel"), buttons.map { it.id })
        assertEquals(listOf(ButtonStyle.Success, ButtonStyle.Danger), buttons.map { it.style })
        val ok = buttons[0].action as ButtonAction.Command
        assertEquals("ok", ok.command.command)
        assertEquals(bot, ok.command.source)
        assertTrue(ok.hidden)
        assertFalse(ok.stable)
        assertTrue(buttons.all { it.forMe })
    }

    @Test
    fun targetUsersLeaveOthersOut() {
        assertTrue(buttonsOf(prompt, bot, "@someone:example.org").none { it.forMe })
    }

    @Test
    fun copyAndLinkActions() {
        val buttons =
            buttonsOf(
                json(
                    """{"m.buttons":[{"id":"c","label":"Copy","style":"primary","action":{"type":"copy","text":"123"}},
                    {"id":"l","icon":{"emoji":"🔗"},"action":{"type":"link","url":"https://matrix.org"}},
                    {"id":"off","label":"Off"},{"id":"x","label":"X","style":"sparkly","action":{"type":"event"}}]}""",
                ),
                bot,
                null,
            )
        assertEquals(ButtonAction.Copy("123"), buttons[0].action)
        assertEquals(ButtonAction.Link("https://matrix.org"), buttons[1].action)
        assertEquals("🔗", buttons[1].name)
        assertNull(buttons[2].action)
        assertEquals(ButtonAction.Unsupported("event"), buttons[3].action)
        assertEquals(ButtonStyle.Neutral, buttons[3].style)
    }

    @Test
    fun invalidButtonsAreDropped() {
        val buttons =
            buttonsOf(
                json("""{"m.buttons":[{"label":"no id"},{"id":"bare"},{"id":"a","label":"A"},{"id":"a","label":"again"}]}"""),
                bot,
                null,
            )
        assertEquals(listOf("A"), buttons.map { it.label })
    }

    @Test
    fun emojiIsCutToOneGrapheme() {
        val button = buttonsOf(json("""{"m.buttons":[{"id":"a","icon":{"emoji":"👍🏽🎉"}}]}"""), bot, null).single()
        assertEquals("👍🏽", button.icon?.emoji)
    }

    @Test
    fun rowHints() {
        fun rows(vararg row: Int?) =
            rowsOf(
                buttonsOf(
                    JsonObject(
                        mapOf(
                            ButtonKeys.BUTTONS to
                                JsonArray(
                                    row.mapIndexed { i, r ->
                                        json("""{"id":"b$i","label":"B$i"${r?.let { ",\"row\":$it" } ?: ""}}""")
                                    },
                                ),
                        ),
                    ),
                    bot,
                    null,
                ),
            ).map { line -> line.map { it.id } }
        assertEquals(listOf(listOf("b0", "b1"), listOf("b2")), rows(1, 1, 2))
        // Not starting at 1, skipping a row, or missing on one: ignored, one wrapping row.
        assertEquals(listOf(listOf("b0", "b1")), rows(2, 2))
        assertEquals(listOf(listOf("b0", "b1")), rows(1, 3))
        assertEquals(listOf(listOf("b0", "b1")), rows(1, null))
    }

    private fun press(
        hidden: Boolean,
        arguments: JsonObject = JsonObject(emptyMap()),
        thread: String? = null,
    ): ButtonPress {
        val button = buttonsOf(prompt, bot, null).first()
        val command = (button.action as ButtonAction.Command).copy(hidden = hidden)
        return ButtonPress("\$prompt", bot, button, command, arguments, thread)
    }

    @Test
    fun hiddenPress() {
        val p = press(hidden = true)
        assertEquals("org.matrix.msc4391.command_invocation", invocationType(p))
        val content = hiddenPressContent(p)
        assertEquals(json("""{"user_ids":["$bot"]}"""), content["m.mentions"])
        assertEquals(json("""{"event_id":"${'$'}prompt","button_id":"ok"}"""), content[ButtonKeys.PRESS])
        assertEquals(json("""{"command":"ok"}"""), content[ButtonKeys.COMMAND])
        assertNull(content["m.relates_to"])
    }

    @Test
    fun visiblePressInAThread() {
        val args = JsonObject(mapOf("count" to JsonPrimitive(5)))
        val params = visiblePressParams("!r", press(hidden = false, args, thread = "\$root"))
        val base = params["base_content"]!!.jsonObject
        assertEquals("Clicked \"OK\" with count=5", base["body"]!!.jsonPrimitive.content)
        val extra = params["extra"]!!.jsonObject
        assertEquals(json("""{"command":"ok","arguments":{"count":5}}"""), extra[ButtonKeys.COMMAND])
        assertEquals("ok", extra[ButtonKeys.PRESS]!!.jsonObject["button_id"]!!.jsonPrimitive.content)
        val relates = params["relates_to"]!!.jsonObject
        assertEquals("m.thread", relates["rel_type"]!!.jsonPrimitive.content)
        assertEquals("\$root", relates["event_id"]!!.jsonPrimitive.content)
        assertEquals(json("""{"user_ids":["$bot"],"room":false}"""), params["mentions"])
    }

    @Test
    fun pressBodySkipsUnsetParameters() {
        val args = JsonObject(mapOf("reason" to JsonNull))
        assertEquals("Clicked \"OK\"", pressBody(press(hidden = false, args)))
    }

    @Test
    fun formFields() {
        val count = BotCommand.Parameter("count", BotCommand.Schema.Primitive("integer"))
        assertEquals(JsonPrimitive(5L), CommandParser.fieldValue(count, " 5 "))
        assertNull(CommandParser.fieldValue(count, "five"))
        assertNull(CommandParser.fieldValue(count, ""))
        val reason = BotCommand.Parameter("reason", BotCommand.Schema.Primitive("string"), optional = true)
        assertEquals(JsonNull, CommandParser.fieldValue(reason, ""))
        val ids = BotCommand.Parameter("ids", BotCommand.Schema.Array(BotCommand.Schema.Primitive("integer")))
        assertEquals(JsonArray(listOf(JsonPrimitive(1L), JsonPrimitive(2L))), CommandParser.fieldValue(ids, "1, 2"))
    }
}
