@file:OptIn(UnstableApi::class)

package app.showtime.player

import android.content.Context
import android.content.Intent
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Looper
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.model.PictureColours
import app.showtime.core.nav.Destination
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.ui.DesignCanvas
import app.showtime.core.ui.LocalFilmBounds
import app.showtime.core.ui.ShowtimeTheme
import app.showtime.player.film.FilmSession
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeVideoStore
import java.time.Duration
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val LENGTH = 40_000L

/** The module as the app has it: the real player, and the real view for the film. Only Android's decoders are pretend. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class RealDeviceTest {
    @get:Rule(order = 0)
    val decoders: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val graph = FakeAppGraph(context)
    private val module = PlayerModule(graph)
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))
    private val session get() = module.session as FilmSession
    private val state get() = session.state.value

    @Before
    fun begin() {
        val film = RealPlayer.film(1, FilmKinds.mp4(LENGTH, "isom"), LENGTH, "a.mp4")
        graph.videos = FakeVideoStore(listOf(film))
        graph.queue = FakeQueue(emptyList(), listOf(film))
        module.onAppStart()
        module.onForeground()
    }

    @After
    fun end() {
        module.onBackground()
        graph.scope.cancel()
    }

    private fun run(ms: Long) = repeat((ms / 20).toInt()) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        Thread.sleep(1)
    }

    private fun until(what: String, done: () -> Boolean) {
        repeat(1_000) {
            if (done()) return
            run(20)
        }
        error("Waited in vain until $what: $state, ${graph.navigator.stack.value.last()}")
    }

    private fun plays() {
        graph.navigator.go(Destination.Player(1))
        until("it plays") { state.playing && state.positionMs > 2_000 }
    }

    private fun stored() = graph.videos.films.value.single().positionMs

    private fun stopped() {
        run(100)
        assertFalse("Paused", state.playing)
        val at = state.positionMs
        assertTrue("The place is kept: ${stored()} of $at", stored() in at - 600..at + 600)
        run(1_000)
        assertTrue("And it stands still: ${state.positionMs} after $at", state.positionMs in at..at + 250)
    }

    // ---- The player

    @Test
    fun `another app that takes the sound pauses the film`() {
        plays()
        val asked = audio.lastAudioFocusRequest
        assertNotNull("Nobody asked for the sound", asked)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN, asked.durationHint)
        val listener = asked.listener ?: asked.audioFocusRequest.let {
            AudioFocusRequest::class.java.getMethod("getOnAudioFocusChangeListener").invoke(it) as AudioManager.OnAudioFocusChangeListener
        }
        listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        stopped()
    }

    @Test
    fun `headphones that come out pause the film`() {
        plays()
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        stopped()
    }

    @Test
    fun `leaving the app closes the player, coming back opens it again`() {
        plays()
        val at = state.positionMs
        module.onBackground()
        run(100)
        assertNull("The player is closed", session.player.value)
        assertFalse(state.playing)
        assertNotNull("The sound goes to others", audio.lastAbandonedAudioFocusRequest ?: audio.lastAbandonedAudioFocusListener)
        run(1_000)
        assertTrue("${state.positionMs}", state.positionMs in at - 100..at + 100)
        assertTrue(stored() in at - 600..at + 600)
        module.onForeground()
        run(500)
        assertFalse("Stay paused is the setting", state.playing)
        assertEquals(Destination.Player(1), graph.navigator.stack.value.last().destination)
    }

    // ---- The view

    private fun view(v: View = compose.activity.window.decorView): TextureView? =
        v as? TextureView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { view(g.getChildAt(it)) } }

    private fun show() = compose.setContent {
        CompositionLocalProvider(LocalAppGraph provides graph, LocalFilmBounds provides graph.filmBounds) {
            ShowtimeTheme(day = false, rightHand = false, reducedMotion = false) { DesignCanvas { module.Player(Destination.Player(1)) } }
        }
    }

    @Test
    fun `the film is drawn on the view on screen`() {
        show()
        plays()
        compose.waitForIdle()
        val listener = view()!!.surfaceTextureListener
        assertNotNull("The view belongs to no player", listener)
        assertFalse(session.film.value.visible)
        listener!!.onSurfaceTextureAvailable(SurfaceTexture(0), 1280, 533)
        until("the first picture is there") { session.film.value.visible }
    }

    @Test
    fun `Vivid gives the view stronger colours, Natural takes them away`() {
        show()
        plays()
        fun paint(): Paint? {
            compose.waitForIdle()
            return View::class.java.getDeclaredField("mLayerPaint").apply { isAccessible = true }.get(view()) as Paint?
        }
        assertNull(paint()?.colorFilter)
        graph.settings.settings.value = graph.settings.settings.value.copy(colours = PictureColours.VIVID)
        run(40)
        val filter = paint()?.colorFilter as ColorMatrixColorFilter
        val matrix = ColorMatrix().also { ColorMatrixColorFilter::class.java.getMethod("getColorMatrix", ColorMatrix::class.java).invoke(filter, it) }.array
        assertTrue("Red gets more of itself: ${matrix[0]}", matrix[0] > 1.1f)
        assertTrue("and less of green: ${matrix[1]}", matrix[1] < 0f)
        graph.settings.settings.value = graph.settings.settings.value.copy(colours = PictureColours.entries.first { it != PictureColours.VIVID })
        run(40)
        assertNull(paint()?.colorFilter)
    }
}
