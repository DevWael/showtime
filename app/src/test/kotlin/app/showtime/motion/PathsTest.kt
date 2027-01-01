package app.showtime.motion

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.showtime.MainActivity
import app.showtime.ShowtimeApp
import app.showtime.core.model.VideoAccess
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.destination
import app.showtime.library.BUILT_IN
import app.showtime.library.TestUnit
import app.showtime.library.mayExplainVideos
import app.showtime.library.videoPermissions
import app.showtime.testing.FreshCompose
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * The real app from end to end, on the oldest Android, on 13 and on the newest one Robolectric has. Only Android's own
 * index of videos and its questions are played by the test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = ShowtimeApp::class, sdk = [29, 33, 36], qualifiers = "w1280dp-h720dp-land-mdpi")
class PathsTest {
    @get:Rule(order = 0) val fresh = FreshCompose()
    @get:Rule(order = 1) val compose = createAndroidComposeRule<MainActivity>()
    private val graph get() = (compose.activity.application as ShowtimeApp).graph
    private val way get() = graph.navigator.stack.value.map { it.destination }
    private lateinit var unit: TestUnit

    @Before
    fun twoFilmsAndNoPermission() {
        unit = TestUnit()
        unit.deny()
        unit.video(BUILT_IN, "Spring.mp4")
        unit.video(BUILT_IN, "Sintel.mp4")
    }

    @After fun close() = unit.close()

    private fun comesTo(vararg places: Destination) {
        try {
            compose.waitUntil(20_000) { way == places.toList() }
        } catch (e: Throwable) {
            throw AssertionError("Waited for ${places.toList()} at $way, scan ${graph.library.scan.value}", e)
        }
        pause()
    }

