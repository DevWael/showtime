package app.showtime.core

import android.app.Application
import android.graphics.Bitmap
import android.provider.Settings
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import app.showtime.ShowtimeApp
import app.showtime.MainActivity
import app.showtime.R
import app.showtime.core.data.Thumbnails
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.model.DriverSide
import app.showtime.core.model.Video
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.nav.ShowtimeRoot
import app.showtime.core.nav.isDay
import app.showtime.core.ui.DesignCanvas
import app.showtime.core.ui.ShowtimeTheme
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LevelSlider
import app.showtime.core.ui.TapGuard
import app.showtime.core.ui.blockTouch
import app.showtime.core.ui.guardTaps
import app.showtime.core.ui.keepShortFades
import app.showtime.core.ui.rememberPoster
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeSettings
import app.showtime.testing.FreshCompose
import app.showtime.testing.Samples
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** The real app, started on the oldest and the newest Android there is a test picture for. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ShowtimeApp::class, sdk = [29, 33, 36], qualifiers = "w1280dp-h720dp-land-mdpi")
class StartTest {
    @get:Rule(order = 0) val fresh = FreshCompose()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun startsGoesAboutAndComesBack() {
        // A first start: nothing is allowed yet and there are no films, so the app opens with its welcome.
        val graph = (compose.activity.application as ShowtimeApp).graph
        compose.waitUntil(20_000) { graph.navigator.stack.value.last().destination == Destination.Welcome }
        runBlocking { graph.settings.update { it.copy(welcomed = true) } }
        compose.runOnUiThread { graph.navigator.back() }
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty() }
        // The start picture takes every touch until it has faded.
        compose.waitUntil(20_000) { compose.onAllNodes(hasContentDescription("Showtime")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Settings").performClick()
        compose.waitForIdle()
        assertEquals(Destination.Settings(), graph.navigator.stack.value.last().destination)

        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertEquals(Destination.Settings(), graph.navigator.stack.value.last().destination)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, graph.navigator.stack.value.size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class RootTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun rightHandDrivePutsTheMenuOnTheRight() {
        val graph = FakeAppGraph(compose.activity)
        graph.settings = FakeSettings(AppSettings(driverSide = DriverSide.RIGHT, dayNight = DayNight.DAY))
        compose.setContent { ShowtimeRoot(graph) }
        assertTrue(compose.onNodeWithText("Library").getUnclippedBoundsInRoot().left > 1100.dp)
        compose.onNodeWithContentDescription("Up next, 3 films").assertExists()
    }

    @Test
    fun theBrightnessPickedIsTheWindowsBrightness() {
        val graph = FakeAppGraph(compose.activity)
        compose.setContent { ShowtimeRoot(graph) }
        fun now() = compose.runOnIdle { compose.activity.window.attributes.screenBrightness }
        assertEquals("the unit's own", -1f, now(), 0f)
        graph.settings.settings.value = AppSettings(brightness = 62)
        assertEquals(0.62f, now(), 0.001f)
        graph.settings.settings.value = AppSettings(brightness = 0)
        assertTrue("never black", now() > 0f)
        graph.settings.settings.value = AppSettings()
        assertEquals(-1f, now(), 0f)
    }

    @Test
    fun theStartPictureGoesOnceTheSettingsAreThere() {
        val graph = FakeAppGraph(compose.activity)
        graph.settings.loaded.value = false
        compose.setContent { ShowtimeRoot(graph) }
        compose.onNodeWithContentDescription("Showtime").assertExists()
        compose.onNodeWithText("Library").assertDoesNotExist()
        graph.settings.loaded.value = true
        compose.waitUntil(3_000) {
            compose.onAllNodes(hasContentDescription("Showtime")).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Library").assertExists()
    }

    @Test
    fun aFilmCoversThePageAndBackUncoversIt() {
        val graph = FakeAppGraph(compose.activity)
        compose.setContent { ShowtimeRoot(graph) }
        compose.runOnUiThread { graph.navigator.go(Destination.Player(1)) }
        compose.onAllNodesWithText("Library").assertCountEquals(0)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Library").assertExists()
        compose.onNode(hasText("Player")).assertDoesNotExist()
    }

    private fun middleOf(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.center

    private fun letTheTapGuardPass() = ShadowSystemClock.advanceBy(Duration.ofSeconds(1))

    private val FakeAppGraph.here get() = navigator.stack.value.map { it.destination }

    @Test
    fun aPageUnderTheFilmGetsNoTap() {
        val graph = FakeAppGraph(compose.activity)
        compose.setContent { ShowtimeRoot(graph) }
        compose.waitForIdle()
        val library = middleOf("Library")
        compose.runOnUiThread { graph.navigator.go(Destination.Player(1)) }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { click(library) }
        compose.waitForIdle()
        assertEquals(listOf(Destination.Home, Destination.Player(1)), graph.here)

        // The film's own button does.
        val back = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { click(back) }
        compose.waitForIdle()
        assertEquals(listOf<Destination>(Destination.Home), graph.here)
        compose.onRoot().performTouchInput { click(library) }
        compose.waitForIdle()
        assertEquals(listOf(Destination.Home, Destination.Library()), graph.here)
    }

    @Test
    fun aFingerThatIsDownWhenTheFilmOpensOrClosesPressesNothing() {
        val graph = FakeAppGraph(compose.activity)
        compose.setContent { ShowtimeRoot(graph) }
        compose.waitForIdle()
        val library = middleOf("Library")
        compose.onRoot().performTouchInput { down(library) }
        compose.runOnUiThread { graph.navigator.go(Destination.Player(1)) }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf(Destination.Home, Destination.Player(1)), graph.here)

        letTheTapGuardPass()
        compose.onRoot().performTouchInput { down(library) }
        compose.runOnUiThread { graph.navigator.back() }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(listOf<Destination>(Destination.Home), graph.here)
        letTheTapGuardPass()
        compose.onRoot().performTouchInput { click(library) }
        compose.waitForIdle()
        assertEquals("the next tap counts", listOf(Destination.Home, Destination.Library()), graph.here)
    }

    @Test
    fun theStartPictureTakesNoTapForWhatIsUnderIt() {
        val graph = FakeAppGraph(compose.activity)
        val ready = MutableStateFlow(false)
        graph.moreModules = listOf(object : FeatureModule {
            override val readyForHome = ready
        })
        compose.mainClock.autoAdvance = false
        compose.setContent { ShowtimeRoot(graph) }
        compose.mainClock.advanceTimeByFrame()
        val library = middleOf("Library")
        compose.onNodeWithContentDescription("Showtime").assertExists()
        compose.onRoot().performTouchInput { click(library) }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithContentDescription("Showtime").assertExists()
        assertEquals(listOf<Destination>(Destination.Home), graph.here)

        ready.value = true
        compose.mainClock.autoAdvance = true
        compose.waitUntil(3_000) {
            compose.onAllNodes(hasContentDescription("Showtime")).fetchSemanticsNodes().isEmpty()
        }
        compose.onRoot().performTouchInput { click(library) }
        compose.waitForIdle()
        assertEquals(listOf(Destination.Home, Destination.Library()), graph.here)
    }

    @Test
    fun whatLiesOverTheFilmGetsItsTap() {
        val graph = FakeAppGraph(compose.activity)
        var presses = 0
        graph.moreModules = listOf(object : FeatureModule {
            @Composable
            override fun Overlay() = IconButton(R.drawable.ic_close, "over it", { presses++ })
        })
        compose.setContent { ShowtimeRoot(graph) }
        compose.onNodeWithContentDescription("over it").performClick()
        compose.runOnUiThread { graph.navigator.go(Destination.Player(1)) }
        letTheTapGuardPass()
        compose.onNodeWithContentDescription("over it").performClick()
        compose.waitForIdle()
        assertEquals(2, presses)
        assertEquals(listOf(Destination.Home, Destination.Player(1)), graph.here)
    }

    @Test
    fun anotherFilmNeverShowsThePictureOfTheOneBefore() {
        val graph = FakeAppGraph(compose.activity)
        val second = CompletableDeferred<Unit>()
        graph.thumbnails = object : Thumbnails {
            override suspend fun poster(v: Video, widthPx: Int): Bitmap? {
                if (v.id == Samples.tears.id) second.await()
                return Bitmap.createBitmap(widthPx, 10, Bitmap.Config.ARGB_8888)
            }

            override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? = null
        }
        var film by mutableStateOf(Samples.sintel)
        val seen = mutableListOf<Pair<Long, Boolean>>()
        compose.setContent {
            CompositionLocalProvider(LocalAppGraph provides graph) {
                val now = film
                val picture = rememberPoster(now, 100.dp)
                SideEffect { seen += now.id to (picture != null) }
            }
        }
        compose.waitUntil(3_000) { seen.lastOrNull() == Samples.sintel.id to true }
        film = Samples.tears
        compose.waitForIdle()
        assertEquals(setOf(Samples.tears.id to false), seen.filter { it.first == Samples.tears.id }.toSet())
        second.complete(Unit)
        compose.waitUntil(3_000) { seen.last() == Samples.tears.id to true }
    }

    @Test
    fun theAnimationWatchEndsWithItsScreen() {
        val resolver = shadowOf(compose.activity.contentResolver)
        fun watching() = resolver.getContentObservers(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
        ).size
        val before = watching()
        compose.runOnUiThread {
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry(this)
            }
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            View(compose.activity).keepShortFades(owner.lifecycle)
            assertEquals(before + 1, watching())
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            assertEquals(before, watching())
        }
    }

    @Test
    fun aDoubleTapDoesNotPressWhatComesUnderIt() {
        var now = 10_000L
        val guard = TapGuard { now }
        var second by mutableStateOf(false)
        var presses = 0
        compose.setContent {
            ShowtimeTheme {
                DesignCanvas(Modifier.guardTaps(guard)) {
                    if (second) IconButton(R.drawable.ic_delete, "two", { presses++ })
                    else IconButton(R.drawable.ic_play, "one", { second = true; guard.viewChanged() })
                }
            }
        }
        compose.onNodeWithContentDescription("one").performClick()
        now += 100
        compose.onNodeWithContentDescription("two").performClick()
        compose.waitForIdle()
        assertEquals(0, presses)
        now += 400
        compose.onNodeWithContentDescription("two").performClick()
        compose.waitForIdle()
        assertEquals(1, presses)
    }

    @Test
    fun aSliderFollowsTheFinger() {
        var level by mutableIntStateOf(50)
        var done = 0
        compose.setContent {
            ShowtimeTheme(rightHand = true) {
                Box(Modifier.size(600.dp, 88.dp)) { LevelSlider(level, { level = it }, "Volume", onDone = { done++ }) }
            }
        }
        compose.onNode(hasContentDescription("Volume")).performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals(100, level)
        assertEquals(1, done)
    }

    @Test
    fun aSliderThatGetsCoveredLetsGoOfTheFinger() {
        var level by mutableIntStateOf(50)
        var covered by mutableStateOf(false)
        var done = 0
        compose.setContent {
            ShowtimeTheme {
                Box(Modifier.size(600.dp, 88.dp).blockTouch(covered)) {
                    LevelSlider(level, { level = it }, "Volume", onDone = { done++ })
                }
            }
        }
        val slider = compose.onNode(hasContentDescription("Volume"))
        slider.performTouchInput { down(center) }
        val before = compose.runOnIdle { level }
        covered = true
        compose.waitForIdle()
        slider.performTouchInput { moveTo(centerRight) }
        covered = false
        compose.waitForIdle()
        slider.performTouchInput { moveTo(centerLeft); up() }
        compose.waitForIdle()
        assertEquals(before, level)
        assertEquals(1, done)
    }

    @Test
    fun dayAndNight() {
        assertTrue(AppSettings(dayNight = DayNight.AUTO).isDay(systemIsNight = false))
        assertTrue(!AppSettings(dayNight = DayNight.AUTO).isDay(systemIsNight = true))
        assertTrue(AppSettings(dayNight = DayNight.DAY).isDay(systemIsNight = true))
    }
}
