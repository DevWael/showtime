package app.showtime.screens

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import app.showtime.core.ui.Motion
import app.showtime.core.ui.guardTaps
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.model.DriverSide
import app.showtime.core.model.FolderAnswer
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
import app.showtime.settings.inPages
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
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What a tap does on the pages of Up next, Search, Settings and Voice. */
abstract class PageActions : ScreenTest() {
    protected val here get() = graph.navigator.stack.value.last().destination
    protected val settings get() = graph.settings.settings.value

    /** Every tap comes long after the one before, unless a test says otherwise. */
    @Before fun slowTaps() {
        var now = 0L
        graph.tapClock = { now += 1_000; now }
    }

    protected fun show(still: Boolean = false, content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(
            LocalDensity provides Density(1f, 1f), LocalAppGraph provides graph, LocalFilmBounds provides graph.filmBounds,
        ) {
            ShowtimeTheme(day = false, rightHand = false, reducedMotion = still) {
                Box(Modifier.size(1280.dp, 720.dp).testTag("all")) { DesignCanvas(Modifier.guardTaps(graph.tapGuard), content = content) }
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

    /** Taps the same spot [times] times, [apart] milliseconds after each other, as a finger does. */
    protected fun tapFast(description: String, times: Int = 2, apart: Long = 150) {
        var now = 1_000_000L
        graph.tapClock = { now }
        val spot = compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot.center
        repeat(times) {
            compose.onNodeWithTag("all").performTouchInput { click(spot) }
            compose.waitForIdle()
            now += apart
        }
    }

    protected fun sees(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    protected fun gone(text: String) = compose.onAllNodesWithText(text).assertCountEquals(0)
}

/** Whatever Android is asked to open, the viewer comes back with a folder. */
@Composable
internal fun Answered(content: @Composable () -> Unit) {
    val owner = remember {
        object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(Uri.parse("content://folder")))
                }
            }
        }
    }
    CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner, content)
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

    /** Opened the unit's page, came back without having done anything. */
    @Test fun backFromTheUnitsPage() {
        graph.ejector = FakeEjector(canUnmount = false)
        page(SettingsPage.STORAGE)
        tapOn("Eject the USB drive")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.SECONDS)
        pull()
        compose.onAllNodesWithText("No longer in use.").assertCountEquals(0)
        gone("USB drive")
    }

    /** It went while that page was open. Let go of, or pulled out: we cannot know. */
    @Test fun goneWhileInTheUnitsPage() {
        graph.ejector = FakeEjector(canUnmount = false)
        page(SettingsPage.STORAGE)
        tapOn("Eject the USB drive")
        pull()
        compose.onNodeWithText("No longer in use.").assertIsDisplayed()
        compose.onAllNodesWithText("Safe to take out.", substring = true).assertCountEquals(0)
    }

    private fun pull() {
        graph.library.volumes.value = graph.library.volumes.value.map { if (it.id == Samples.usb.id) it.copy(mounted = false) else it }
        compose.waitForIdle()
    }

    @Test fun twoTapsOnEjectAreOne() {
        page(SettingsPage.STORAGE)
        tapFast("Eject the USB drive", times = 3)
        assertEquals(listOf(Samples.usb.id), graph.ejector.unmounted)
    }

    /** The button stays, for whoever comes back without having done it. */
    @Test fun aDoubleTapOpensTheUnitsPageOnce() {
        graph.ejector = FakeEjector(canUnmount = false)
        page(SettingsPage.STORAGE)
        tapFast("Eject the USB drive")
        assertEquals(1, graph.ejector.openedSettings)
    }

    // ---- Two drives of one kind

    private val second = Samples.usb.copy(id = "usb-2")

    @Test fun twoUsbDrivesCanBeToldApart() {
        graph.library.volumes.value = listOf(Samples.usb, second, Samples.tablet)
        page(SettingsPage.STORAGE)
        tapOn("Eject the USB drive 2")
        assertEquals(listOf("usb-2"), graph.ejector.unmounted)
        fun safe(name: String) = compose.onNode(hasText(name) and hasAnySibling(hasText("Safe to take out.")), useUnmergedTree = true)
        safe("USB drive 2").assertIsDisplayed()
        // It is out now, and still goes by its number.
        graph.library.volumes.value = listOf(Samples.usb, second.copy(mounted = false), Samples.tablet)
        compose.waitForIdle()
        safe("USB drive 2").assertIsDisplayed()
        compose.onNodeWithContentDescription("Eject the USB drive").assertIsDisplayed()
    }

    @Test fun theOneThatStaysKeepsItsNumberToo() {
        graph.library.volumes.value = listOf(Samples.usb, second, Samples.tablet)
        page(SettingsPage.STORAGE)
        tapOn("Eject the USB drive")
        graph.library.volumes.value = listOf(Samples.usb.copy(mounted = false), second, Samples.tablet)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Eject the USB drive 2").assertIsDisplayed()
    }

    @Test fun theWrongFolderIsSaidWithTheNumber() {
        graph.library.volumes.value = listOf(Samples.usb, second)
        graph.library.folders.value = setOf(Samples.USB)
        folders(FolderAnswer.OTHER_DRIVE)
        tap(more)
        compose.onNodeWithText("That was somewhere else. Please choose the USB drive 2.").assertIsDisplayed()
    }

    // ---- More films, through a folder

    private val more = "Look for more films"
    private fun folders(answer: FolderAnswer = FolderAnswer.SAVED) {
        graph.library.folderPicker = Intent("pick")
        graph.library.folderAnswer = answer
        show { Answered { graph.modules.settings.Settings(Destination.Settings(SettingsPage.STORAGE)) } }
    }

    @Test fun withoutAPickerNobodyIsSentToOne() {
        page(SettingsPage.STORAGE)
        gone(more)
    }

    @Test fun theRowWaitsForTheSearchThatTellsWhetherAFolderHelps() {
        graph.library.scan.value = app.showtime.core.model.ScanState.Reading(0, null, Samples.USB)
        page(SettingsPage.STORAGE)
        gone(more)
        graph.library.folderPicker = Intent("pick")
        graph.library.scan.value = app.showtime.core.model.ScanState.Done
        compose.waitForIdle()
        compose.onNodeWithText(more).assertExists()
    }

    @Test fun theTabletHasNoSuchRow() {
        graph.library.volumes.value = listOf(Samples.tablet)
        folders()
        gone(more)
    }

    @Test fun theRowGoesOnceAFolderIsOpened() {
        graph.library.volumes.value = listOf(Samples.usb, Samples.tablet)
        folders()
        tap(more)
        assertEquals(listOf<Any?>(Uri.parse("content://folder")), graph.library.foldersUsed)
        gone(more)
        // Taken back in the settings of the unit.
        graph.library.folders.value = emptySet()
        compose.waitForIdle()
        compose.onNodeWithText(more).assertIsDisplayed()
    }

    @Test fun anotherDriveIsSaidAndCanBeTriedAgain() {
        graph.library.volumes.value = listOf(Samples.usb, Samples.tablet)
        folders(FolderAnswer.OTHER_DRIVE)
        val words = "That was somewhere else. Please choose the USB drive."
        gone(words)
        tap(more)
        compose.onNodeWithText(words).assertIsDisplayed()
        graph.library.folderAnswer = FolderAnswer.SAVED
        tap(more)
        gone(words)
        gone(more)
    }

    @Test fun aPageHoldsWhatFits() {
        fun pages(vararg heights: Int) = inPages(heights.toList(), room = 552, gap = 16, turn = 80) { it }
        assertEquals(listOf(listOf(164, 164, 164)), pages(164, 164, 164))
        assertEquals(listOf(listOf(164, 164), listOf(164, 164), listOf(164)), pages(164, 164, 164, 164, 164))
        assertEquals(listOf(listOf(262, 262)), pages(262, 262))
        assertEquals(listOf(listOf(262), listOf(262, 164)), pages(262, 262, 164))
        assertEquals("one that is too large has a page of its own", listOf(listOf(900), listOf(164)), pages(900, 164))
        assertEquals(listOf(emptyList<Int>()), pages())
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

    @Test fun aDoubleTapTakesOffOne() {
        openPanel()
        tapFast("Take Spring off the list")
        assertEquals("the second did not meet Undo", listOf("Coffee Run", "Sintel"), waiting)
    }

    @Test fun aDoubleTapOnUndoTakesNothingOffAgain() {
        openPanel()
        tapOn("Take Spring off the list")
        tapFast("Put Spring back")
        assertEquals(listOf("Spring", "Coffee Run", "Sintel"), waiting)
    }

    @Test fun aDoubleTapMovesOnce() {
        openPanel()
        tapFast("Move Spring down")
        assertEquals("the second did not move it back", listOf("Coffee Run", "Spring", "Sintel"), waiting)
    }

    /** Two taps on purpose, slower than a double tap, are two. */
    @Test fun twoTapsOnPurpose() {
        openPanel()
        tapFast("Take Spring off the list", apart = 400)
        assertEquals("taken off and put back", listOf("Spring", "Coffee Run", "Sintel"), waiting)
        tapFast("Move Spring down", apart = 400)
        assertEquals("the one that came there was moved", listOf("Spring", "Coffee Run", "Sintel"), waiting)
    }

    /** It would carry on where it is, and its place in the list would be gone for nothing. */
    @Test fun theFilmThatIsPlayingStartsAgain() {
        graph.navigator.go(Destination.Player(Samples.spring.id))
        graph.queue = FakeQueue(List(2) { QueueEntry(it + 1L, Samples.spring) })
        show { graph.modules.queue.UpNextPanel(Modifier) }
        val visits = mutableListOf(graph.navigator.stack.value.last().id)
        for (left in listOf(1, 0)) {
            compose.onAllNodesWithContentDescription("Play Spring")[0].performClick()
            compose.waitForIdle()
            assertEquals(Destination.Player(Samples.spring.id, 0), here)
            assertEquals("one is used for each time", left, waiting.size)
            assertEquals("Back does not go through them", 2, graph.navigator.stack.value.size)
            visits += graph.navigator.stack.value.last().id
        }
        assertEquals("a new number each time, the second too", 3, visits.toSet().size)
    }

    @Test fun anotherFilmCarriesOn() {
        graph.navigator.go(Destination.Player(Samples.cosmos.id))
        openPanel()
        tapOn("Play Sintel")
        assertEquals(Destination.Player(Samples.sintel.id), here)
    }

    private fun top(title: String) =
        compose.onNodeWithContentDescription("Play $title").fetchSemanticsNode().boundsInRoot.top

    /** Undo runs out: the strip fades for 120 ms, and then the others close up in 220. */
    @Test fun firstItFadesAndThenTheOthersCloseUp() {
        openPanel()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Take Spring off the list").performClick()
        compose.mainClock.advanceTimeBy(500)
        val before = top("Coffee Run")
        while (compose.onAllNodesWithContentDescription("Put Spring back").fetchSemanticsNodes().isNotEmpty()) {
            assertEquals("it stays as long as Undo does", before, top("Coffee Run"))
            compose.mainClock.advanceTimeByFrame()
        }
        val fade = Motion.RowRemoved.fade.ms.toLong()
        compose.mainClock.advanceTimeBy(fade - 32)
        assertEquals("nothing moves while it fades", before, top("Coffee Run"))
        compose.mainClock.advanceTimeBy(Motion.RowRemoved.close.ms / 2L)
        assertTrue("on its way", top("Coffee Run") < before)
        compose.mainClock.advanceTimeBy(Motion.RowRemoved.close.ms + fade)
        assertEquals("one row up", before - 92, top("Coffee Run"))
    }

    @Test fun withReducedMotionNothingGlides() {
        openPanel(still = true)
        compose.mainClock.autoAdvance = false
        val first = top("Spring")
        compose.onNodeWithContentDescription("Move Spring down").performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(first + 92, top("Spring"))
        assertEquals(first, top("Coffee Run"))
    }

    @Test fun withMotionItGlides() {
        openPanel()
        compose.mainClock.autoAdvance = false
        val first = top("Spring")
        compose.onNodeWithContentDescription("Move Spring down").performClick()
        compose.mainClock.advanceTimeBy(64)
        assertTrue("between the two places", top("Spring") > first && top("Spring") < first + 92)
    }

    @Test fun theArrowsCountFilms() {
        val films = listOf(Samples.spring, Samples.coffee, Samples.sintel, Samples.cosmos, Samples.grandad)
        graph.queue = FakeQueue(films.mapIndexed { i, film -> QueueEntry(i + 1L, film) })
        show { graph.modules.queue.Queue() }
        compose.onNodeWithContentDescription("1 to 3 of 5").assertIsDisplayed()
        tapOn("Take Spring off the list")
        compose.onNodeWithContentDescription("1 to 2 of 4").assertIsDisplayed()
        compose.onNodeWithText("4 films", substring = true).assertIsDisplayed()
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

    /** Opening the microphone is not looking for what was half typed. */
    @Test fun sayItDoesNotKeepWhatWasHalfTyped() {
        page()
        compose.onNodeWithContentDescription("Search titles and spoken lines").performTextInput("fra")
        tap("Say it")
        assertEquals(listOf("franck", "sintel", "lake at dusk"), graph.recentSearches.recent.value)
        assertEquals("but they are there when one comes back", Destination.Search("fra"), graph.navigator.stack.value.let { it[it.size - 2].destination })
    }

    /** Ten films come in above while the viewer is on the second page. */
    @Test fun moreLinesDoNotTurnThePage() {
        fun lines(film: Long, count: Int) = List(count) { SpokenLine(film, it * 60_000L, "dragon $film at $it") }
        graph.spokenLines = FakeSpokenLines(lines(2, 9))
        page("dragon")
        sees("9 lines in your films")
        tapOn("Page down")
        sees("dragon 2 at 3")
        graph.spokenLines.lines = lines(1, 6) + lines(2, 9)
        graph.spokenLines.changes.value++
        sees("15 lines in your films")
        compose.onNodeWithText("dragon 2 at 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("10 to 12 of 15").assertIsDisplayed()
        tapOn("Page up")
        compose.onNodeWithText("dragon 2 at 0").assertIsDisplayed()
    }

    /** While films are being read, answers keep coming. Those that change nothing here do not eat a tap. */
    @Test fun turningPagesWhileFilmsAreRead() {
        fun lines(film: Long, count: Int) = List(count) { SpokenLine(film, it * 60_000L, "dragon $film at $it") }
        var now = 1_000_000L
        graph.tapClock = { now }
        graph.spokenLines = FakeSpokenLines(lines(1, 12))
        page("dragon")
        sees("12 lines in your films")
        tapOn("Page down")
        now += 300
        graph.spokenLines.lines = lines(1, 12) + lines(2, 3)
        graph.spokenLines.changes.value++
        sees("15 lines in your films")
        now += 300
        tapOn("Page down")
        compose.onNodeWithText("dragon 1 at 6").assertIsDisplayed()
        now += 150
        tapOn("Page down")
        compose.onNodeWithText("dragon 1 at 9").assertIsDisplayed()
    }

    /** But when the rows here move, a tap right after the one before does not meet another line. */
    @Test fun newLinesAboveGuardTheSecondTap() {
        var now = 1_000_000L
        graph.tapClock = { now }
        graph.spokenLines = FakeSpokenLines(listOf(SpokenLine(2, 0, "dragon two")))
        page("dragon")
        sees("1 line in your films")
        val spot = compose.onNodeWithText("dragon two").fetchSemanticsNode().boundsInRoot.center
        compose.onNodeWithTag("all").performTouchInput { click(spot) }
        val before = graph.navigator.stack.value
        // Long after the page itself changed.
        now += 500
        graph.spokenLines.lines = listOf(SpokenLine(1, 0, "dragon one"), SpokenLine(2, 0, "dragon two"))
        graph.spokenLines.changes.value++
        sees("2 lines in your films")
        now += 100
        compose.onNodeWithTag("all").performTouchInput { click(spot) }
        compose.waitForIdle()
        assertEquals(before, graph.navigator.stack.value)
    }

    @Test fun aDoubleTapOnAWordFromBeforeOpensNothing() {
        page()
        var now = 1_000_000L
        graph.tapClock = { now }
        val spot = compose.onNodeWithText("franck").fetchSemanticsNode().boundsInRoot.center
        graph.spokenLines.lines = List(5) { SpokenLine(1, it * 60_000L, "Franck") }
        repeat(2) {
            compose.onNodeWithTag("all").performTouchInput { click(spot) }
            if (it == 0) sees("5 lines in your films")
            now += 200
        }
        compose.waitForIdle()
        assertEquals("the second did not meet a line", Destination.Home, here)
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

    /** The microphone is open only while this screen is in front. */
    @Test fun itClosesWhenAnotherAppComes() {
        allow()
        page()
        compose.waitForIdle()
        assertEquals(VoiceState.Listening(), graph.voice.state.value)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(VoiceState.Idle, graph.voice.state.value)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals("and opens again", VoiceState.Listening(), graph.voice.state.value)
    }

    @Test fun itClosesWhenThePageGoes() {
        allow()
        var open by mutableStateOf(true)
        show { if (open) graph.modules.voice.Listening() }
        compose.waitForIdle()
        open = false
        compose.waitForIdle()
        assertEquals(VoiceState.Idle, graph.voice.state.value)
    }

    /** What was heard is shown for a moment. Cancel in that moment counts. */
    @Test fun cancelAfterTheLastWord() {
        allow()
        graph.navigator.go(Destination.Search(""))
        graph.navigator.go(Destination.Listening)
        page()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        graph.voice.state.value = VoiceState.Heard("sintel")
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Cancel").performClick()
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(Destination.Search(""), here)
        assertEquals(listOf("franck", "sintel", "lake at dusk"), graph.recentSearches.recent.value)
    }

    @Test fun whatWasHeardIsKept() {
        allow()
        graph.navigator.go(Destination.Listening)
        page()
        graph.voice.state.value = VoiceState.Heard("dragon lands")
        compose.waitUntil(5_000) { here == Destination.Search("dragon lands") }
        assertEquals("dragon lands", graph.recentSearches.recent.value.first())
    }

    /** Cancel comes partly where Try again was. */
    @Test fun aDoubleTapOnTryAgainDoesNotCancel() {
        allow()
        graph.navigator.go(Destination.Listening)
        page()
        compose.waitForIdle()
        val cancel = compose.onNodeWithText("Cancel").fetchSemanticsNode().boundsInRoot
        graph.voice.state.value = VoiceState.NothingHeard
        compose.waitForIdle()
        val both = cancel.intersect(compose.onNodeWithText("Try again").fetchSemanticsNode().boundsInRoot)
        assertTrue("they overlap: $both", both.width > 0 && both.height > 0)
        var now = 1_000_000L
        graph.tapClock = { now }
        repeat(2) {
            compose.onNodeWithTag("all").performTouchInput { click(both.center) }
            compose.waitForIdle()
            now += 150
        }
        assertEquals(VoiceState.Listening(), graph.voice.state.value)
        assertEquals(Destination.Listening, here)
    }
}
