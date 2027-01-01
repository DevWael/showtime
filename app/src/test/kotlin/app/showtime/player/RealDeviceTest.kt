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
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.model.PictureColours
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.Video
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
    private lateinit var films: List<Video>
    private val session get() = module.session as FilmSession
    private val state get() = session.state.value

    @Before
    fun begin() {
        films = listOf(1L, 2L).map { RealPlayer.film(it, FilmKinds.mp4(LENGTH, "isom"), LENGTH, "$it.mp4") }
        graph.videos = FakeVideoStore(films)
        graph.queue = FakeQueue(emptyList(), films)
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

    private fun stored() = graph.videos.films.value.first().positionMs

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

    // ---- Up next and the film, from the tap to the sound

    private val waiting get() = graph.queue.entries.value.map { it.video.id }
    private val place get() = session.player.value?.currentPosition ?: -1

    private fun upNext(vararg ids: Long) {
        graph.queue.entries.value = ids.mapIndexed { i, id -> QueueEntry(i + 1L, films.single { it.id == id }) }
        show()
        plays()
        compose.onNodeWithText("Up next").performClick()
        compose.waitForIdle()
    }

    private fun jump(ms: Long) {
        compose.runOnUiThread { session.seekTo(ms) }
        until("it plays there") { state.playing && place > ms }
    }

    @Test
    fun `the film that plays, tapped there, starts again each time, and then another film plays`() {
        upNext(1, 1, 2)
        for (left in listOf(listOf(1L, 2L), listOf(2L))) {
            jump(20_000)
            compose.onAllNodesWithContentDescription("Play Film 1").onFirst().performClick()
            until("it starts again") { place in 1..3_000 }
            run(300)
            assertTrue(state.playing)
            assertTrue("saved ${stored()}", stored() < 3_500)
            assertEquals(left, waiting)
            assertEquals(2, graph.navigator.stack.value.size)
        }
        compose.onNodeWithContentDescription("Play Film 2").performClick()
        until("the other one plays") { state.videoId == 2L && state.playing && place > 500 }
        assertEquals(emptyList<Long>(), waiting)
    }

    @Test
    fun `a paused film tapped there starts again too`() {
        upNext(1)
        jump(20_000)
        compose.runOnUiThread { session.pause() }
        run(100)
        compose.onNodeWithContentDescription("Play Film 1").performClick()
        until("it starts again") { state.playing && place in 1..3_000 }
    }

    @Test
    fun `what is switched there counts at the end of the film`() {
        upNext(2)
        compose.onNodeWithText("Play one after another").performClick()
        jump(LENGTH - 1_000)
        until("it is over") { session.film.value.ending != null }
        compose.waitForIdle()
        assertNull("It waits for a tap", session.film.value.ending!!.seconds)
        compose.runOnUiThread { graph.navigator.replace(Destination.Player(1, 0)) }
        until("it plays") { state.playing && place in 1..3_000 }
        compose.waitForIdle()
        compose.onNodeWithText("Up next").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Repeat").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Repeat").performClick()
        jump(LENGTH - 1_000)
        until("the same film again") { state.playing && place in 1..3_000 }
        assertEquals(1L, state.videoId)
        assertEquals(listOf(2L), waiting)
    }

    @Test
    fun `a film taken off and put back is the next one`() {
        upNext(2)
        compose.onNodeWithContentDescription("Take Film 2 off the list").performClick()
        compose.waitForIdle()
        assertEquals(emptyList<Long>(), waiting)
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        jump(LENGTH - 1_000)
        until("it is over") { session.film.value.ending != null }
        assertEquals(2L, session.film.value.ending!!.next.id)
    }
}
