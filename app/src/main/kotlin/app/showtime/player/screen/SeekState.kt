package app.showtime.player.screen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.sign

/** The finger on the seek bar. [away] is true while it has slid up, which cancels. */
data class Drag(val startMs: Long, val fingerMs: Long, val away: Boolean) {
    /** What the screen shows: sliding up goes back to where it started. */
    val atMs: Long get() = if (away) startMs else fingerMs
    val movedMs: Long get() = atMs - startMs
}

/**
 * After a drag the film plays on from the new place, and for a while there is a way back. [anchorMs] is the picture in the
 * middle. A step of a second holds the film still until play is pressed.
 */
data class Jump(val fromMs: Long, val anchorMs: Long, val stepping: Boolean = false)

/** "+30", then "+60". [said] is null at the very start or end, where there was nowhere to go. */
data class SkipBadge(val seconds: Long, val forward: Boolean, val count: Int)

/** Everything about moving through the film, apart from the film itself. Main thread only. */
class SeekState(private val film: Film) {
    /** What it moves. */
    interface Film {
        val positionMs: Long
        val durationMs: Long

        /** Stops the film under the finger, without calling it paused. */
        fun hold()

        /** Lets go again: as it was before. */
        fun letGo()
        fun seekTo(ms: Long)
        fun play()
        fun pause()
        val playing: Boolean
    }

    var drag by mutableStateOf<Drag?>(null)
        private set
    var jump by mutableStateOf<Jump?>(null)
        private set
    var badge by mutableStateOf<SkipBadge?>(null)
        private set

    private var playedBefore = true

    /** [fraction] of the way along the bar. */
    fun grab(fraction: Float) {
        if (film.durationMs <= 0) return
        badge = null
        playedBefore = film.playing
        film.hold()
        drag = Drag(film.positionMs, at(fraction), away = false)
        jump = null
    }

    fun move(fraction: Float, away: Boolean) {
        drag = drag?.copy(fingerMs = at(fraction), away = away)
    }

    fun release() {
        val d = drag ?: return
        drag = null
        if (d.away) return film.letGo()
        film.seekTo(d.atMs)
        film.play()
        jump = Jump(d.startMs, d.atMs)
    }

    /** The unit took the finger away, for instance because a call came in. */
    fun cancel() {
        if (drag == null) return
        drag = null
        film.letGo()
    }

    /** One second back or on. The film stands still so the right moment can be found. */
    fun step(seconds: Int) {
        val j = jump ?: return
        film.pause()
        val to = (j.anchorMs + seconds * 1_000L).coerceIn(0, lastMoment())
        film.seekTo(to)
        jump = j.copy(anchorMs = to, stepping = true)
    }

    fun undo() {
        val j = jump ?: return
        jump = null
        film.seekTo(j.fromMs)
        if (playedBefore) film.play() else film.pause()
    }

    /** Play was pressed, the controls went away, or something else took over. */
    fun settle() {
        jump = null
    }

    /** 10 back or 30 on. Taps in the same direction add up while the badge is there. */
    fun skip(seconds: Int) {
        jump = null
        val from = film.positionMs
        val to = (from + seconds * 1_000L).coerceIn(0, lastMoment())
        film.seekTo(to)
        // To the nearest second, so 4.6 left at the end says 5.
        val moved = Math.round((to - from) / 1_000f).toLong()
        val before = badge?.takeIf { it.seconds.sign == seconds.sign || it.seconds == 0L && it.forward == seconds > 0 }?.seconds ?: 0
        badge = SkipBadge(before + moved, seconds > 0, (badge?.count ?: 0) + 1)
    }

    fun badgeDone() {
        badge = null
    }

    private fun at(fraction: Float) = (fraction.coerceIn(0f, 1f) * film.durationMs).toLong().coerceAtMost(lastMoment())

    /** Landing on the end itself would end the film under the finger. Without a length there is no end to keep away from. */
    private fun lastMoment() = if (film.durationMs > 0) (film.durationMs - 500).coerceAtLeast(0) else Long.MAX_VALUE
}

/** "+2:26", "−0:10". */
fun distance(ms: Long): String {
    val sign = if (ms < 0) "−" else "+"
    return sign + app.showtime.core.ui.clock(abs(ms))
}
