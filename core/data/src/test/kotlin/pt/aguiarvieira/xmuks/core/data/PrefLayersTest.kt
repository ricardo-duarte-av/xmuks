package pt.aguiarvieira.xmuks.core.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pt.aguiarvieira.xmuks.core.data.prefs.PrefLayers
import pt.aguiarvieira.xmuks.core.data.prefs.PrefScope
import pt.aguiarvieira.xmuks.core.data.prefs.Prefs
import pt.aguiarvieira.xmuks.core.data.prefs.Wallpaper

class PrefLayersTest {
    private fun layers(vararg scopes: Pair<PrefScope, Map<String, Any>>) =
        PrefLayers(
            scopes.associate { (scope, values) ->
                scope to
                    JsonObject(
                        values.mapValues { (_, v) ->
                            when (v) {
                                is Boolean -> JsonPrimitive(v)
                                is Int -> JsonPrimitive(v)
                                else -> JsonPrimitive(v.toString())
                            }
                        },
                    )
            },
        )

    @Test
    fun `the most specific scope wins, then the default`() {
        val key = Prefs.sendReadReceipts.key
        val all =
            layers(
                PrefScope.Account to mapOf(key to false),
                PrefScope.Device to mapOf(key to true),
                PrefScope.RoomAccount to mapOf(key to false),
            )
        assertEquals(false, all.get(Prefs.sendReadReceipts))
        assertEquals(PrefScope.RoomAccount, all.source(Prefs.sendReadReceipts))
        assertEquals(true, layers(PrefScope.Device to mapOf(key to true), PrefScope.Account to mapOf(key to false)).get(Prefs.sendReadReceipts))
        assertEquals(true, PrefLayers.EMPTY.get(Prefs.sendReadReceipts))
        assertNull(PrefLayers.EMPTY.source(Prefs.sendReadReceipts))
    }

    @Test
    fun `a scope a preference can't be set in is ignored`() {
        // Low bandwidth is this device's only: an account value (set by hand) doesn't count.
        val key = Prefs.lowBandwidth.key
        assertEquals(false, layers(PrefScope.Account to mapOf(key to true)).get(Prefs.lowBandwidth))
    }

    @Test
    fun `values of the wrong kind are skipped`() {
        val width = Prefs.maxImageWidth.key
        val style = Prefs.roomListStyle.key
        val odd = layers(PrefScope.Account to mapOf(width to "wide", style to "enormous"))
        assertEquals(320, odd.get(Prefs.maxImageWidth))
        assertEquals("default", odd.get(Prefs.roomListStyle))
        assertEquals(480, layers(PrefScope.Account to mapOf(width to 480)).get(Prefs.maxImageWidth))
    }

    @Test
    fun `a room's empty wallpaper is none, whatever the global one`() {
        val key = Prefs.wallpaper.key
        val synced = PrefScope.Account to mapOf(key to "mxc://x/all")
        val phone = PrefScope.Device to mapOf(key to "file:///w/all.webp")
        assertNull(PrefLayers.EMPTY.get(Prefs.wallpaper))
        assertEquals(Wallpaper.Image("mxc://x/all"), layers(synced).get(Prefs.wallpaper))
        assertEquals(Wallpaper.Image("file:///w/all.webp"), layers(synced, phone).get(Prefs.wallpaper))
        assertEquals(Wallpaper.None, layers(synced, phone, PrefScope.RoomAccount to mapOf(key to "")).get(Prefs.wallpaper))
        // Not a picture we know how to load: as if unset.
        assertEquals(
            Wallpaper.Image("mxc://x/all"),
            layers(synced, PrefScope.RoomAccount to mapOf(key to "https://example.org/a.png")).get(Prefs.wallpaper),
        )
    }

    @Test
    fun `automatic translation follows the account, or the room's own choice`() {
        val key = Prefs.autoTranslate.key
        val on = mapOf(key to true)
        val off = mapOf(key to false)
        assertEquals(false, PrefLayers.EMPTY.get(Prefs.autoTranslate))
        assertEquals(true, layers(PrefScope.Account to on).get(Prefs.autoTranslate))
        assertEquals(false, layers(PrefScope.RoomAccount to off, PrefScope.Account to on).get(Prefs.autoTranslate))
        // Never this device's own: it's kept in account data only.
        assertEquals(false, layers(PrefScope.Device to on).get(Prefs.autoTranslate))
    }
}
