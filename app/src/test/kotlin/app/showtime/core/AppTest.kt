package app.showtime.core

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import app.showtime.ShowtimeApp
import app.showtime.MainActivity
import app.showtime.R
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.model.DriverSide
import app.showtime.core.nav.Destination
import app.showtime.core.nav.ShowtimeRoot
import app.showtime.core.nav.isDay
import app.showtime.core.ui.DesignCanvas
import app.showtime.core.ui.ShowtimeTheme
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LevelSlider
import app.showtime.core.ui.TapGuard
import app.showtime.core.ui.guardTaps
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real app, started on the oldest and the newest Android there is a test picture for. */
@RunWith(RobolectricTestRunner::class)
@Config(application = ShowtimeApp::class, sdk = [29, 33, 36], qualifiers = "w1280dp-h720dp-land-mdpi")
class StartTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun startsGoesAboutAndComesBack() {
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Library").fetchSemanticsNodes().isNotEmpty() }
        val graph = (compose.activity.application as ShowtimeApp).graph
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
    fun dayAndNight() {
        assertTrue(AppSettings(dayNight = DayNight.AUTO).isDay(systemIsNight = false))
        assertTrue(!AppSettings(dayNight = DayNight.AUTO).isDay(systemIsNight = true))
        assertTrue(AppSettings(dayNight = DayNight.DAY).isDay(systemIsNight = true))
    }
}
