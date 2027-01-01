package app.showtime.player.screen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Whether the controls are there. They leave a while after the last touch, and stay as long as [Busy] says so. */
class Bars(private val now: () -> Long, var staysMs: Long) {
    var shown by mutableStateOf(true)
        private set
    private var touchedAt = now()

    fun touched() {
        touchedAt = now()
    }

    fun show() {
        touched()
        shown = true
    }

    fun hide() {
        shown = false
    }

    /** How long until they leave. */
    fun left(): Long = (touchedAt + staysMs - now()).coerceAtLeast(0)
}

/** Which panel lies beside the film. [AUDIO_TRACK] is a page inside Sound. */
enum class Panel { CHAPTERS, PICTURE, SUBTITLES, SOUND, UP_NEXT, AUDIO_TRACK }

/** The tab that is lit for a panel. */
val Panel.tab get() = if (this == Panel.AUDIO_TRACK) Panel.SOUND else this

/** Which rows of the chapter list are in view. It slides only when the chapter that plays is out of view, and no further than needed. */
data class ChapterWindow(val first: Int, val rows: Int, val total: Int) {
    private val furthest get() = (total - rows).coerceAtLeast(0)
    val last get() = minOf(first + rows, total)
    val hasEarlier get() = first > 0
    val hasLater get() = first < furthest
    fun earlier() = copy(first = (first - rows).coerceAtLeast(0))
    fun later() = copy(first = (first + rows).coerceAtMost(furthest))

    /** When the list opens: what plays in the middle, so the way back and on are both in view. */
    fun around(index: Int) = copy(first = (index - rows / 2).coerceIn(0, furthest))
    fun showing(index: Int) = copy(
        first = when {
            index < 0 -> first
            index < first -> index
            index >= first + rows -> index - rows + 1
            else -> first
        }.coerceIn(0, furthest),
    )
}
