package app.showtime.core.device

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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

    /** Turning the sound on always gives sound: after a drag to 0 it goes back to the level before that drag. */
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

/**
 * The level from before the sound was dragged to 0. A drag is a run of [VolumeControl.set] calls that follow each other
 * closely, so what counts is the level when the run began, not the 1 just before the 0.
 */
class LevelBefore(private val now: () -> Long = SystemClock::uptimeMillis) {
    private var lastAt: Long? = null
    private var level: Int? = null

    /** Call before each change, with the level shown until then. */
    fun changing(shown: Int) {
        val at = now()
        val begins = lastAt.let { it == null || at - it > PAUSE_MS }
        if (begins && shown > 0) level = shown
        lastAt = at
    }

    /** The unit's own knob was turned: an older level says nothing any more. */
    fun forget() {
        level = null
    }

    /** What to turn the sound on at, when it would be 0 otherwise. */
    fun orDefault(): Int {
        lastAt = null
        return level ?: DEFAULT
    }

    companion object {
        const val DEFAULT = 20
        private const val PAUSE_MS = 1_000L
    }
}

class SystemVolumeControl(context: Context, now: () -> Long = SystemClock::uptimeMillis) : VolumeControl {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val steps = VolumeSteps(audio.getStreamMinVolume(STREAM), audio.getStreamMaxVolume(STREAM))
    private var asked: Int? = null
    private val before = LevelBefore(now)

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
        before.changing(this.level.value)
        change(level)
    }

    private fun change(level: Int) = attempt {
        if (level > 0 && audio.isStreamMute(STREAM)) audio.adjustStreamVolume(STREAM, AudioManager.ADJUST_UNMUTE, 0)
        audio.setStreamVolume(STREAM, steps.stepOf(level), 0)
        asked = level.coerceIn(0, 100)
    }

    override fun setMuted(muted: Boolean) {
        attempt {
            audio.adjustStreamVolume(STREAM, if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE, 0)
        }
        // A stream that was set to 0 is still at 0 once it is unmuted.
        if (!muted && audio.getStreamVolume(STREAM) <= steps.min) change(before.orDefault())
    }

    override fun refresh() {
        muted.value = audio.isStreamMute(STREAM)
        if (!muted.value) {
            level.value = readLevel()
            // Someone turned the knob: what was asked for here no longer counts, least of all a 0 at the next mute.
            if (level.value != asked) {
                asked = null
                before.forget()
            }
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
