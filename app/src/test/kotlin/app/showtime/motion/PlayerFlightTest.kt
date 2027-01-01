package app.showtime.motion

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.ShowtimeRoot
import app.showtime.core.ui.FilmFlight
import app.showtime.player.cosmosState
import app.showtime.player.film.Ending
import app.showtime.player.film.FilmControl
import app.showtime.player.film.FilmState
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeSettings
import app.showtime.testing.Samples
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** From Home into the real player screen and back, with a film that is only said to play. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class PlayerFlightTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val folder = TemporaryFolder()
    private lateinit var graph: FakeAppGraph
    private val flight: FilmFlight get() = graph.filmBounds.flight!!
    private val here get() = graph.navigator.stack.value.map { it.destination }

    @Suppress("UNCHECKED_CAST")
    private val film get() = (graph.modules.player.session as FilmControl).film as MutableStateFlow<FilmState>

    private fun start(settings: AppSettings = AppSettings(dayNight = DayNight.NIGHT, dimAtNight = false), modules: List<FeatureModule> = emptyList()) {
        graph = FakeAppGraph(compose.activity)
        graph.moreModules = modules
        graph.filmAtOnce = false
        graph.settings = FakeSettings(settings)
        film.value = cosmosState().copy(visible = false)
        compose.setContent { ShowtimeRoot(graph) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun pass(ms: Int) {
        compose.waitForIdle()
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms.toLong()))
        compose.mainClock.advanceTimeBy(ms.toLong())
        compose.waitForIdle()
    }

    private fun open() = compose.onNodeWithText("Resume").performClick().also { pass(32) }
    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }.also { pass(32) }
    private fun tap(x: Float, y: Float) = compose.onRoot().performTouchInput { click(Offset(x, y)) }.also { pass(16) }
    private fun isThere(name: String) = compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty()
    private fun picture(name: String) = compose.onRoot().captureRoboImage("build/screens/Motion-player-$name.png")
    private fun shot(): Bitmap {
        val file = folder.newFile("${System.nanoTime()}.png")
        compose.onRoot().captureRoboImage(file.path)
        return BitmapFactory.decodeFile(file.path)
    }

    private fun Bitmap.light() = (760..1180 step 20).sumOf { x -> (150..400 step 20).sumOf { y -> getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) } } } / 1e3

    @Test
    fun theControlsSlideInOverThePicture() {
        start()
        open()
        pass(100)
        assertEquals(0f, flight.controlsSeen, 0f)
        assertTrue("not read out yet", !isThere("Pause"))
        picture("open-100")
        // Keys and taps find nothing there.
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        tap(70f, 660f)
        assertTrue(film.value.playing && here.size == 2)
        pass(84)
        assertTrue("${flight.controlsSeen}", flight.controlsSeen in 0.05f..0.99f && isThere("Pause"))
        picture("open-200")
        pass(100)
        picture("open-300")
        pass(300)
        assertEquals("they stand, and the film is not there yet", 0f, flight.filmThere, 0f)
        // It comes straight out of the picture, without a dip into the black.
        film.value = film.value.copy(visible = true)
        pass(48)
        assertTrue(flight.filmThere in 0.05f..0.95f)
        pass(200)
        assertNull(flight.flying)

        // Back from the button, once.
        tap(70f, 50f)
        assertEquals(1, here.size)
        pass(84)
        picture("close-100")
        assertTrue(flight.controlsSeen in 0.05f..0.8f)
        pass(150)
        picture("close-250")
        assertEquals(0f, flight.controlsSeen, 0f)
        pass(150)
        picture("close-400")
        pass(200)
        assertNull(flight.flying)
        assertTrue(flight.playerGone)
        assertEquals(1, here.size)
    }

    @Test
    fun aDialReachesTheButtonsOnceTheyAreSeen() {
        lateinit var inputMode: InputModeManager
        start(modules = listOf(object : FeatureModule {
            @Composable
            override fun Overlay() {
                inputMode = LocalInputModeManager.current
            }
        }))
        compose.runOnUiThread { inputMode.requestInputMode(InputMode.Keyboard) }
        open()
        pass(64)
        fun focused() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.first() }
        fun turn() = compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }.also { pass(16) }
        turn()
        turn()
        assertEquals(emptyList<String>(), focused())
        pass(500)
        assertEquals("nothing was waiting", emptyList<String>(), focused())
        turn()
        assertEquals(listOf("Pause"), focused())
    }

    /** They stay five seconds from when they can be seen, also when the film takes its time. */
    @Test
    fun theirTimeBeginsWhenTheyAreThere() {
        start()
        open()
        pass(300)
        pass(4_700)
        assertTrue(isThere("Pause"))
        pass(700)
        assertTrue(!isThere("Pause"))
    }

    @Test
    fun aPausedFilmGetsLighterOnItsWayHome() {
        start()
        open()
        pass(600)
        film.value = film.value.copy(visible = true, playing = false)
        pass(600)
        assertEquals(0.58f, flight.view!!.dim, 0.01f)
        assertEquals("the whole width, in its own shape", 1280f / 536, flight.view!!.place.let { it.width / it.height }, 0.01f)
        back()
        val dark = shot().light()
        pass(350)
        val light = shot().light()
        assertTrue("$dark, $light", dark < light * 0.7)
    }

    @Test
    fun fromASmallFilmBesideAPanelItSetsOffFromThere() {
        start()
        open()
        pass(600)
        film.value = film.value.copy(visible = true)
        pass(300)
        compose.onNodeWithText("Sound").performClick()
        pass(600)
        val small = flight.view!!.place
        assertEquals(656f, small.width, 1f)
        assertEquals(24f, flight.view!!.corner, 0.1f)
        // Back closes the panel, and a second one leaves while that is still on its way.
        back()
        pass(128)
        assertTrue(flight.view!!.place.width in 660f..1279f)
        back()
        assertNotNull(flight.flying)
        pass(600)
        assertEquals(1, here.size)
        assertNull(flight.flying)
        assertTrue(compose.onNodeWithText("Resume").fetchSemanticsNode().boundsInRoot.width > 0)
    }

    @Test
    fun theEndPageFadesAway() {
        start()
        open()
        pass(600)
        film.value = film.value.copy(visible = true)
        pass(300)
        film.value = film.value.copy(playing = false, ending = Ending(Samples.spring, 8))
        pass(600)
        compose.onNodeWithContentDescription("second", substring = true).assertExists()
        compose.runOnUiThread { graph.navigator.back() }
        pass(32)
        assertNull("that film is not to be seen, so it does not fly", flight.flying)
        pass(64)
        assertTrue(flight.player in 0.05f..0.8f)
        pass(200)
        assertTrue(flight.playerGone)
        assertEquals(listOf<Destination>(Destination.Home), here)
    }
}
