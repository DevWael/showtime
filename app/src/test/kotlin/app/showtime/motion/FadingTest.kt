package app.showtime.motion

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.showtime.core.ui.Fading
import app.showtime.core.ui.press
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Menu, settings and list changes: the old fades out below, the new one is on top and is the only one to tap. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class FadingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun onlyWhatArrivesTakesTaps() {
        var place by mutableStateOf("a")
        val taps = mutableListOf<String>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Fading(place, Modifier.fillMaxSize()) { here ->
                Box(Modifier.fillMaxSize()) {
                    // The second place has nothing in its lower half.
                    val size = if (here == "a") Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(300.dp)
                    Box(size.press({ taps += here }, 0.dp, here))
                }
            }
        }
        fun tap(y: Float) {
            compose.onRoot().performTouchInput { click(Offset(600f, y)) }
            compose.mainClock.advanceTimeBy(16)
        }
        fun go(to: String) {
            compose.runOnUiThread { place = to }
            compose.mainClock.advanceTimeBy(48)
        }
        compose.mainClock.advanceTimeBy(200)
        tap(100f)
        go("b")
        tap(100f)
        tap(600f) // Where the page that leaves still has its button.
        assertEquals(listOf("a", "b"), taps)
        // Straight back, while that one was still leaving.
        go("a")
        tap(100f)
        tap(600f)
        assertEquals(listOf("a", "b", "a", "a"), taps)
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithContentDescription("b").assertDoesNotExist()
        tap(600f)
        assertEquals(5, taps.size)
    }
}
