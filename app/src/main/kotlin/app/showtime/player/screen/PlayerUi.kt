package app.showtime.player.screen

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showtime.core.nav.AppGraph
import app.showtime.core.ui.Motion
import app.showtime.player.film.FilmControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What is on the screen over the film: controls, panel, badge, volume. Plain, so it can be tested without a screen. */
class PlayerUi(
    val control: FilmControl,
    private val graph: AppGraph,
    private val scope: CoroutineScope,
    now: () -> Long,
    staysMs: Long = Motion.Controls.STAY_MS,
) {
    val bars = Bars(now, staysMs)
    var panel by mutableStateOf<Panel?>(null)
        private set

    /** The panel before this one, or null when it has just opened. Then it slides in, and otherwise only its inside changes. */
    var before by mutableStateOf<Panel?>(null)
        private set

    /** The bars come back because a panel leaves, and so wait until it has made room. */
    var fromPanel by mutableStateOf(false)
        private set

    /** The controls are still on their way while the film grows out of its card. Their time begins when they get there. */
    private var unseen = false
    val seek = SeekState(object : SeekState.Film {
        override val positionMs get() = control.positionMs.value
        override val durationMs get() = control.film.value.durationMs
        override fun hold() = control.hold()
        override fun letGo() = control.letGo()
        override fun seekTo(ms: Long) = control.seekTo(ms)
        override fun play() = control.play()
        override fun pause() = control.pause()
        override val playing get() = control.film.value.playing
    })

    /** The level under the finger, while it is there and a moment after. */
    var volumeShown by mutableStateOf(false)
        private set
    private var volumeAtStart = 0
    private var volumeJob: Job? = null
    private var badgeJob: Job? = null
    private var leaveJob: Job? = null

    private val playing get() = control.film.value.playing

    /** Call when the film starts, stops or changes, and after every touch. */
    fun watch() {
        leaveJob?.cancel()
        // Not known yet, or closed already: that is not a paused one.
        if (control.film.value.video == null) return
        if (!playing) bars.show()
        if (mustStay()) return
        leaveJob = scope.launch {
            while (bars.left() > 0) delay(bars.left())
            // A finger may have taken the seek bar since. Letting go of it starts the time again.
            if (!mustStay()) hide()
        }
    }

    private fun mustStay() =
        unseen || !playing || !bars.shown || panel != null || seek.drag != null || volumeShown || control.film.value.ending != null

    fun seen(yes: Boolean) {
        unseen = !yes
        touched()
    }

    fun touched() {
        bars.touched()
        watch()
    }

    private fun hide() {
        fromPanel = false
        bars.hide()
        seek.settle()
    }

    /** For a key. A tap goes through [tap]. */
    fun showControls() = show()

    private fun show() {
        bars.show()
        graph.tapGuard.viewChanged()
        watch()
    }

    /** A tap anywhere that no control took. */
    fun tap() {
        when {
            panel != null -> close()
            !bars.shown -> show()
            !playing -> play()
            else -> hide()
        }
    }

    fun toggle() = if (playing) pause() else play()

    private fun play() {
        seek.settle()
        control.play()
        watch()
    }

    private fun pause() {
        seek.settle()
        control.pause()
        watch()
    }

    fun skip(seconds: Int) {
        if (!control.film.value.canJump) return
        seek.skip(seconds)
        badgeJob?.cancel()
        badgeJob = scope.launch {
            delay(Motion.Skip.badgeIn.ms + Motion.Skip.BADGE_STAYS_MS)
            seek.badgeDone()
        }
    }

    /** The same button closes its panel again. */
    fun open(p: Panel) {
        if (panel?.tab == p.tab && p != Panel.AUDIO_TRACK && panel != Panel.AUDIO_TRACK) return close()
        before = panel
        seek.settle()
        panel = p
        graph.tapGuard.viewChanged()
        watch()
    }

    fun close() {
        if (panel == null) return
        before = panel
        panel = null
        fromPanel = true
        show()
    }

    fun release() {
        seek.release()
        graph.tapGuard.viewChanged()
        watch()
    }

    /** Another film: everything that was about the old one goes, and the controls say what plays. */
    fun newFilm() {
        if (control.film.value.video == null) return
        badgeJob?.cancel()
        seek.cancel()
        seek.settle()
        seek.badgeDone()
        fromPanel = false
        bars.show()
        watch()
    }

    /** That only shows once the film is open. Whatever was begun before then leads nowhere. */
    fun cannotJump() {
        if (seek.drag == null && seek.jump == null) return
        seek.cancel()
        seek.settle()
        graph.tapGuard.viewChanged()
        watch()
    }

    /** The end page comes over everything, so nothing may stay open or held under it. */
    fun filmEnded() {
        if (panel != null) before = panel
        panel = null
        seek.cancel()
        seek.settle()
        volumeJob?.cancel()
        volumeShown = false
        watch()
    }

    /** Back: out of a panel first, then out of the film. */
    fun back() {
        when (panel) {
            Panel.AUDIO_TRACK -> open(Panel.SOUND)
            null -> control.stopHere()
            else -> close()
        }
    }

    // ---- Volume

    fun grabVolume() {
        if (!graph.volume.supported) return
        volumeJob?.cancel()
        volumeAtStart = if (graph.volume.muted.value) 0 else graph.volume.level.value
        if (!volumeShown) graph.tapGuard.viewChanged()
        volumeShown = true
        fromPanel = false
        watch()
    }

    /** [by] is how far the finger has gone up since it came down, in hundredths of the whole. */
    fun moveVolume(by: Float) {
        if (volumeShown) graph.volume.set((volumeAtStart + Math.round(by)).coerceIn(0, 100))
    }

    fun letGoOfVolume() {
        volumeJob?.cancel()
        volumeJob = scope.launch {
            delay(Motion.VolumeLevel.STAYS_MS)
            volumeShown = false
            watch()
        }
    }

    fun switchSound() {
        val volume = graph.volume
        volume.setMuted(!(volume.muted.value || volume.level.value == 0))
        if (volumeShown) letGoOfVolume()
    }
}
