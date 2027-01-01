package app.showtime.screens

import app.showtime.core.ui.StartScreen
import app.showtime.testing.ScreenTest
import org.junit.Test

class StartScreens : ScreenTest() {
    @Test fun start() = screenTest("Splash", mostDifferent = 1.0) { StartScreen() }
    @Test fun small() = screenTest("Splash-small", compact = true) { StartScreen() }

    /** Without animations it is all there at once. */
    @Test
    fun still() {
        compose.mainClock.autoAdvance = false
        screenTest("Splash-still", reducedMotion = true) { StartScreen() }
    }

    @Test
    fun lightingUp() {
        compose.mainClock.autoAdvance = false
        screenTest("Splash-at-200ms", before = { compose.mainClock.advanceTimeBy(200) }) { StartScreen() }
    }
}
