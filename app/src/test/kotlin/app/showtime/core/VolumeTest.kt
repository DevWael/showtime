package app.showtime.core

import android.app.Application
import android.content.Context
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.device.SystemVolumeControl
import app.showtime.core.device.VolumeControl
import app.showtime.testing.FakeVolumeControl
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager

/** As Android does it: a stream set to 0 is muted, and a muted stream reads as 0. */
@Implements(AudioManager::class)
class MutingAudio : ShadowAudioManager() {
    @Implementation
    override fun setStreamVolume(streamType: Int, index: Int, flags: Int) {
        super.setStreamVolume(streamType, index, flags)
        setIsStreamMute(streamType, index == 0)
    }

    @Implementation
    override fun getStreamVolume(streamType: Int) = if (isStreamMute(streamType)) 0 else super.getStreamVolume(streamType)
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [MutingAudio::class])
class VolumeTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val unit = SystemVolumeControl(context)
    private val VolumeControl.shown get() = level.value to muted.value

    private fun knob(step: Int) {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
        unit.refresh()
    }

    @Test
    fun downToNothingShowsNothing() {
        for (volume in listOf(unit, FakeVolumeControl())) {
            volume.set(45)
            assertEquals(45 to false, volume.shown)
            volume.set(0)
            assertEquals(0 to true, volume.shown)
            volume.set(30)
            assertEquals(30 to false, volume.shown)
        }
    }

    @Test
    fun muteKeepsTheLevelItGoesBackTo() {
        for (volume in listOf(unit, FakeVolumeControl())) {
            volume.set(45)
            volume.setMuted(true)
            assertEquals(45 to true, volume.shown)
            volume.setMuted(false)
            assertEquals(45 to false, volume.shown)
        }
    }

    @Test
    fun anOldZeroDoesNotCountAtTheNextMute() {
        unit.set(0)
        knob(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        assertEquals(100 to false, unit.shown)
        unit.setMuted(true)
        assertEquals(100 to true, unit.shown)
    }
}
