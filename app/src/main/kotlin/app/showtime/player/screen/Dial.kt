package app.showtime.player.screen

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * The dial of the unit, or a keyboard. While no control is there to hold the focus the screen itself has it, so a key is
 * never lost, and the first one brings the controls.
 */
class Dial {
    private val screen = FocusRequester()

    /** The play button of the bar and the one beside a panel, and "Play now" on the end page. */
    val bar = FocusRequester()
    val beside = FocusRequester()
    val end = FocusRequester()
    private var nothingElse = false
    private var broughtByKey = false

    /** The key that brought the controls. It does nothing more until it is up again. */
    private var spent: Key? = null

    @Composable
    fun Follow(ui: PlayerUi, ended: Boolean, unseen: Boolean) =
        LaunchedEffect(ui.bars.shown, ui.panel == null, ui.volumeShown, ended, unseen) {
            // Nothing in the player can have it before it is seen.
            if (unseen) return@LaunchedEffect
            if (broughtByKey) {
                broughtByKey = false
                // They are not there before the next frame.
                withFrameNanos {}
                bar.requestFocus()
            } else {
                // What had the focus is on its way out now.
                screen.requestFocus()
            }
        }

    /** [unseen]: nothing of the player can be seen yet, so a key does nothing. */
    fun keys(ui: PlayerUi, ended: Boolean, unseen: Boolean) = Modifier
        .onPreviewKeyEvent { event ->
            if (event.key !in STEERING) return@onPreviewKeyEvent false
            if (unseen) return@onPreviewKeyEvent true
            if (event.key == spent) {
                if (event.type == KeyEventType.KeyUp) spent = null
                return@onPreviewKeyEvent true
            }
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val hidden = !ui.bars.shown && ui.panel == null && !ended
            ui.touched()
            if (hidden) {
                spent = event.key
                broughtByKey = true
                ui.showControls()
            } else if (nothingElse) {
                spent = event.key
                (if (ended) end else if (ui.panel != null) beside else bar).requestFocus()
            }
            spent != null
        }
        .focusRequester(screen)
        .onFocusChanged { nothingElse = it.isFocused }
        .focusable()

    private companion object {
        /** Everything else, such as the volume, belongs to the unit. */
        val STEERING = setOf(
            Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter, Key.Enter,
            Key.NumPadEnter, Key.Spacebar, Key.Tab, Key.NavigateNext, Key.NavigatePrevious,
        )
    }
}
