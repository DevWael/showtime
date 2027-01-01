@file:OptIn(UnstableApi::class)

package app.showtime.player.sound

import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.showtime.core.device.SeatAudio
import app.showtime.core.device.VoiceEffects
import app.showtime.core.model.AppSettings

/** Tries the effect once, on a session of its own. A unit can fail at any step of it. */
class ProbedVoiceEffects(probe: () -> Effect) : VoiceEffects {
    private val works by lazy {
        attempt {
            val effect = probe()
            try {
                effect.set(clearerVoices = true, softenLoud = true)
            } finally {
                effect.release()
            }
        } != null
    }
    override val clearerVoicesSupported get() = works
    override val softenLoudSupported get() = works

    companion object {
        fun of(audio: AudioManager): ProbedVoiceEffects {
            val effects = DynamicsEffects(audio)
            return ProbedVoiceEffects { effects.on(effects.newSession()) }
        }
    }
}

/** Puts "clearer voices", "soften loud scenes" and the seats on the film that plays. */
class FilmSound(private val supported: VoiceEffects, private val effects: Effects, private val seats: () -> SeatAudio) {
    private var settings = AppSettings()
    private var player: ExoPlayer? = null
    private var session = C.AUDIO_SESSION_ID_UNSET
    private var effect: Effect? = null

    private val listener = object : Player.Listener {
        override fun onAudioSessionIdChanged(audioSessionId: Int) = use(audioSessionId)
    }

    fun follow(p: ExoPlayer) {
        letGo()
        player = p
        p.addListener(listener)
        use(p.audioSessionId)
        playForSeats()
    }

    fun letGo() {
        player?.removeListener(listener)
        player = null
        drop()
        session = C.AUDIO_SESSION_ID_UNSET
    }

    fun apply(s: AppSettings) {
        val before = settings
        settings = s
        if (s.clearerVoices != before.clearerVoices || s.softenLoudScenes != before.softenLoudScenes) update()
        if (s.seats != before.seats) playForSeats()
    }

    private fun playForSeats() {
        val seats = seats()
        if (player != null && seats.supported) seats.playFor(settings.seats)
    }

    private fun use(newSession: Int) {
        if (newSession == session) return
        drop()
        session = newSession
        update()
    }

    /** With both off there is no effect at all, so the sound is exactly what the film has. */
    private fun update() {
        val clearer = settings.clearerVoices && supported.clearerVoicesSupported
        val soften = settings.softenLoudScenes && supported.softenLoudSupported
        if (player == null || session == C.AUDIO_SESSION_ID_UNSET || session == 0) return
        if (!clearer && !soften) return drop()
        val now = effect ?: attempt { effects.on(session) }?.also { effect = it } ?: return
        // A film without the effect is better than no film.
        if (attempt { now.set(clearer, soften) } == null) drop()
    }

    private fun drop() {
        val old = effect ?: return
        effect = null
        attempt { old.release() }
    }
}

/** Sound effects come from the maker of the unit and throw all kinds of errors. Null when it did not work. */
private inline fun <T : Any> attempt(what: () -> T): T? = try {
    what()
} catch (_: RuntimeException) {
    null
} catch (_: LinkageError) {
    null
}
