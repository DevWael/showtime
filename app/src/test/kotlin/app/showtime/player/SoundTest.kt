package app.showtime.player

import android.media.AudioManager
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.model.AppSettings
import app.showtime.core.model.Seats
import app.showtime.player.sound.Effect
import app.showtime.player.sound.FilmSound
import app.showtime.player.sound.ProbedVoiceEffects
import app.showtime.testing.FakeSeatAudio
import app.showtime.testing.FakeVoiceEffects
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [29, 33, 36])
class SoundTest {
    private val context: android.content.Context = ApplicationProvider.getApplicationContext()
    private val effects = RecordedEffects()
    private val seats = FakeSeatAudio()
    private val player by lazy { ExoPlayer.Builder(context).build() }
    private val on = AppSettings(clearerVoices = true)

    private fun sound(supported: Boolean = true) = FilmSound(FakeVoiceEffects(supported, supported), effects) { seats }

    private fun idle() = repeat(20) {
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        Thread.sleep(1)
    }

    @After
    fun release() = player.release()

    @Test
    fun `a unit that fails at any step has no such controls`() {
        fun probed(probe: () -> Effect) = ProbedVoiceEffects(probe).let { it.clearerVoicesSupported to it.softenLoudSupported }
        assertEquals(false to false, probed { throw UnsupportedOperationException() })
        assertEquals(false to false, probed { throw NoClassDefFoundError() })
        var released = false
        assertEquals(
            false to false,
            probed {
                object : Effect {
                    override fun set(clearerVoices: Boolean, softenLoud: Boolean) = throw IllegalStateException()
                    override fun release() { released = true }
                }
            },
        )
        assertTrue("What was made is let go again", released)
        assertEquals(true to true, probed { RecordedEffects().on(1) })
    }

    @Test
    fun `asking the real unit never throws`() {
        ProbedVoiceEffects.of(context.getSystemService(AudioManager::class.java)).clearerVoicesSupported
    }

    @Test
    fun `no effect while both are off`() {
        val s = sound()
        s.follow(player)
        idle()
        assertEquals(0, effects.all.size)
        s.apply(on)
        assertEquals(RecordedEffects.One(player.audioSessionId, clearer = true), effects.all.single())
        s.apply(AppSettings(softenLoudScenes = true))
        assertEquals(RecordedEffects.One(player.audioSessionId, soften = true), effects.all.single())
        s.apply(AppSettings())
        assertTrue(effects.all.single().released)
    }

    @Test
    fun `another audio session gets an effect of its own`() {
        val s = sound()
        s.apply(on)
        s.follow(player)
        idle()
        val first = effects.all.last()
        player.audioSessionId = first.session + 100
        idle()
        assertTrue(first.released)
        assertEquals(RecordedEffects.One(first.session + 100, clearer = true), effects.all.last())
        s.letGo()
        assertTrue(effects.all.all { it.released })
    }

    @Test
    fun `an effect that breaks leaves the film alone, and may work again later`() {
        val s = sound()
        s.apply(on)
        effects.fails = true
        s.follow(player)
        idle()
        assertEquals(0, effects.all.size)
        effects.fails = false
        s.apply(on.copy(softenLoudScenes = true))
        assertFalse(effects.all.single().released)
        effects.fails = true
        s.apply(on)
        assertTrue(effects.all.single().released)
    }

    @Test
    fun `what the unit cannot do is not tried`() {
        val s = sound(supported = false)
        s.apply(on)
        s.follow(player)
        idle()
        assertEquals(0, effects.all.size)
    }

    @Test
    fun `seats are set for the film, and only where there are any`() {
        val s = sound()
        s.apply(AppSettings(seats = Seats.BACK))
        assertNull(seats.seats)
        s.follow(player)
        assertEquals(Seats.BACK, seats.seats)
        s.apply(AppSettings(seats = Seats.DRIVER))
        assertEquals(Seats.DRIVER, seats.seats)

        val none = FakeSeatAudio(supported = false)
        FilmSound(FakeVoiceEffects(), effects) { none }.run { apply(AppSettings(seats = Seats.BACK)); follow(player) }
        assertNull(none.seats)
    }
}
