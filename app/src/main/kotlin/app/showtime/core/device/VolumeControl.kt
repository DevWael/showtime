package app.showtime.core.device

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/** 0 to 100 over the unit's music volume. */
interface VolumeControl {
    /** False when the unit keeps its volume fixed. Then leave the slider and Mute out. */
    val supported: Boolean
    val level: StateFlow<Int>
    val muted: StateFlow<Boolean>

    /** Anything above 0 also turns the sound back on. */
    fun set(level: Int)
    fun setMuted(muted: Boolean)

    /** Reads the unit again, for when the app comes back to the front. */
    fun refresh()
}

/** Units count their volume in steps, often 15 or 40. People see 0 to 100. */
data class VolumeSteps(val min: Int, val max: Int) {
    private val span = (max - min).coerceAtLeast(1)
    fun levelOf(step: Int): Int = ((step - min).coerceIn(0, span) * 100f / span).roundToInt()

    /** Only 0 is silent: a level above it gives at least one step. */
    fun stepOf(level: Int): Int {
        val wanted = level.coerceIn(0, 100)
        if (wanted == 0) return min
        return min + (wanted * span / 100f).roundToInt().coerceIn(1, span)
    }

    /** The level to show: what was asked for while it still fits the unit's step, so a slider does not jump about. */
    fun shown(step: Int, asked: Int?): Int = asked?.takeIf { stepOf(it) == step } ?: levelOf(step)
}

class SystemVolumeControl(context: Context) : VolumeControl {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val steps = VolumeSteps(audio.getStreamMinVolume(STREAM), audio.getStreamMaxVolume(STREAM))
    private var asked: Int? = null

    override val supported = !audio.isVolumeFixed
    override val level = MutableStateFlow(readLevel())
    override val muted = MutableStateFlow(audio.isStreamMute(STREAM))

    init {
        // The unit's own knob changes the volume behind our back; the system notes it in its settings.
        context.contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refresh()
            },
        )
    }

    override fun set(level: Int) {
        attempt {
            if (level > 0 && audio.isStreamMute(STREAM)) audio.adjustStreamVolume(STREAM, AudioManager.ADJUST_UNMUTE, 0)
            audio.setStreamVolume(STREAM, steps.stepOf(level), 0)
            asked = level.coerceIn(0, 100)
        }
    }

    override fun setMuted(muted: Boolean) = attempt {
        audio.adjustStreamVolume(STREAM, if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0)
    }

    override fun refresh() {
        muted.value = audio.isStreamMute(STREAM)
        if (!muted.value) {
            level.value = readLevel()
            // Someone turned the knob: what was asked for here no longer counts, least of all a 0 at the next mute.
            if (level.value != asked) asked = null
        } else if (asked == 0) {
            // Android mutes a stream that is set to 0.
            level.value = 0
        }
        // Any other muted stream reads as 0 too. Keep the level it goes back to.
    }

    private fun readLevel() = steps.shown(audio.getStreamVolume(STREAM), asked)

    private inline fun attempt(change: () -> Unit) {
        try {
            change()
        } catch (_: SecurityException) {
            // "Do not disturb" can forbid it. What is shown stays true to the unit.
        }
        refresh()
    }

    private companion object {
        const val STREAM = AudioManager.STREAM_MUSIC
    }
}
