package app.showtime.player.vlc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Shares the loudspeakers with navigation, calls and other apps. ExoPlayer does this by itself; for VLC the app has to.
 * Main thread only.
 */
class SoundFocus(private val context: Context) {
    interface Listener {
        /** Another app plays now. It stays away until the viewer wants it back. */
        fun lost()

        /** A call, or a voice that will not be talked over. [back] follows. */
        fun lostForNow()
        fun quieter()
        fun back()

        /** The headphones came out, or the phone that carried the sound went away. */
        fun unplugged()
    }

    private val audio = context.getSystemService(AudioManager::class.java)
    private var listener: Listener? = null
    private var has = false

    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(ATTRIBUTES)
        .setOnAudioFocusChangeListener({ change -> changed(change) }, Handler(Looper.getMainLooper()))
        .build()

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            listener?.unplugged()
        }
    }

    fun follow(l: Listener) {
        if (listener == null) context.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        listener = l
    }

    /** False when Android says no, for instance during a call. */
    fun take(): Boolean {
        if (!has) has = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return has
    }

    fun drop() {
        audio.abandonAudioFocusRequest(request)
        has = false
    }

    fun end() {
        drop()
        if (listener != null) context.unregisterReceiver(noisy)
        listener = null
    }

    private fun changed(change: Int) {
        val to = listener ?: return
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                drop()
                to.lost()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                has = false
                to.lostForNow()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> to.quieter()
            AudioManager.AUDIOFOCUS_GAIN -> {
                has = true
                to.back()
            }
        }
    }

    private companion object {
        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()
    }
}
