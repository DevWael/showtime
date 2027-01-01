package app.showtime.motion

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.ui.FilmFlight
import app.showtime.core.ui.LocalFilmFlight
import app.showtime.core.ui.ShowtimeTheme
import app.showtime.player.FakeFilm
import app.showtime.player.cosmosState
import app.showtime.player.screen.PlayerScreen
import app.showtime.testing.FakeAppGraph
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The player says when its film is there, so that the picture of the card does not go too early. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class FirstPictureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun thePlayerSaysWhenItsFilmIsThere() {
        val graph = FakeAppGraph(compose.activity)
        val film = FakeFilm(cosmosState().copy(visible = false))
        val flight = FilmFlight()
        flight.waits = true
        compose.setContent {
            CompositionLocalProvider(LocalAppGraph provides graph, LocalFilmFlight provides flight) {
                ShowtimeTheme(day = false, rightHand = false) { PlayerScreen(film, surface = { _, _, _ -> }) }
            }
        }
        compose.waitForIdle()
        assertFalse(flight.shown)
        film.film.update { it.copy(visible = true) }
        compose.waitForIdle()
        assertTrue(flight.shown)
    }
}
