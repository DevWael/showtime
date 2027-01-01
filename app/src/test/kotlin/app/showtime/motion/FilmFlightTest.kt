package app.showtime.motion

import android.app.Application
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.model.DriverSide
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.core.nav.ShowtimeRoot
import app.showtime.core.ui.FilmFlight
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeSettings
import app.showtime.testing.Samples
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** The film grows out of its card and goes back into it, on a clock that stands still between the steps. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class FilmFlightTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var graph: FakeAppGraph
    private val flight: FilmFlight get() = graph.filmBounds.flight!!
    private val here get() = graph.navigator.stack.value.map { it.destination }

    private var width by mutableIntStateOf(1280)
    private var there by mutableStateOf(true)

    private fun start(settings: AppSettings = AppSettings(), reduced: Boolean = false, first: FakeAppGraph.() -> Unit = {}) {
        graph = FakeAppGraph(compose.activity).also(first)
        graph.settings = FakeSettings(settings)
        if (reduced) switchAnimationsOff()
        compose.setContent { Box(Modifier.requiredSize(width.dp, 720.dp)) { if (there) ShowtimeRoot(graph) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun switchAnimationsOff() {
        val resolver = compose.activity.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        resolver.notifyChange(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), null)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** In steps of one frame, 16 ms. */
    private fun pass(ms: Int) {
        compose.mainClock.advanceTimeBy(ms.toLong())
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms.toLong()))
    }

    /** One frame to notice, one to begin. */
    private fun go(d: Destination) = compose.runOnUiThread { graph.navigator.go(d) }.also { pass(32) }
    private fun back() = compose.runOnUiThread { graph.navigator.back() }.also { pass(32) }

    private fun settle() {
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun parts(f: FilmFlight = flight) =
        listOf(f.film, f.backdrop, f.title, f.shade, f.frame, f.page, f.pageFade, f.controls, f.subtitle).map { it.value }

    private fun atRest(inFilm: Boolean) {
        settle()
        assertEquals(List(9) { if (inFilm) 1f else 0f }, parts())
        assertNull(flight.flying)
        assertEquals(if (inFilm) 1f else 0f, flight.player, 0f)
        assertEquals(1f, flight.filmThere, 0f)
        assertEquals(!inFilm, flight.playerGone)
    }

    private fun picture(name: String) = compose.onRoot().captureRoboImage("build/screens/Motion-$name.png")

    @Test
    fun homeGrowsIntoTheFilmAndBack() {
        start(AppSettings(dayNight = DayNight.NIGHT)) // As in the strips of the design.
        compose.onNodeWithText("Resume").performClick()
        pass(32)
        assertEquals(0f, flight.flying!!, 0.01f)
        pass(96)
        assertEquals("words first", 1f, flight.title.value, 0f)
        assertTrue("the film has set off", flight.flying!! in 0.01f..0.5f)
        assertTrue("the dusk goes after them", flight.backdrop.value in 0.2f..0.5f)
        assertTrue("menu and cards leave: ${parts()}", flight.pageFade.value > 0.6f && flight.page.value in 0.3f..0.95f)
        picture("open-100")
        pass(96)
        assertEquals(1f, flight.page.value, 0f)
        assertTrue("controls follow", flight.controls.value in 0.01f..0.95f)
        picture("open-200")
        pass(96)
        assertTrue(flight.subtitle.value in 0.01f..0.5f)
        picture("open-300")
        atRest(inFilm = true)
        assertEquals(Destination.Player(1), here.last())

        back()
        assertEquals(1f, flight.flying!!, 0.01f)
        pass(96)
        assertEquals("menu and cards wait", 1f, flight.pageFade.value, 0f)
        assertEquals("and the black behind the film stays for them", 1f, flight.backdrop.value, 0f)
        picture("close-100")
        pass(96)
        assertTrue(flight.pageFade.value < 1f && flight.controls.value == 0f && flight.title.value == 1f)
        pass(64)
        picture("close-250")
        pass(32)
        assertTrue("the shade comes before the words", flight.shade.value < 1f && flight.title.value == 1f)
        pass(112)
        picture("close-400")
        atRest(inFilm = false)
        compose.onNodeWithText("Resume").assertExists()
    }

    @Test
    fun aTapHalfWayTurnsEverythingRoundWhereItIs() {
        start()
        compose.onNodeWithContentDescription("Play Sintel").performClick()
        pass(200)
        val before = parts()
        assertTrue(before[0] in 0.3f..0.95f)
        compose.runOnUiThread { graph.navigator.back() }
        pass(16)
        parts().zip(before).forEach { (now, then) -> assertEquals(then, now, 0.25f) }
        pass(64)
        assertNotNull("still the same picture", flight.flying)
        go(Destination.Player(Samples.sintel.id))
        assertNotNull(flight.flying)
        atRest(inFilm = true)
        back()
        atRest(inFilm = false)
    }

    @Test
    fun anotherFilmGoesBackToItsOwnCardAndOneWithoutACardFades() {
        start()
        compose.onNodeWithContentDescription("Play Sintel").performClick()
        settle()
        go(Destination.Player(Samples.tears.id))
        settle()
        back()
        assertNotNull("Tears of Steel has a card at Home", flight.flying)
        atRest(inFilm = false)

        go(Destination.Player(Samples.valley.id))
        assertNull("no card of it here", flight.flying)
        assertEquals("the page stays as it is", 0f, flight.page.value, 0f)
        atRest(inFilm = true)
        back()
        assertNull(flight.flying)
        pass(64)
        assertTrue(flight.player in 0.2f..0.8f)
        pass(80)
        assertTrue("gone in 120 ms", flight.playerGone)
        atRest(inFilm = false)
    }

    @Test
    fun withReducedMotionNothingMoves() {
        start(reduced = true)
        for (film in listOf(Samples.cosmos, Samples.sintel)) {
            go(Destination.Player(film.id))
            pass(64)
            assertNull(flight.flying)
            assertEquals(0f, flight.page.value, 0f)
            assertTrue(flight.player in 0.2f..0.8f)
            atRest(inFilm = true)
            back()
            pass(64)
            assertTrue(flight.player in 0.2f..0.8f)
            assertEquals(0f, flight.page.value, 0f)
            atRest(inFilm = false)
        }
    }

    @Test
    fun rightHandAndSmallScreen() {
        org.robolectric.RuntimeEnvironment.setQualifiers("w1024dp-h600dp-land-mdpi")
        start(AppSettings(driverSide = DriverSide.RIGHT))
        compose.onNodeWithText("Resume").performClick()
        pass(112)
        picture("open-100-small-right")
        atRest(inFilm = true)
        back()
        pass(240)
        picture("close-270-small-right")
        atRest(inFilm = false)
    }

    /** Until the film has something to show, the picture of the card stays. */
    @Test
    fun thePictureWaitsForTheFilm() {
        start { filmAtOnce = false }
        flight.playerLetsThrough = true
        go(Destination.Player(Samples.cosmos.id))
        pass(900)
        assertEquals(1f, flight.flying!!, 0f)
        assertEquals(0f, flight.filmThere, 0f)
        assertEquals(1f, flight.controls.value, 0f)
        compose.runOnUiThread { flight.filmShown() }
        atRest(inFilm = true)
        back()
        assertEquals("the film makes way for its picture at once", 0f, flight.filmThere, 0f)
        atRest(inFilm = false)

        // A film that never shows anything keeps nobody waiting.
        go(Destination.Player(Samples.cosmos.id))
        pass(4_000)
        atRest(inFilm = true)
    }

    @Test
    fun aPageTakesTapsOnceItIsSeenAndOnlyOnce() {
        start()
        val library = compose.onNodeWithText("Library").fetchSemanticsNode().boundsInRoot.center
        val resume = compose.onNodeWithText("Resume").fetchSemanticsNode().boundsInRoot.center
        go(Destination.Player(Samples.cosmos.id))
        pass(48)
        tap(library)
        assertEquals("leaving", listOf(Destination.Home, Destination.Player(1)), here)
        settle()

        back()
        pass(32)
        tap(library)
        assertEquals("not seen yet", listOf<Destination>(Destination.Home), here)
        pass(160)
        tap(resume)
        assertEquals("its words are not there yet", listOf<Destination>(Destination.Home), here)
        tap(library)
        assertEquals("already seen, while the film is still on its way", listOf(Destination.Home, Destination.Library()), here)
        tap(library)
        atRest(inFilm = false)
        assertEquals(2, here.size)
    }

    /** The film can take a while. Its player is there all the same, over the picture of the card. */
    @Test
    fun theControlsAreThereBeforeTheFilm() {
        start { filmAtOnce = false }
        val at = Offset(70f, 50f) // The player's own Back.
        go(Destination.Player(Samples.cosmos.id))
        pass(64)
        tap(at)
        assertEquals("not seen yet", 2, here.size)
        pass(500)
        assertEquals("the picture of the card is what there is to see", 0f, flight.filmThere, 0f)
        assertEquals(1f, flight.flying!!, 0f)
        assertEquals(1f, flight.controlsSeen, 0f)
        tap(at)
        assertEquals("and Back can be used", 1, here.size)

        // Opened again on the way back: the film starts anew, and is waited for anew.
        pass(64)
        go(Destination.Player(Samples.cosmos.id))
        pass(900)
        assertEquals(0f, flight.filmThere, 0f)
        compose.runOnUiThread { flight.filmShown(); Snapshot.sendApplyNotifications() }
        pass(32)
        pass(32)
        assertTrue(flight.filmThere in 0.1f..0.9f)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        pass(32)
        assertEquals(1, here.size)
        pass(32)
        go(Destination.Player(Samples.cosmos.id))
        pass(900)
        assertEquals("a picture from before does not count", 0f, flight.filmThere, 0f)
    }

    @Test
    fun anotherPageHalfWayFadesWhatIsInTheAir() {
        start()
        go(Destination.Player(Samples.cosmos.id))
        pass(200)
        assertEquals(1f, flight.pageFade.value, 0f)
        compose.runOnUiThread { graph.navigator.replace(Destination.CantPlay(1, CantPlayReason.DAMAGED)) }
        pass(32)
        pass(48)
        assertTrue("fading back: ${parts()}", flight.pageFade.value in 0.1f..0.9f && flight.pictureSeen in 0.1f..0.9f)
        atRest(inFilm = false)

        compose.runOnUiThread { graph.navigator.go(Destination.Film(1)) }
        settle()
        go(Destination.Player(Samples.cosmos.id))
        settle()
        back()
        pass(32)
        back()
        pass(32)
        assertNotNull(flight.flying)
        assertTrue("picture and player fade: ${flight.player}", flight.pictureSeen in 0.1f..0.9f && flight.player in 0.05f..0.9f)
        pass(128)
        assertTrue(flight.playerGone)
        atRest(inFilm = false)
    }

    @Test
    fun homeKeepsItsPlaceUntilTheFilmHasLanded() {
        start()
        compose.onNodeWithContentDescription("Play Sintel").performClick()
        settle()
        back()
        // The place reached is saved now, which makes this the big film.
        graph.videos.films.update { all -> all.map { if (it.id == Samples.sintel.id) it.copy(lastPlayedAt = Long.MAX_VALUE) else it } }
        pass(200)
        assertNotNull(flight.flying)
        compose.onNodeWithContentDescription("Play Sintel").assertExists()
        atRest(inFilm = false)
        compose.onNodeWithContentDescription("Play Sintel").assertDoesNotExist()
        compose.onNodeWithContentDescription("Play Cosmos Laundromat").assertExists()
    }

    @Test
    fun theFilmSetsOffFromTheWholeCardAlsoWhilePressed() {
        start()
        compose.runOnUiThread { graph.navigator.go(Destination.Film(Samples.sintel.id)) }
        settle()
        val play = compose.onAllNodes(hasContentDescription("Play Sintel", substring = true)).onFirst()
        val whole = play.fetchSemanticsNode().boundsInRoot
        play.performTouchInput { down(center) }
        pass(200)
        assertTrue("it is pressed", play.fetchSemanticsNode().boundsInRoot.width < whole.width - 5)
        go(Destination.Player(Samples.sintel.id))
        pass(64)
        val from = flight.start!!
        assertEquals(whole.left, from.left, 1f)
        assertEquals(whole.width, from.width, 1f)
    }

    @Test
    fun anotherSizeAndNoAnimationsHalfWay() {
        start()
        compose.onNodeWithContentDescription("Play Sintel").performClick()
        pass(200)
        width = 1400
        settle()
        atRest(inFilm = true)
        back()
        pass(200)
        width = 1280
        pass(32)
        picture("close-other-size")
        val there = flight.at!!
        assertTrue("$there", there.right < 1280 && there.width > 0)
        switchAnimationsOff()
        pass(16)
        assertNotNull("what has begun is brought to its end", flight.flying)
        atRest(inFilm = false)
        go(Destination.Player(Samples.sintel.id))
        pass(64)
        assertNull("and from then on nothing flies", flight.flying)
        atRest(inFilm = true)
    }

    @Test
    fun theAppCanStartInAFilm() {
        start { navigator.go(Destination.Player(Samples.cosmos.id)) }
        atRest(inFilm = true)
        back()
        assertNotNull(flight.flying)
        atRest(inFilm = false)

        // The graph outlives the window.
        there = false
        settle()
        assertNull(graph.filmBounds.flight)
    }

    @Test
    fun withTheDriverOnTheRightTheMenuGoesRight() {
        start(AppSettings(driverSide = DriverSide.RIGHT))
        val menu = compose.onNodeWithText("Library")
        val at = menu.fetchSemanticsNode().boundsInRoot.left
        go(Destination.Player(Samples.cosmos.id))
        settle()
        back()
        pass(160)
        val now = menu.fetchSemanticsNode().boundsInRoot.left
        assertTrue("$at, now $now", now - at in 1f..71f)
        atRest(inFilm = false)
        assertEquals(at, menu.fetchSemanticsNode().boundsInRoot.left, 0f)
    }

    private fun tap(at: Offset) {
        compose.onRoot().performTouchInput { click(at) }
        pass(16)
    }
}