    /** Past the guard against double taps. */
    private fun pause() {
        compose.waitForIdle()
        SystemClock.sleep(400)
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text).performClick()
        pause()
    }

    /** From another thread, so it can take a moment. */
    private fun theFilmIsThere() {
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription("Play Sintel")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        pause()
    }

    private fun toThePermissionPage() {
        comesTo(Destination.Home, Destination.Welcome)
        tap("Use videos on this tablet")
        comesTo(Destination.Home, Destination.Welcome, Destination.Permission)
    }

    /** What Android does after the tap on a button of its question. */
    @Suppress("DEPRECATION")
    private fun answer(vararg granted: String, to: List<String> = videoPermissions().toList()) {
        val asked = shadowOf(compose.activity).lastRequestedPermission
        // Android clears this with its answer. While it is set, another question is refused.
        ReflectionHelpers.setField(Activity::class.java, compose.activity, "mHasCurrentPermissionsRequest", false)
        assertEquals(to, asked.requestedPermissions.toList())
        shadowOf(compose.activity.application).grantPermissions(*granted)
        compose.runOnUiThread {
            compose.activity.onRequestPermissionsResult(
                asked.requestCode, asked.requestedPermissions,
                asked.requestedPermissions.map { if (it in granted) 0 else -1 }.toIntArray(),
            )
        }
        pause()
    }

    private fun startWithFilms() {
        unit.allow()
        // The storage of the test came after the start of the app, so the drives have to be counted again too.
        graph.library.checkAccess()
        graph.scope.launch { graph.library.rescan() }
        comesTo(Destination.Home)
        compose.waitUntil(20_000) { films().size == 2 }
        pause()
    }

    private fun films() = runBlocking { graph.library.videos(null).first() }.map { it.title }.toSet()

    @Test
    fun noAndThenYesAndThenEveryPage() {
        toThePermissionPage()
        tap("Allow videos")
        shadowOf(compose.activity.packageManager).setShouldShowRequestPermissionRationale(videoPermissions().first(), true)
        assertTrue(compose.activity.mayExplainVideos())
        answer()
        assertEquals("a no changes nothing", Destination.Permission, way.last())
        assertEquals(VideoAccess.NONE, graph.library.access.value)
        tap("Allow videos")
        answer(videoPermissions().first())
        // Through Reading, which goes on by itself.
        comesTo(Destination.Home)
        assertEquals(setOf("Spring", "Sintel"), films())

        for (item in MenuItem.entries - MenuItem.HOME) {
            tap(mapOf(MenuItem.LIBRARY to "Library", MenuItem.UP_NEXT to "Up next", MenuItem.SEARCH to "Search", MenuItem.SETTINGS to "Settings")[item]!!)
            assertEquals(listOf(Destination.Home, item.destination()), way)
            back()
            assertEquals(listOf<Destination>(Destination.Home), way)
        }
    }

    /** As far as the navigator. What the player does from there on belongs in its own tests. */
    @Test
    fun aFilmOpensAndBackReturns() {
        startWithFilms()
        tap("Library")
        theFilmIsThere()
        compose.onNodeWithContentDescription("Play Sintel").performClick()
        val sintel = runBlocking { graph.library.videos(null).first() }.first { it.title == "Sintel" }.id
        comesTo(Destination.Home, Destination.Library(), Destination.Player(sintel))
        compose.onNodeWithContentDescription("Play Sintel").assertDoesNotExist()
        back()
        assertEquals(listOf(Destination.Home, Destination.Library()), way)
        theFilmIsThere()
    }

    @Test
    fun deletingAsksAndroidFirst() {
        startWithFilms()
        tap("Library")
        fun openDelete() {
            theFilmIsThere()
            compose.onNode(hasText("Sintel")).performTouchInput { click(bottomCenter - Offset(40f, 20f)) }
            pause()
            tap("Delete")
            tap("Delete video")
        }
        var before: Any? = null
        /** [does] is what Android does itself before it answers: only after it was asked, never earlier. */
        fun androidSays(yes: Boolean, does: () -> Unit = {}) {
            if (Build.VERSION.SDK_INT < 30) {
                // Android 10 is asked for the permission to write, not for this one film.
                val write = Manifest.permission.WRITE_EXTERNAL_STORAGE
                compose.waitUntil(5_000) {
                    shadowOf(compose.activity).lastRequestedPermission.let { it != null && it !== before && write in it.requestedPermissions }
                }
                before = shadowOf(compose.activity).lastRequestedPermission
                // A person answers: after this "no" Android lets us explain.
                shadowOf(compose.activity.packageManager).setShouldShowRequestPermissionRationale(write, true)
                does()
                return answer(*(if (yes) arrayOf(write) else emptyArray()), to = listOf(write))
            }
            // The library asks from another thread.
            compose.waitUntil(5_000) { shadowOf(compose.activity).lastIntentSenderRequest.let { it != null && it !== before } }
            val asked = shadowOf(compose.activity).lastIntentSenderRequest
            before = asked
            does()
            compose.runOnUiThread {
                @Suppress("DEPRECATION")
                compose.activity.activityResultRegistry.dispatchResult(asked.requestCode, if (yes) Activity.RESULT_OK else Activity.RESULT_CANCELED, null)
            }
            pause()
        }
        openDelete()
        assertTrue(compose.onAllNodesWithText("Deleting…").fetchSemanticsNodes().isNotEmpty())
        androidSays(yes = false)
        assertTrue("back at the film: $way", way.last() is Destination.Film)
        assertEquals(setOf("Spring", "Sintel"), films())
        assertEquals(2, unit.media.rows.size)
        back()

        openDelete()
        // Android 10 lets us delete after the yes. From 11 on it has done so itself by then.
        androidSays(yes = true) {
            if (Build.VERSION.SDK_INT < 30) unit.media.allowDelete = true else unit.media.rows.removeIf { it.name == "Sintel.mp4" }
        }
        comesTo(Destination.Home, Destination.Library())
        assertEquals(setOf("Spring"), films())
        assertEquals(listOf("Spring.mp4"), unit.media.rows.map { it.name })
        assertEquals("createDeleteRequest from 11 on", if (Build.VERSION.SDK_INT < 30) 0 else 2, unit.media.asked)
        compose.onNode(hasContentDescription("Play Sintel")).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36])
    fun onlyTheChosenVideos() {
        unit.media.rows.removeIf { it.name == "Sintel.mp4" }
        toThePermissionPage()
        tap("Allow videos")
        answer(videoPermissions().last())
        comesTo(Destination.Home)
        assertEquals(VideoAccess.SELECTED, graph.library.access.value)
        assertEquals(setOf("Spring"), films())
        tap("Library")
        compose.onNodeWithText("Choose more videos").assertExists()
        assertFalse(compose.activity.isFinishing)
    }
}
