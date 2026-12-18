package pt.aguiarvieira.xmuks.feature.room

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import pt.aguiarvieira.xmuks.core.data.timeline.ButtonPress
import pt.aguiarvieira.xmuks.core.data.timeline.PressState
import pt.aguiarvieira.xmuks.core.data.timeline.RoomButtons

/** Pressing message buttons (MSC4604) from the screen, through a room's [RoomButtons]. */
class ButtonPresses(
    private val scope: CoroutineScope,
    private val buttons: RoomButtons,
    started: SharingStarted,
) {
    /** Our presses still on their way, by `pressKey`. */
    val presses: StateFlow<Map<String, PressState>> = buttons.presses.stateIn(scope, started, emptyMap())

    fun press(press: ButtonPress) {
        scope.launch { buttons.press(press) }
    }
}
