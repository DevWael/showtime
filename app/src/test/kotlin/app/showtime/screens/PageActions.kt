package app.showtime.screens

import android.Manifest
import android.app.Application
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.model.DriverSide
import app.showtime.core.model.PictureColours
import app.showtime.core.model.PictureFit
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.RepeatMode
import app.showtime.core.model.Seats
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.SubtitleBackground
import app.showtime.core.model.SubtitleSize
import app.showtime.core.model.SubtitlesOn
import app.showtime.core.model.VoiceState
import app.showtime.core.model.WhenCarStarts
import app.showtime.core.nav.Destination
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.nav.SettingsPage
import app.showtime.core.ui.DesignCanvas
import app.showtime.core.ui.LocalFilmBounds
import app.showtime.core.ui.ShowtimeTheme
import app.showtime.testing.FakeEjector
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeRecentSearches
import app.showtime.testing.FakeSeatAudio
import app.showtime.testing.FakeSpokenLines
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.FakeVoiceEffects
import app.showtime.testing.FakeVoiceInput
import app.showtime.testing.FakeVolumeControl
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What a tap does on the pages of Up next, Search, Settings and Voice. */
abstract class PageActions : ScreenTest() {
    protected val here get() = graph.navigator.stack.value.last().destination
    protected val settings get() = graph.settings.settings.value

