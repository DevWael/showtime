package app.showtime.core.device

import android.content.Context
import android.content.Intent
import android.provider.Settings
import app.showtime.core.model.PlayerState
import app.showtime.core.model.Seats
import app.showtime.core.model.VoiceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// What the head unit may or may not be able to do. A screen asks first and leaves the control out when the answer is no.

/** Steers the sound to some of the seats. Android has no way for a normal app to do this, so a unit must offer it. */
interface SeatAudio {
    val supported: Boolean
    fun playFor(seats: Seats)
}

object NoSeatAudio : SeatAudio {
    override val supported = false
    override fun playFor(seats: Seats) = Unit
}

/** Takes a drive out safely. */
interface Ejector {
    /** False means: stop playback, close files, then [openStorageSettings]. */
    val canUnmount: Boolean

    /** True when the drive may be pulled out. */
    suspend fun unmount(volumeId: String): Boolean

    /** True when the unit has such a page. Without it and without [canUnmount], leave Eject out. */
    val hasStorageSettings: Boolean
    fun openStorageSettings()
}

/** What an app without system rights can do. */
class SettingsEjector(private val context: Context) : Ejector {
    private val page = Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    override val canUnmount = false
    override suspend fun unmount(volumeId: String) = false
    override val hasStorageSettings get() = page.resolveActivity(context.packageManager) != null
    override fun openStorageSettings() {
        if (hasStorageSettings) context.startActivity(page)
    }
}

/** Made by the voice package. */
interface VoiceInput {
    val available: Boolean
    val state: StateFlow<VoiceState>

    /** How loud it is while listening, 0 to 1. */
    val loudness: StateFlow<Float> get() = Silence
    fun start()
    fun cancel()
}

private val Silence: StateFlow<Float> = MutableStateFlow(0f)

object NoVoiceInput : VoiceInput {
    override val available = false
    override val state: StateFlow<VoiceState> = MutableStateFlow(VoiceState.Idle)
    override fun start() = Unit
    override fun cancel() = Unit
}

/** Made by the player package. */
interface VoiceEffects {
    val clearerVoicesSupported: Boolean
    val softenLoudSupported: Boolean
}

object NoVoiceEffects : VoiceEffects {
    override val clearerVoicesSupported = false
    override val softenLoudSupported = false
}

/** Made by the player package. */
interface PlayerSession {
    val state: StateFlow<PlayerState>

    /** Stops and closes files when the film playing is on this drive. */
    fun releaseVolume(volumeId: String)
}

object NoPlayerSession : PlayerSession {
    override val state: StateFlow<PlayerState> = MutableStateFlow(PlayerState())
    override fun releaseVolume(volumeId: String) = Unit
}
