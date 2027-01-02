package app.showtime.library

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.app.ActivityOptionsCompat
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
import app.showtime.core.model.SortOrder
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.ShowtimeRoot
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeLibrary
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.Samples
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Every button, through the whole app. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class LibraryFlowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val graph by lazy { FakeAppGraph(compose.activity).also { it.settings.settings.value = AppSettings(welcomed = true) } }
    private val here get() = compose.runOnIdle { graph.navigator.stack.value.last().destination }
    private val way get() = compose.runOnIdle { graph.navigator.stack.value.map { it.destination } }

    /** Plays Android's questions: what was asked, and the answers in order. */
    private val asked = mutableListOf<Any?>()
    private var answer: (Any?) -> Any? = { error("Not expected: $it") }
    private val registry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            asked += input
            @Suppress("UNCHECKED_CAST") dispatchResult(requestCode, answer(input) as O)
        }
    }

    private fun start(films: List<Video> = Samples.films, volumes: List<Volume> = Samples.volumes, at: Destination? = null) {
        graph.videos = FakeVideoStore(films)
        graph.library = FakeLibrary(graph.videos, volumes)
        show(at)
    }

    private fun show(at: Destination? = null) {
        if (at != null) graph.navigator.go(at)
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        compose.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { ShowtimeRoot(graph) } }
        settle()
    }

    /** Past the guard against double taps, which goes by the clock of the unit. */
    private fun settle() {
        compose.waitForIdle()
        android.os.SystemClock.sleep(400)
        compose.waitForIdle()
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performClick().let { settle() }

    /** The name of a film under its picture. */
    private fun tapName(text: String) =
        compose.onNodeWithText(text).performTouchInput { click(bottomCenter - Offset(40f, 20f)) }.let { settle() }
    private fun tapLabel(text: String) = compose.onNodeWithContentDescription(text).performClick().let { settle() }
    private fun goBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()
    }

    private fun on(d: Destination) = compose.runOnUiThread { graph.navigator.go(d) }.also { settle() }

    // ---- Home

    @Test
    fun homePlaysAndOpens() {
        start()
        tap("Resume")
        assertEquals(Destination.Player(1), here)
        goBack()
        tap("Start over")
        assertEquals(Destination.Player(1, 0), here)
        goBack()
        tapLabel("Play Sintel")
        assertEquals(Destination.Player(2), here)
        goBack()
        tapName("Sintel")
        assertEquals(Destination.Film(2), here)
    }

    @Test
    fun homeWithSomethingNew() {
        start(listOf(Samples.spring, Samples.coffee))
        tap("All 42 videos")
        assertEquals(Destination.Library(Samples.USB), here)
        goBack()
        tap("Play")
        assertEquals(Destination.Player(6), here)
    }

    private val outVolumes = listOf(Samples.usb.copy(mounted = false), Samples.sd, Samples.tablet)

    @Test
    fun homeWithTheDriveOut() {
        start(Samples.films.map { it.copy(available = false) }, outVolumes)
        compose.onNodeWithText("Resume").assertDoesNotExist()
        tapLabel("Sintel, plug in the USB drive to play")
        assertEquals(Destination.Unplugged(2, 342_000), here)
        compose.runOnUiThread { graph.navigator.back() }
        settle()
        tap("Use SD card")
        assertEquals(Destination.Library(Samples.SD), here)
        goBack()
        tap("This tablet")
        assertEquals(Destination.Library(Samples.TABLET), here)
    }

    @Test
    fun homeFollowsTheDrive() {
        start(Samples.films.map { it.copy(available = false) }, outVolumes)
        graph.library.volumes.value = Samples.volumes
        graph.videos.films.value = Samples.films
        settle()
        compose.onNodeWithText("Resume").assertExists()
    }

    @Test
    fun aPictureThatComesLaterShowsWithoutLeavingThePage() {
        var asked = 0
        graph.thumbnails = object : app.showtime.testing.FakeThumbnails() {
            override suspend fun poster(v: Video, widthPx: Int) = if (v.id == 2L && asked++ == 0) null else super.poster(v, widthPx)
            override suspend fun posterAgainIn(v: Video) = 60_000L
        }
        start()
        assertEquals(1, asked)
        compose.mainClock.advanceTimeBy(59_000)
        assertEquals(1, asked)
        // Not while a film plays over it.
        graph.player.state.value = app.showtime.core.model.PlayerState(playing = true)
        compose.mainClock.advanceTimeBy(5_000)
        assertEquals(1, asked)
        graph.player.state.value = app.showtime.core.model.PlayerState()
        settle()
        assertEquals(2, asked)
        compose.mainClock.advanceTimeBy(600_000)
        assertEquals("it has its picture", 2, asked)
    }

    // ---- Library

    private val many = List(14) { i -> Samples.spring.copy(id = 100L + i, title = "Film $i", addedAt = 1_000L - i) }

    @Test
    fun theDriveAndTheOrderAreRemembered() {
        start(at = Destination.Library())
        tapLabel("SD card, 118 videos")
        assertEquals(Samples.SD, graph.settings.settings.value.libraryVolumeId)
        compose.onNodeWithText("No videos here yet").assertExists()
        tapLabel("USB drive, 42 videos")

        tapLabel("Sort by: Newest")
        compose.onNode(hasText("Newest") and isSelectable()).assertIsSelected()
        tap("Name, A to Z")
        assertEquals(SortOrder.NAME, graph.settings.settings.value.sort)
        compose.onNodeWithText("Sort by").assertDoesNotExist()
        compose.onNodeWithContentDescription("Sort by: Name, A to Z").assertExists()
    }

    @Test
    fun theLibraryStaysWithTheDriveItShows() {
        start(at = Destination.Library())
        compose.onNodeWithContentDescription("USB drive, 42 videos").assertIsSelected()
        graph.videos.films.value = Samples.films.map { it.copy(available = false) }
        graph.library.volumes.value = outVolumes
        settle()
        compose.onNodeWithText("Plug in the USB drive").assertExists()
        compose.onNodeWithContentDescription("USB drive, not plugged in").assertIsSelected()
        graph.library.volumes.value = Samples.volumes
        settle()
        compose.onNodeWithContentDescription("USB drive, 42 videos").assertIsSelected()
        // Nobody chose it, so next time the library opens as it always did.
        assertNull(graph.settings.settings.value.libraryVolumeId)
        graph.library.volumes.value = outVolumes
        goBack()
        on(Destination.Library())
        compose.onNodeWithContentDescription("SD card, 118 videos").assertIsSelected()
    }

    @Test
    fun anEmptyDriveMakesWayForFilms() {
        start(at = Destination.Library(), volumes = Samples.volumes.map { it.copy(videoCount = 0) })
        compose.onNodeWithContentDescription("USB drive, 0 videos").assertIsSelected()
        graph.library.volumes.value = listOf(Samples.usb.copy(videoCount = 0), Samples.sd, Samples.tablet)
        settle()
        compose.onNodeWithContentDescription("SD card, 118 videos").assertIsSelected()
    }

    @Test
    fun theSortPanelClosesInEveryWay() {
        start(at = Destination.Library())
        val close = listOf<() -> Unit>(
            { goBack() },
            { tapLabel("Close") },
            { compose.onRoot().performTouchInput { down(Offset(300f, 400f)); up() }; settle() },
        )
        for (way in close) {
            tapLabel("Sort by: Newest")
            compose.onNodeWithText("Sort by").assertExists()
            way()
            compose.onNodeWithText("Sort by").assertDoesNotExist()
            assertEquals("still in the library", Destination.Library(), here)
        }
        // A tap in the panel, between its rows, does nothing.
        tapLabel("Sort by: Newest")
        compose.onRoot().performTouchInput { down(Offset(1000f, 246f)); up() }
        settle()
        compose.onNodeWithText("Sort by").assertExists()
    }

    @Test
    fun thePageStaysWhileAFilmIsOpen() {
        start(many, at = Destination.Library(Samples.USB))
        compose.onNodeWithContentDescription("1 to 6 of 14").assertExists()
        tapLabel("Page down")
        tapLabel("Page down")
        compose.onNodeWithContentDescription("13 to 14 of 14").assertExists()
        tapName("Film 13")
        assertEquals(Destination.Film(113), here)
        tapLabel("Back")
        compose.onNodeWithContentDescription("13 to 14 of 14").assertExists()

        // The last page goes away under our eyes.
        graph.videos.films.value = many.take(12)
        settle()
        compose.onNodeWithContentDescription("7 to 12 of 12").assertExists()
        compose.onNodeWithText("Film 11").assertExists()
        tapLabel("Page up")
        compose.onNodeWithText("Film 0").assertExists()
    }

    @Test
    fun aDriveThatIsOutSaysSo() {
        start(Samples.films.map { it.copy(available = false) }, outVolumes, Destination.Library(Samples.USB))
        compose.onNodeWithText("Plug in the USB drive").assertExists()
        compose.onNodeWithContentDescription("USB drive, not plugged in").assertIsSelected()
        tap("Use SD card")
        assertEquals(Destination.Library(Samples.SD), here)
    }

    @Test
    fun chosenVideosOnly() {

        start(listOf(Samples.spring), at = Destination.Library(Samples.USB))
        graph.library.access.value = VideoAccess.SELECTED
        settle()
        answer = { emptyMap<String, Boolean>() }
        tap("Choose more videos")
        assertEquals(1, asked.size)
        graph.videos.films.value = emptyList()
        settle()
        compose.onNodeWithText("None of your chosen videos is here").assertExists()
        tap("Choose more videos")
        assertEquals(2, asked.size)
    }

    // ---- Folder

    private val folder = List(3) { i -> Samples.lake.copy(id = 20L + i, title = "Flight $i", folder = "Trips/Alps", addedAt = 50L - i) }

    @Test
    fun aFolder() {
        graph.queue = FakeQueue(emptyList(), folder)
        start(folder + Samples.spring, at = Destination.Library(Samples.USB))
        tapLabel("Alps, 3 videos")
        assertEquals(Destination.Folder(Samples.USB, "Trips/Alps"), here)
        compose.onNodeWithText("3 videos, newest first").assertExists()
        tap("Flight 1")
        tap("Play")
        assertEquals(Destination.Player(21), here)
        goBack()
        tapLabel("Details of Flight 1")
        assertEquals(Destination.Film(21), here)
        tapLabel("Back")
        compose.runOnUiThread { graph.queue.entries.value = listOf(app.showtime.core.model.QueueEntry(7, Samples.spring)) }
        tap("Play all 3")
        assertEquals(Destination.Player(20), here)
        assertEquals("the list is kept", listOf(21L, 22L, Samples.spring.id), graph.queue.entries.value.map { it.video.id })
    }

    @Test
    fun aFolderOfADriveThatIsOutPlaysNothing() {
        start(folder.map { it.copy(available = false) }, outVolumes, Destination.Folder(Samples.USB, "Trips/Alps"))
        compose.onNodeWithText("Play").assertDoesNotExist()
        compose.onNodeWithText("Play all 3").assertDoesNotExist()
        compose.onNodeWithText("Plug in the USB drive").assertExists()
    }

    @Test
    fun aFolderThatIsGoneCloses() {
        start(folder, at = Destination.Library(Samples.USB))
        on(Destination.Folder(Samples.USB, "Trips/Alps"))
        graph.videos.films.value = emptyList()
        settle()
        assertEquals(Destination.Library(Samples.USB), here)
    }

    // ---- Film

    @Test
    fun aFilmPlaysAndIsAddedAndTakenOffAgain() {
        // Sintel waits already, so Undo has to take off the right one.
        start(at = Destination.Film(2))
        tap("Resume")
        assertEquals(Destination.Player(2), here)
        goBack()
        tap("Start over")
        assertEquals(Destination.Player(2, 0), here)
        goBack()
        val before = graph.queue.entries.value
        tap("Add to Up next")
        compose.onNodeWithText("Added. Plays fourth").assertExists()
        compose.onNodeWithText("Add to Up next").assertDoesNotExist()
        assertEquals(4, graph.queue.entries.value.size)
        tap("Undo")
        assertEquals(before, graph.queue.entries.value)
        tap("Add to Up next")
        tap("See Up next")
        assertEquals(Destination.Queue, here)
    }

    @Test
    fun aFilmThatIsGoneIsNotAdded() {
        graph.queue = FakeQueue(emptyList(), emptyList())
        start(at = Destination.Film(2))
        tap("Add to Up next")
        compose.onNodeWithText("Add to Up next").assertExists()
        compose.onNodeWithText("Undo").assertDoesNotExist()
        graph.videos.films.value = emptyList()
        settle()
        assertTrue("$here", here !is Destination.Film)
    }

    @Test
    fun aFilmWhoseDriveIsOut() {
        start(at = Destination.Film(2))
        compose.onNodeWithText("Delete").assertExists()
        graph.videos.films.value = Samples.films.map { it.copy(available = false) }
        settle()
        for (gone in listOf("Delete", "Resume", "Start over")) compose.onNodeWithText(gone).assertDoesNotExist()
        compose.onNodeWithText("Plug in the USB drive").assertExists()
        tap("Add to Up next")
        assertEquals(4, graph.queue.entries.value.size)
    }

    @Test
    fun withoutSubtitlesTheirRowIsLeftOut() {
        start(at = Destination.Film(6))
        compose.onNodeWithText("Length").assertExists()
        compose.onNodeWithText("Subtitles").assertDoesNotExist()
        compose.onNodeWithText("Start over").assertDoesNotExist()
        graph.videos.films.value = Samples.films.map { it.copy(subtitleLanguages = listOf("en", "it")) }
        settle()
        compose.onNodeWithText("English, Italian").assertExists()
    }

    @Test
    fun subtitlesWithoutALanguageAreStillSubtitles() {
        start(at = Destination.Film(6))
        fun says(words: String, vararg languages: String) {
            graph.videos.films.value = Samples.films.map { it.copy(subtitleLanguages = languages.toList()) }
            settle()
            compose.onNodeWithText("Subtitles").assertExists()
            compose.onNodeWithText(words).assertExists()
        }
        for (none in listOf("und", "mis", "zxx", "", " ", "UND")) says("Language not known", none)
        says("Language not known", "und", "zxx")
        says("English, Italian", "und", "en", "it", "zxx")
    }

    // ---- Delete

    private fun toDelete() {
        start(at = Destination.Library(Samples.USB))
        on(Destination.Film(2))
        tap("Delete")
        assertEquals(Destination.Delete(2), here)
    }

    private fun consent() = DeleteResult.NeedsConsent(
        PendingIntent.getActivity(compose.activity, 0, Intent("x"), PendingIntent.FLAG_IMMUTABLE).intentSender,
    )

    private val stillThere get() = graph.videos.films.value.any { it.id == 2L }

    @Test
    fun keepingAFilm() {
        toDelete()
        tap("Keep it")
        assertEquals(Destination.Film(2), here)
        assertTrue(stillThere)
    }

    @Test
    fun aDeletedFilmLeadsBackToWhereItWasOpened() {
        toDelete()
        tap("Delete video")
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB)), way)
        assertTrue(!stillThere)
    }

    @Test
    fun noInAndroidsQuestionRemovesNothing() {
        toDelete()
        graph.library.deleteResult = consent()
        answer = { ActivityResult(Activity.RESULT_CANCELED, null) }
        tap("Delete video")
        assertEquals(1, asked.size)
        assertEquals("the yes is not kept for another time", listOf(2L), graph.library.kept)
        assertEquals(Destination.Film(2), here)
        assertTrue(stillThere)
    }

    @Test
    fun aFilmThatWasGoneAlreadyClosesItsPagesToo() {
        toDelete()
        graph.library.deleteResult = DeleteResult.NotThere
        tap("Delete video")
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB)), way)
    }

    @Test
    fun yesInAndroidsQuestionDeletes() {
        toDelete()
        graph.library.deleteResult = consent()
        answer = {
            graph.library.deleteResult = DeleteResult.Deleted
            ActivityResult(Activity.RESULT_OK, null)
        }
        tap("Delete video")
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB)), way)
    }

    @Test
    fun aDeleteThatFailsSaysSo() {
        toDelete()
        graph.library.deleteResult = DeleteResult.Failed
        tap("Delete video")
        compose.onNodeWithText("It could not\nbe deleted").assertExists()
        assertEquals(Destination.Delete(2), here)
        graph.library.deleteResult = DeleteResult.Deleted
        tap("Try again")
        assertEquals(Destination.Library(Samples.USB), here)
    }

    private val write = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
    private fun mayExplain(yes: Boolean) =
        shadowOf(compose.activity.packageManager).setShouldShowRequestPermissionRationale(write, yes)

    @Test
    fun android10AsksForThePermissionAtTheDelete() {
        toDelete()
        graph.library.deleteResult = DeleteResult.NeedsPermission
        assertEquals("not before", emptyList<Any?>(), asked)
        answer = {
            graph.library.deleteResult = DeleteResult.Deleted
            true
        }
        tap("Delete video")
        assertEquals(listOf<Any?>(write), asked)
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB)), way)
    }

    @Test
    fun noToThePermissionKeepsTheFilm() {
        toDelete()
        graph.library.deleteResult = DeleteResult.NeedsPermission
        answer = {
            mayExplain(true)
            false
        }
        tap("Delete video")
        assertEquals(1, asked.size)
        assertEquals(Destination.Film(2), here)
        assertTrue(stillThere)
        // The second no is the last one, and a person gave it too.
        on(Destination.Delete(2))
        answer = {
            mayExplain(false)
            false
        }
        tap("Delete video")
        assertEquals(2, asked.size)
        assertEquals(Destination.Film(2), here)
        assertTrue(stillThere)
        assertNull(shadowOf(compose.activity).nextStartedActivity)
    }

    private fun aNoThatAndroidGivesByItself(takesMs: Long) {
        toDelete()
        graph.library.deleteResult = DeleteResult.NeedsPermission
        answer = {
            android.os.SystemClock.sleep(takesMs)
            false
        }
        tap("Delete video")
        assertNull("It says why first", shadowOf(compose.activity).nextStartedActivity)
        assertEquals(Destination.Delete(2), here)
        compose.onNodeWithText(blocked).assertExists()
        compose.onNodeWithText("Delete video").assertDoesNotExist()
        tap("Open settings")
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(compose.activity).nextStartedActivity.action)
        assertEquals(1, asked.size)
        assertTrue(stillThere)
        // Back without a change there.
        awayAndBack()
        compose.onNodeWithText(blocked).assertExists()
        // Allowed there, it asks again, and only a tap deletes.
        graph.library.deleteResult = DeleteResult.Deleted
        awayAndBack { shadowOf(compose.activity.application).grantPermissions(write) }
        compose.onNodeWithText("Delete\nthis video?").assertExists()
        compose.onNodeWithText("Open settings").assertDoesNotExist()
        assertTrue(stillThere)
        tap("Delete video")
        assertEquals(Destination.Library(Samples.USB), here)
        assertTrue(!stillThere)
    }

    private val blocked = "Deleting is\nnot allowed"

    private fun awayAndBack(meanwhile: () -> Unit = {}) {
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        meanwhile()
        compose.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        settle()
    }

    /** Opens the sign in its third state, in a page that can be made anew. */
    private fun blockedAndMadeAnew(meanwhile: () -> Unit) {
        graph.library.deleteResult = DeleteResult.NeedsPermission
        answer = { false }
        graph.navigator.go(Destination.Delete(2))
        val page = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        page.setContent { CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) { ShowtimeRoot(graph) } }
        settle()
        tap("Delete video")
        compose.onNodeWithText(blocked).assertExists()
        meanwhile()
        page.emulateSavedInstanceStateRestore()
        settle()
    }

    @Test
    fun madeAnewItStillSaysThatDeletingIsNotAllowed() {
        blockedAndMadeAnew {}
        compose.onNodeWithText(blocked).assertExists()
        tap("Keep it")
        assertEquals(Destination.Home, here)
        assertTrue(stillThere)
        on(Destination.Delete(2))
        compose.onNodeWithText("Delete\nthis video?").assertExists()
    }

    @Test
    fun allowedWhileItWasGoneItAsksAgain() {
        blockedAndMadeAnew {
            graph.library.deleteResult = DeleteResult.Deleted
            shadowOf(compose.activity.application).grantPermissions(write)
        }
        compose.onNodeWithText("Delete\nthis video?").assertExists()
        assertTrue(stillThere)
    }

    @Test fun aNoThatAndroidGivesByItselfOpensTheSettings() = aNoThatAndroidGivesByItself(takesMs = 0)
    @Test fun aSlowOneToo() = aNoThatAndroidGivesByItself(takesMs = 1_300)

    @Test
    fun aYesThatChangesNothingIsNotAskedForAgain() {
        toDelete()
        graph.library.deleteResult = DeleteResult.NeedsPermission
        answer = { true }
        tap("Delete video")
        assertEquals(1, asked.size)
        compose.onNodeWithText("It could not\nbe deleted").assertExists()
    }

    // ---- The first start

    private val onlyTablet = listOf(Samples.tablet.copy(id = BUILT_IN, videoCount = 0))

    private fun firstStart(access: VideoAccess = VideoAccess.NONE, volumes: List<Volume> = onlyTablet) {
        graph.settings.settings.value = AppSettings()
        graph.videos = FakeVideoStore(emptyList())
        graph.library = FakeLibrary(graph.videos, volumes)
        graph.library.access.value = access
        if (access == VideoAccess.NONE) graph.library.scan.value = ScanState.NeedsPermission
        show()
        assertEquals(Destination.Welcome, here)
    }

    private fun allowing(films: List<Video>) {
        answer = { input ->
            graph.library.accessNext = VideoAccess.ALL
            graph.library.scan.value = ScanState.Done
            graph.videos.films.value = films
            @Suppress("UNCHECKED_CAST") (input as Array<String>).associateWith { true }
        }
    }

    @Test
    fun fromWelcomeToHome() {
        firstStart()
        tap("Use videos on this tablet")
        assertEquals(Destination.Permission, here)
        tap("Go back")
        assertEquals(Destination.Welcome, here)
        tap("Use videos on this tablet")
        allowing(Samples.films)
        tap("Allow videos")
        assertEquals(listOf(Destination.Home), way)
        assertTrue(graph.settings.settings.value.welcomed)
        assertTrue(graph.library.rescans > 0)
        compose.onNodeWithText("Resume").assertExists()
    }

    /** Something changes just as the welcome is being saved, so the page starts over. It still counts as the first time. */
    @Test
    fun theFirstFilmsOpenHomeAlsoWhenTheDriveChangesMeanwhile() {
        firstStart()
        tap("Use videos on this tablet")
        allowing(emptyList())
        tap("Allow videos")
        assertEquals(Destination.EmptyDrive(BUILT_IN), here)
        graph.settings.saved = CompletableDeferred()
        graph.library.volumes.value = onlyTablet.map { it.copy(videoCount = 2) }
        settle()
        assertTrue(graph.settings.settings.value.welcomed)
        assertEquals("still saving", Destination.EmptyDrive(BUILT_IN), here)
        graph.library.volumes.value = onlyTablet
        settle()
        graph.settings.saved = null
        graph.library.volumes.value = onlyTablet.map { it.copy(videoCount = 2) }
        settle()
        assertEquals(listOf(Destination.Home), way)
    }

    @Test
    fun theFirstSearchOpensHomeAlsoWhenItGoesOnMeanwhile() {
        firstStart(VideoAccess.ALL)
        graph.library.scan.value = ScanState.Reading(31, .5f, Samples.USB)
        on(Destination.Reading(Samples.USB))
        graph.library.scan.value = ScanState.Reading(31, .5f, Samples.USB)
        settle()
        assertEquals(Destination.Reading(Samples.USB), here)
        graph.settings.saved = CompletableDeferred()
        graph.videos.films.value = Samples.films
        graph.library.scan.value = ScanState.Done
        settle()
        assertTrue(graph.settings.settings.value.welcomed)
        assertEquals("still saving", Destination.Reading(Samples.USB), here)
        graph.library.scan.value = ScanState.Reading(40, .9f, Samples.USB)
        settle()
        graph.settings.saved = null
        graph.library.scan.value = ScanState.Done
        settle()
        assertEquals(Destination.Home, here)
    }

    @Test
    fun noVideosOnTheTablet() {
        firstStart()
        tap("Use videos on this tablet")
        allowing(emptyList())
        tap("Allow videos")
        assertEquals(Destination.EmptyDrive(BUILT_IN), here)
        tap("Home")
        assertEquals("the welcome does not come back", listOf(Destination.Home), way)
        compose.onNodeWithText("Look again").assertExists()
    }

    @Test
    fun aStickPluggedInDuringTheWelcome() {
        firstStart()
        graph.library.volumes.value = onlyTablet + Samples.usb.copy(videoCount = 0)
        settle()
        assertEquals(Destination.Permission, here)
        allowing(Samples.films)
        tap("Allow videos")
        assertEquals(listOf(Destination.Home), way)
    }

    @Test
    fun aStickWithoutVideosDuringTheWelcome() {
        firstStart(VideoAccess.ALL)
        graph.library.volumes.value = onlyTablet + Samples.usb.copy(videoCount = 0)
        settle()
        assertEquals(Destination.EmptyDrive(Samples.USB), here)
        graph.library.volumes.value = onlyTablet + Samples.usb.copy(videoCount = 0, mounted = false)
        settle()
        assertEquals("pulled out again", Destination.Welcome, here)
    }

    @Test
    fun filmsThatTurnUpEndTheWelcome() {
        firstStart(VideoAccess.ALL)
        graph.videos.films.value = Samples.films
        settle()
        assertEquals(listOf(Destination.Home), way)
    }

    /** The settings are still being written when the drive comes in. */
    @Test
    fun filmsThatTurnUpOpenHomeWhateverDriveComesInMeanwhile() {
        firstStart(VideoAccess.ALL)
        val saved = CompletableDeferred<Unit>()
        graph.settings.saved = saved
        graph.videos.films.value = Samples.films
        settle()
        assertTrue(graph.settings.settings.value.welcomed)
        assertEquals("still saving", Destination.Welcome, here)
        graph.library.volumes.value = onlyTablet + Samples.usb
        settle()
        assertEquals("the drive does not lead away", Destination.Welcome, here)
        saved.complete(Unit)
        settle()
        assertEquals(listOf(Destination.Home), way)
        assertEquals("nor does it start a search of its own", 0, graph.library.rescans)
    }

    @Test
    fun backDuringTheWelcomeLeavesTheApp() {
        firstStart()
        goBack()
        assertEquals(Destination.Welcome, here)
        assertTrue(shadowOf(compose.activity).isTaskMovedToBack)
    }

    @Test
    fun afterTheFinalNoTheSettingsOpen() {
        firstStart()
        tap("Use videos on this tablet")
        // Android answers by itself and shows nothing.
        answer = { emptyMap<String, Boolean>() }
        tap("Allow videos")
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(compose.activity).nextStartedActivity.action)
        assertEquals(Destination.Permission, here)
        // Allowed there. Coming back is enough.
        graph.videos.films.value = Samples.films
        graph.library.scan.value = ScanState.Done
        graph.library.access.value = VideoAccess.ALL
        settle()
        assertEquals(listOf(Destination.Home), way)
    }

    @Test
    fun onASlowUnitTheFirstTapAfterTheFinalNoOpensTheSettings() {
        firstStart()
        tap("Use videos on this tablet")
        fun no(mayExplain: Boolean) {
            answer = {
                android.os.SystemClock.sleep(1_300)
                shadowOf(compose.activity.packageManager).setShouldShowRequestPermissionRationale(videoPermissions().first(), mayExplain)
                emptyMap<String, Boolean>()
            }
            tap("Allow videos")
            assertNull("who just said no stays here", shadowOf(compose.activity).nextStartedActivity)
            assertEquals(Destination.Permission, here)
        }
        no(mayExplain = true)
        no(mayExplain = false)
        assertEquals(2, asked.size)
        // The page is left and opened again: as after a restart, only what was kept is known.
        tap("Go back")
        tap("Use videos on this tablet")
        tap("Allow videos")
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(compose.activity).nextStartedActivity.action)
        assertEquals("nothing that Android would only swallow", 2, asked.size)
    }

    @Test
    fun aLostPermissionIsAskedForOnce() {
        start()
        graph.library.access.value = VideoAccess.NONE
        settle()
        assertEquals(Destination.Permission, here)
        tap("Go back")
        assertEquals(Destination.Home, here)
        compose.onNodeWithText("Resume").assertExists()
    }

    // ---- Reading and the folder

    @Test
    fun browsingWhileReading() {
        graph.library.scan.value = ScanState.Reading(31, .5f, Samples.USB)
        show(Destination.Reading(Samples.USB))
        compose.onNodeWithText("31 found so far on the USB drive.").assertExists()
        tap("Browse videos")
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB)), way)
    }

    @Test
    fun readingGoesOnByItself() {
        graph.library.scan.value = ScanState.Reading(31, .5f, Samples.USB)
        show(Destination.Reading(Samples.USB))
        graph.library.scan.value = ScanState.Done
        settle()
        assertEquals(Destination.Library(Samples.USB), here)
    }

    @Test
    fun aFilmOpenedWhileTheListIsReadStaysOpen() {
        for (reading in listOf(Destination.Reading(), Destination.Reading(Samples.USB))) {
            graph.library.scan.value = ScanState.Reading(31, .5f, Samples.USB)
            if (reading.volumeId == null) show(reading) else on(reading)
            val list = CompletableDeferred<Unit>()
            graph.library.listWaits = list
            graph.library.scan.value = ScanState.Done
            settle()
            assertEquals("it waits for the list", reading, here)
            on(Destination.Player(Samples.sintel.id))
            list.complete(Unit)
            settle()
            assertEquals(Destination.Player(Samples.sintel.id), here)
            graph.library.listWaits = null
            compose.runOnUiThread { graph.navigator.back() }
            settle()
            assertEquals("the search is long over", if (reading.volumeId == null) Destination.Home else Destination.Library(Samples.USB), here)
            compose.runOnUiThread { graph.navigator.goTo(MenuItem.HOME) }
            settle()
        }
    }

    private fun question() {
        start()
        graph.library.folderPicker = Intent("pick")
        graph.library.scan.value = ScanState.NeedsFolder(Samples.sd)
        settle()
        assertEquals(Destination.Reading(Samples.SD), here)
        compose.onNodeWithText("Show us\nyour videos").assertExists()
    }

    /** As the real library does once the question is settled. */
    private fun settled() {
        graph.library.scan.value = ScanState.Done
        settle()
    }

    @Test
    fun theFolderQuestionCanBePutOff() {
        question()
        tap("Not now")
        assertEquals(listOf<Any?>(null), graph.library.foldersUsed)
        settled()
        assertEquals(listOf(Destination.Home), way)
    }

    @Test
    fun backPutsTheFolderQuestionOffToo() {
        question()
        goBack()
        settled()
        assertEquals(listOf(Destination.Home), way)
    }

    @Test
    fun theWrongDriveIsAskedAgain() {
        question()
        val folder = android.net.Uri.parse("content://folder")
        answer = { ActivityResult(Activity.RESULT_OK, Intent().setData(folder)) }
        graph.library.folderAnswer = FolderAnswer.OTHER_DRIVE
        tap("Choose folder")
        compose.onNodeWithText("That was somewhere else. Please open a folder on the SD card.").assertExists()
        graph.library.folderAnswer = FolderAnswer.SAVED
        tap("Choose folder")
        graph.videos.films.value = Samples.films + Samples.spring.copy(id = 99, volumeId = Samples.SD, volumeKind = VolumeKind.SD)
        settled()
        assertEquals(Destination.Library(Samples.SD), here)
        assertEquals(listOf<Any?>(folder, folder), graph.library.foldersUsed)
    }

    @Test
    fun anEmptyDrive() {
        start(emptyList(), listOf(Samples.usb.copy(videoCount = 0), Samples.sd), Destination.EmptyDrive(Samples.USB))
        tap("SD card")
        assertEquals(Destination.Library(Samples.SD), here)
        on(Destination.EmptyDrive(Samples.USB))
        val before = graph.library.rescans
        tap("Look again")
        assertEquals(before + 1, graph.library.rescans)
        assertEquals("still nothing", Destination.EmptyDrive(Samples.USB), here)
        graph.library.volumes.value = Samples.volumes
        settle()
        assertEquals("videos after all", Destination.Library(Samples.USB), here)
    }

    // ---- Home with a drive in and nothing on it

    private fun plugIn() = compose.onNodeWithText("Plug in a USB drive or SD card. Your videos show up here.")

    @Test
    fun homeWithAnEmptyStick() {
        start(emptyList(), listOf(Samples.usb.copy(videoCount = 0), Samples.tablet.copy(videoCount = 0)))
        plugIn().assertDoesNotExist()
        compose.onNodeWithText("No videos\non this drive").assertExists()
        compose.onNodeWithText("We looked everywhere and found no video.").assertExists()
        tap("Look again")
        assertEquals("there, not on the tablet", Destination.EmptyDrive(Samples.USB), here)
        assertEquals(1, graph.library.rescans)
        goBack()
        // Pulled out, there is something to plug in again.
        graph.library.volumes.value = listOf(Samples.usb.copy(videoCount = 0, mounted = false), Samples.tablet.copy(videoCount = 0))
        settle()
        plugIn().assertExists()
        tap("Look again")
        assertEquals(Destination.EmptyDrive(BUILT_IN), here)
    }

    @Test
    fun homeWithAnEmptyCard() {
        start(emptyList(), listOf(Samples.sd.copy(videoCount = 0), Samples.tablet.copy(videoCount = 0)))
        compose.onNodeWithText("No videos\non this card").assertExists()
    }

    @Test
    fun filmsThatShowUpJustAfterTheFirstSearchOpenHome() {
        graph.videos = FakeVideoStore(emptyList())
        // The drive itself is not known yet when the search is done.
        graph.library = FakeLibrary(graph.videos, emptyList())
        graph.settings.settings.value = AppSettings()
        show(Destination.Reading(BUILT_IN))
        assertEquals(Destination.EmptyDrive(BUILT_IN), here)
        graph.videos.films.value = listOf(Samples.spring.copy(volumeId = BUILT_IN))
        graph.library.volumes.value = listOf(Samples.tablet.copy(id = BUILT_IN, videoCount = 1))
        settle()
        assertEquals(listOf<Destination>(Destination.Home), way)
        assertTrue(graph.settings.settings.value.welcomed)
    }

    @Test
    fun aFilmOpenedWhileTheSearchEndsStaysOpen() {
        graph.settings.settings.value = AppSettings()
        graph.library.scan.value = ScanState.Reading(1, null, Samples.USB)
        show(Destination.Reading())
        val saving = kotlinx.coroutines.CompletableDeferred<Unit>()
        graph.settings.saving = saving
        graph.library.scan.value = ScanState.Done
        settle()
        on(Destination.Player(2))
        saving.complete(Unit)
        settle()
        assertEquals(Destination.Player(2), here)
        goBack()
        assertEquals("the page below goes on then", listOf<Destination>(Destination.Home), way)
    }

    @Test
    fun homeWithTwoEmptyDrives() {
        start(emptyList(), Samples.volumes.map { it.copy(videoCount = 0) })
        compose.onNodeWithText("No videos\non these drives").assertExists()
        tap("Look again")
        assertEquals("all of them", 1, graph.library.rescans)
        assertEquals(Destination.Home, here)
    }

    @Test
    fun homeDoesNotCallADriveEmptyThatItCannotSee() {
        unseen(picker = true)
        show()
        compose.onNodeWithText("No videos\non this card").assertDoesNotExist()
        answer = { ActivityResult(Activity.RESULT_OK, Intent().setData(android.net.Uri.parse("content://folder"))) }
        graph.library.folderAnswer = FolderAnswer.OTHER_DRIVE
        tap("Choose folder")
        compose.onNodeWithText("That was somewhere else.", substring = true).assertExists()
        graph.library.folderAnswer = FolderAnswer.SAVED
        graph.library.unseen.clear()
        tap("Choose folder")
        assertEquals("looked, and now it is known", Destination.EmptyDrive(Samples.SD), here)
        assertEquals(1, graph.library.rescans)
    }

    @Test
    fun homeWithNoneOfTheChosenVideos() {
        graph.videos = FakeVideoStore(emptyList())
        graph.library = FakeLibrary(graph.videos, listOf(Samples.usb.copy(videoCount = 0), Samples.tablet.copy(videoCount = 0)))
        graph.library.access.value = VideoAccess.SELECTED
        show()
        compose.onNodeWithText("Showtime sees only the ones you chose.").assertExists()
        answer = { emptyMap<String, Boolean>() }
        tap("Choose more videos")
        assertEquals(1, asked.size)
    }

    @Test
    fun nothingIsPlayedFromUnderAFilm() {
        start()
        on(Destination.Player(1))
        graph.library.scan.value = ScanState.NeedsFolder(Samples.sd)
        settle()
        assertEquals("no question over a film", Destination.Player(1), here)
        assertNull(graph.library.foldersUsed.firstOrNull())
    }

    // ---- A drive the unit does not list

    private fun unseen(picker: Boolean) {
        graph.videos = FakeVideoStore(emptyList())
        graph.library = FakeLibrary(graph.videos, listOf(Samples.sd.copy(videoCount = 0), Samples.tablet))
        graph.library.unseen += Samples.SD
        if (picker) graph.library.folderPicker = Intent("pick")
    }

    @Test
    fun aDriveNobodyLookedAtIsNotCalledEmpty() {
        unseen(picker = true)
        show(Destination.EmptyDrive(Samples.SD))
        compose.onNodeWithText("No videos\non this card").assertDoesNotExist()
        compose.onNodeWithText("We looked everywhere and found no video.").assertDoesNotExist()
        compose.onNodeWithText("Look again").assertDoesNotExist()
        val folder = android.net.Uri.parse("content://folder")
        answer = { ActivityResult(Activity.RESULT_OK, Intent().setData(folder)) }
        graph.library.folderAnswer = FolderAnswer.OTHER_DRIVE
        tap("Choose folder")
        compose.onNodeWithText("That was somewhere else.", substring = true).assertExists()
        graph.library.folderAnswer = FolderAnswer.SAVED
        graph.library.unseen.clear()
        graph.videos.films.value = listOf(Samples.spring.copy(volumeId = Samples.SD))
        tap("Choose folder")
        assertEquals(Destination.Library(Samples.SD), here)
    }

    @Test
    fun withoutAPickerThereIsNoButtonThatCannotHelp() {
        unseen(picker = false)
        show(Destination.EmptyDrive(Samples.SD))
        compose.onNodeWithText("This unit does not show apps what is on the SD card.").assertExists()
        for (button in listOf("Look again", "Choose folder")) compose.onNodeWithText(button).assertDoesNotExist()
        on(Destination.Library(Samples.SD))
        compose.onNodeWithText("We cannot see its videos yet").assertExists()
        compose.onNodeWithText("We looked and found none.").assertDoesNotExist()
        for (button in listOf("Look again", "Choose folder")) compose.onNodeWithText(button).assertDoesNotExist()
    }

    @Test
    fun theLibraryAsksForTheFolderToo() {
        unseen(picker = true)
        show(Destination.Library(Samples.SD))
        compose.onNodeWithText("Look again").assertDoesNotExist()
        answer = { ActivityResult(Activity.RESULT_CANCELED, null) }
        tap("Choose folder")
        assertEquals(listOf<Any?>(null), graph.library.foldersUsed)
    }

    @Test
    fun ofTwoDrivesTheQuestionNamesTheOneItMeans() {
        val two = listOf(Samples.usb, Samples.usb.copy(id = "usb-2", videoCount = 0), Samples.tablet)
        graph.library = FakeLibrary(graph.videos, two)
        graph.library.folderPicker = Intent("pick")
        graph.library.scan.value = ScanState.NeedsFolder(two[1])
        show(Destination.Reading("usb-2"))
        compose.onNodeWithText("This unit does not list the USB drive 2. Tap Choose folder, then Use this folder.").assertExists()
    }

    @Test
    @Config(sdk = [29, 30, 36])
    fun aCardIsGivenByAFolderFromAndroid11On() {
        unseen(picker = true)
        show(Destination.EmptyDrive(Samples.SD))
        compose.onNodeWithText(
            if (android.os.Build.VERSION.SDK_INT < 30) "This unit does not list the SD card. Tap Choose folder, then Use this folder."
            else "This unit does not list the SD card. Open the folder with your films, then tap Use this folder.",
        ).assertExists()
    }

    // ---- Coming back from Reading during the first search

    @Test
    fun readingIsOpenedOnceForASearch() {
        graph.videos = FakeVideoStore(emptyList())
        graph.library = FakeLibrary(graph.videos)
        graph.library.scan.value = ScanState.Reading(0, null, Samples.USB)
        show()
        assertEquals(Destination.Reading(), here)
        assertEquals("the search that runs is enough", 0, graph.library.rescans)
        goBack()
        assertEquals(Destination.Home, here)
        compose.onNodeWithText("Still looking\nfor videos").assertExists()
        graph.library.scan.value = ScanState.Reading(0, .5f, Samples.SD)
        settle()
        assertEquals("not sent away again", Destination.Home, here)
        tap("Library")
        assertEquals(Destination.Library(), here)
        goBack()
        assertEquals(Destination.Home, here)
        graph.library.scan.value = ScanState.Done
        settle()
        compose.onNodeWithText("Still looking\nfor videos").assertDoesNotExist()
        compose.onNodeWithText("Look again").assertExists()
        // The next search may be shown again.
        graph.library.scan.value = ScanState.Reading(0, null, Samples.USB)
        settle()
        assertEquals(Destination.Reading(), here)
    }

    // ---- Films that are no longer chosen

    @Test
    fun pagesOfAFilmThatIsNoLongerChosenClose() {
        toDelete()
        graph.library.hidden.value = setOf(2)
        settle()
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB)), way)
        graph.library.hidden.value = emptySet()
        settle()
        on(Destination.Film(2))
        graph.library.hidden.value = setOf(2)
        settle()
        assertEquals(Destination.Library(Samples.USB), here)
        assertTrue("its row stays", stillThere)
    }

    @Test
    fun choosingMoreVideosLooksAgain() {
        start(listOf(Samples.spring), at = Destination.Library(Samples.USB))
        graph.library.access.value = VideoAccess.SELECTED
        settle()
        val before = graph.library.rescans
        answer = {
            // A person takes a while.
            android.os.SystemClock.sleep(2_000)
            emptyMap<String, Boolean>()
        }
        tap("Choose more videos")
        assertEquals(before + 1, graph.library.rescans)
        assertNull("not the settings", shadowOf(compose.activity).nextStartedActivity)
    }

    // ---- Delete, while it runs

    @Test
    fun aFilmErasedFromElsewhereClosesItsDeletePage() {
        toDelete()
        graph.videos.films.value = graph.videos.films.value.filter { it.id != 2L }
        settle()
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB)), way)
    }

    @Test
    fun thereIsNoTurningBackWhileItIsErased() {
        toDelete()
        val end = kotlinx.coroutines.CompletableDeferred<Unit>()
        graph.library.deleteWaits = end
        tap("Delete video")
        compose.onNodeWithText("Keep it").assertDoesNotExist()
        compose.onNodeWithText("Delete video").assertDoesNotExist()
        compose.onNodeWithText("Deleting…").assertExists()
        goBack()
        assertEquals(Destination.Delete(2), here)
        end.complete(Unit)
        settle()
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB)), way)
    }
}
