package app.showtime.player.sound

import android.media.AudioManager
import android.media.audiofx.DynamicsProcessing
import app.showtime.player.vlc.BuiltInVlc

/** One effect on the sound of one player. */
interface Effect {
    fun set(clearerVoices: Boolean, softenLoud: Boolean)
    fun release()
}

/** Makes an [Effect] for an audio session. Throws whatever the unit throws when it cannot. */
fun interface Effects {
    fun on(session: Int): Effect
}

/**
 * Android's own sound processing. "Clearer voices" lifts the part of the sound where speech is understood and lowers the
 * rumble below it. "Soften loud scenes" presses loud passages down and lifts the whole a little, with a limiter behind it.
 */
class DynamicsEffects(private val audio: AudioManager) : Effects {
    /** A session nobody plays on, to try the effect out. */
    fun newSession() = audio.generateAudioSessionId()

    override fun on(session: Int): Effect = Dynamics(session)
}

private class Dynamics(session: Int) : Effect {
    private val config = DynamicsProcessing.Config.Builder(
        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
        CHANNELS,
        true, VOICE.size,
        true, SOFTEN.size,
        false, 0,
        true,
    ).build()
    // VLC puts one of its own on its sound, with 0, and never uses it. The higher number is in charge.
    private val effect = DynamicsProcessing(if (BuiltInVlc.there) 1 else 0, session, config)

    init {
        // Another app, such as an equaliser of the unit, can hold on to it. Then nothing we set would be heard.
        if (!effect.hasControl()) {
            effect.release()
            error("No control over the effect")
        }
    }

    override fun set(clearerVoices: Boolean, softenLoud: Boolean) {
        VOICE.forEachIndexed { i, (upTo, gain) ->
            effect.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, upTo, if (clearerVoices) gain else 0f))
        }
        SOFTEN.forEachIndexed { i, upTo ->
            val band = if (softenLoud) {
                DynamicsProcessing.MbcBand(true, upTo, 8f, 200f, 4f, -32f, 6f, -90f, 1f, 0f, 7f)
            } else {
                DynamicsProcessing.MbcBand(true, upTo, 8f, 200f, 1f, 0f, 0f, -90f, 1f, 0f, 0f)
            }
            effect.setMbcBandAllChannelsTo(i, band)
        }
        effect.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
        effect.enabled = clearerVoices || softenLoud
    }

    override fun release() = effect.release()

    private companion object {
        const val CHANNELS = 2

        /** Up to which Hz, and how many dB. */
        val VOICE = listOf(120f to -6f, 300f to -3f, 1_000f to 1f, 4_000f to 5f, 8_000f to 2f, 20_000f to -1f)
        val SOFTEN = listOf(250f, 4_000f, 20_000f)
    }
}