    protected fun show(still: Boolean = false, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(1f, 1f), LocalAppGraph provides graph, LocalFilmBounds provides graph.filmBounds,
        ) {
            ShowtimeTheme(day = false, rightHand = false, reducedMotion = still) {
                Box(Modifier.size(1280.dp, 720.dp)) { DesignCanvas(content = content) }
            }
        }
    }

    protected fun tap(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    protected fun tapOn(description: String) {
        compose.onNodeWithContentDescription(description).performClick()
        compose.waitForIdle()
    }

    protected fun sees(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    protected fun gone(text: String) = compose.onAllNodesWithText(text).assertCountEquals(0)
}

class SettingsActions : PageActions() {
    private fun page(page: SettingsPage) = show { graph.modules.settings.Settings(Destination.Settings(page)) }
    private fun slide(name: String, to: Float) {
        compose.onNodeWithContentDescription(name).performSemanticsAction(SemanticsActions.SetProgress) { set -> assertTrue(set(to)) }
        compose.waitForIdle()
    }

    @Test fun car() {
        page(SettingsPage.CAR)
        tap("Driver on\nthe right")
        tap("Start playing")
        tap("Night")
        assertEquals(DriverSide.RIGHT, settings.driverSide)
        assertEquals(WhenCarStarts.START_PLAYING, settings.whenCarStarts)
        assertEquals(DayNight.NIGHT, settings.dayNight)
    }

    @Test fun picture() {
        page(SettingsPage.PICTURE)
        assertNull("looking changes nothing", settings.brightness)
        slide("Brightness", 30f)
        tap("Fill\nscreen")
        tap("Vivid")
        tap("Dim at night")
        tap("Dim when paused")
        assertEquals(
            AppSettings(
                brightness = 30, fit = PictureFit.FILL_SCREEN, colours = PictureColours.VIVID, dimAtNight = false, dimWhenPaused = false,
            ),
            settings,
        )
    }

    @Test fun sound() {
        page(SettingsPage.SOUND)
        slide("Volume", 80f)
        assertEquals(80, graph.volume.level.value)
        tapOn("Mute")
        assertTrue(graph.volume.muted.value)
        tapOn("Turn the sound back on")
        assertEquals(80, graph.volume.level.value)
        tap("Back seats")
        assertEquals(Seats.BACK, settings.seats)
        assertEquals(Seats.BACK, graph.seatAudio.seats)
        tap("Clearer voices")
        tap("Soften loud scenes")
        assertTrue(settings.clearerVoices && settings.softenLoudScenes)
        tap("Language to try first")
        assertEquals(Destination.Settings(SettingsPage.SOUND_LANGUAGE), here)
    }

    @Test fun whatTheUnitCannotDoIsLeftOut() {
        graph.volume = FakeVolumeControl(supported = false)
        graph.seatAudio = FakeSeatAudio(false)
        graph.voiceEffects = FakeVoiceEffects(false, false)
        page(SettingsPage.SOUND)
        for (text in listOf("Play sound for", "Back seats", "Clearer voices", "Soften loud scenes")) gone(text)
        compose.onAllNodesWithContentDescription("Volume").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Mute").assertCountEquals(0)
        compose.onNodeWithText("Language to try first").assertIsDisplayed()
    }

    @Test fun language() {
        graph.navigator.go(Destination.Settings(SettingsPage.SOUND))
        graph.navigator.go(Destination.Settings(SettingsPage.SOUND_LANGUAGE))
        page(SettingsPage.SOUND_LANGUAGE)
        tap("Italiano")
        assertEquals("it", settings.audioLanguage)
        tap("The film’s own language")
        assertNull(settings.audioLanguage)
        tapOn("Back to sound settings")
        assertEquals(listOf(Destination.Home, Destination.Settings(SettingsPage.SOUND)), graph.navigator.stack.value.map { it.destination })
    }

    @Test fun subtitles() {
        page(SettingsPage.SUBTITLES)
        tap("When I ask")
        tap("None")
        tapOn("Larger text")
        compose.onNodeWithText("Large").assertIsDisplayed()
        tapOn("Larger text")
        assertEquals(SubtitlesOn.WHEN_I_ASK, settings.subtitlesOn)
        assertEquals(SubtitleBackground.NONE, settings.subtitleBackground)
        assertEquals(SubtitleSize.VERY_LARGE, settings.subtitleSize)
    }

    @Test fun ejecting() {
        page(SettingsPage.STORAGE)
        compose.onAllNodesWithContentDescription("Eject the tablet").assertCountEquals(0)
        compose.onAllNodesWithText("Eject", useUnmergedTree = true).assertCountEquals(2)
        tapOn("Eject the USB drive")
        assertEquals(listOf(Samples.usb.id), graph.player.released)
        assertEquals(listOf(Samples.usb.id), graph.ejector.unmounted)
        compose.onNodeWithText("Safe to take out.", substring = true, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun noEjectWhereItCannotBeDone() {
        graph.ejector = FakeEjector(canUnmount = false, hasStorageSettings = false)
        page(SettingsPage.STORAGE)
        compose.onAllNodesWithText("Eject", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test fun openingTheUnitsPageIsNotSafeYet() {
        graph.ejector = FakeEjector(canUnmount = false)
        page(SettingsPage.STORAGE)
        tapOn("Eject the USB drive")
        assertEquals(listOf(Samples.usb.id), graph.player.released)
        assertEquals(1, graph.ejector.openedSettings)
        compose.onAllNodesWithText("Safe to take out.", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }
}

class QueueActions : PageActions() {
    private val waiting get() = graph.queue.entries.value.map { it.video.title }

    private fun openPanel(still: Boolean = false) {
        graph.queue = FakeQueue(
            listOf(Samples.spring, Samples.coffee, Samples.sintel).mapIndexed { i, film -> QueueEntry(i + 1L, film) },
        )
        show(still) { graph.modules.queue.UpNextPanel(Modifier) }
    }

    @Test fun panel() {
        openPanel()
        tap("Play one after another")
        assertEquals(false, settings.playOneAfterAnother)
        tap("Repeat")
        assertEquals(RepeatMode.ALL, settings.repeat)
        tapOn("Move Spring down")
        assertEquals(listOf("Coffee Run", "Spring", "Sintel"), waiting)
        tapOn("Play Sintel")
        assertEquals(Destination.Player(Samples.sintel.id), here)
        assertEquals(listOf("Coffee Run", "Spring"), waiting)
    }

    @Test fun undoTwo() {
        openPanel(still = true)
        compose.mainClock.autoAdvance = false
        for (title in listOf("Coffee Run", "Spring")) {
            compose.onNodeWithContentDescription("Take $title off the list").performClick()
            compose.mainClock.advanceTimeBy(500)
        }
        assertEquals(listOf("Sintel"), waiting)
        for (title in listOf("Spring", "Coffee Run")) {
            compose.onNodeWithContentDescription("Put $title back").performClick()
            compose.mainClock.advanceTimeBy(500)
        }
        assertEquals(listOf("Spring", "Coffee Run", "Sintel"), waiting)
    }

    @Test fun playAllStartsWithTheFirstThatIsIn() {
        graph.queue = FakeQueue(listOf(QueueEntry(1, Samples.spring.copy(available = false)), QueueEntry(2, Samples.coffee)))
        show { graph.modules.queue.Queue() }
        tap("Play all")
        assertEquals(Destination.Player(Samples.coffee.id), here)
        assertEquals(listOf("Spring"), waiting)
    }

    @Test fun filmOnADriveThatIsOut() {
        graph.queue = FakeQueue(listOf(QueueEntry(1, Samples.spring.copy(available = false)), QueueEntry(2, Samples.coffee)))
        show { graph.modules.queue.Queue() }
        tap("Spring")
        assertTrue("$here", here is Destination.Unplugged)
        assertEquals(2, waiting.size)
    }

    @Test fun nothingWaiting() {
        graph.queue = FakeQueue(emptyList())
        show { graph.modules.queue.Queue() }
        gone("Play all")
        tap("Find a film")
        assertTrue("$here", here is Destination.Library)
    }
}

class SearchActions : PageActions() {
    private fun page(words: String = "") = show { graph.modules.search.Search(Destination.Search(words)) }
    private val lines = listOf(SpokenLine(2, 457_000, "These are dragon lands, Sintel."))

    @Test fun aLinePlaysFromThere() {
        graph.spokenLines = FakeSpokenLines(lines)
        page("dragon")
        sees("1 line in your films")
        tapOn("Play Sintel from 7:37. These are dragon lands, Sintel.")
        assertEquals(Destination.Player(2, 457_000), here)
        assertEquals("dragon", graph.recentSearches.recent.value.first())
    }

    @Test fun aLineOnADriveThatIsOut() {
        graph.videos = FakeVideoStore(Samples.films.map { it.copy(available = false) })
        graph.spokenLines = FakeSpokenLines(lines)
        page("dragon")
        sees("1 line in your films")
        tap("These are dragon lands, Sintel.")
        assertTrue("$here", here is Destination.Unplugged)
    }

    @Test fun pictureAndTheRestOfAFilm() {
        page("sintel")
        sees("1 film")
        tap("Sintel")
        assertEquals(Destination.Film(2), here)
        tapOn("Play Sintel")
        assertEquals(Destination.Player(2), here)
    }

    @Test fun typing() {
        page()
        compose.onNodeWithContentDescription("Search titles and spoken lines").performTextInput("SPRÍNG")
        sees("1 film")
        assertEquals("not for each letter", listOf("franck", "sintel", "lake at dusk"), graph.recentSearches.recent.value)
        compose.onNodeWithContentDescription("Search titles and spoken lines").performImeAction()
        compose.waitForIdle()
        assertEquals("SPRÍNG", graph.recentSearches.recent.value.first())
        tapOn("Clear search")
        sees("You looked for")
    }

    @Test fun wordsFromBefore() {
        page()
        tap("sintel")
        sees("1 film")
    }

    @Test fun clearList() {
        graph.recentSearches = FakeRecentSearches(listOf("franck"))
        page()
        tap("Clear list")
        gone("franck")
        gone("You looked for")
        gone("Clear list")
    }

    @Test fun signsAreJustSigns() {
        page("100% \"_*")
        sees("Browse the library")
    }

    @Test fun sayIt() {
        page()
        tap("Say it")
        assertEquals(Destination.Listening, here)
    }

    @Test fun noVoiceService() {
        graph.voice = FakeVoiceInput(available = false)
        page()
        gone("Say it")
    }
}

class VoiceActions : PageActions() {
    private val app get() = shadowOf(context as Application)
    private fun page() = show { graph.modules.voice.Listening() }
    private fun allow() = app.grantPermissions(Manifest.permission.RECORD_AUDIO)
    @Suppress("DEPRECATION")
    private fun answer(yes: Boolean) {
        val asked = shadowOf(compose.activity).lastRequestedPermission
        compose.runOnUiThread {
            compose.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(if (yes) 0 else -1))
        }
        compose.waitForIdle()
    }

    @Test fun asksAndThenListens() {
        page()
        compose.waitForIdle()
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO), shadowOf(compose.activity).lastRequestedPermission.requestedPermissions.toList())
        assertEquals("not before the answer", VoiceState.Idle, graph.voice.state.value)
        allow()
        answer(true)
        assertEquals(VoiceState.Listening(), graph.voice.state.value)
    }

    @Test fun refused() {
        page()
        compose.waitForIdle()
        answer(false)
        assertEquals(VoiceState.Idle, graph.voice.state.value)
        compose.onNodeWithText("The microphone is off").assertIsDisplayed()
        tap("Open settings")
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app.nextStartedActivity.action)
    }

    @Test fun heardGoesIntoSearch() {
        allow()
        graph.navigator.go(Destination.Search(""))
        graph.navigator.go(Destination.Listening)
        page()
        graph.voice.state.value = VoiceState.Heard("sintel")
        compose.waitUntil(5_000) { here == Destination.Search("sintel") }
        assertEquals(2, graph.navigator.stack.value.size)
    }

    @Test fun cancel() {
        allow()
        graph.navigator.go(Destination.Search(""))
        graph.navigator.go(Destination.Listening)
        page()
        tap("Cancel")
        assertEquals(Destination.Search(""), here)
    }

    @Test fun again() {
        allow()
        page()
        graph.voice.state.value = VoiceState.NothingHeard
        tap("Try again")
        assertEquals(VoiceState.Listening(), graph.voice.state.value)
    }
}
