package app.showtime.screens

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.showtime.core.model.AppSettings
import app.showtime.core.model.ScanState
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.MenuShell
import app.showtime.testing.DesignFiles
import app.showtime.testing.FakeLibrary
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeThumbnails
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import org.junit.Test

/** The library's own screens, next to their pictures. */
class LibraryScreens : ScreenTest() {
    /** Films and volumes, before anything asks for them. */
    private fun fill(films: List<Video>, volumes: List<app.showtime.core.model.Volume> = Samples.volumes) {
        graph.videos = FakeVideoStore(films)
        graph.library = FakeLibrary(graph.videos, volumes)
        graph.settings.settings.value = AppSettings(welcomed = true)
    }

    private fun pictures(f: (Video) -> String?) {
        graph.thumbnails = object : FakeThumbnails() {
            override suspend fun poster(v: Video, widthPx: Int): Bitmap? =
                (f(v) ?: return super.poster(v, widthPx)).let(DesignFiles::img)
            override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? =
                if (v.id == 1L) DesignFiles.img("cosmos-hero") else poster(v, widthPx)
        }
    }

    @Composable
    private fun InShell(item: MenuItem, page: @Composable () -> Unit) {
        val queue by graph.queue.entries.collectAsState()
        MenuShell(item, queue.size, queue.isNotEmpty() && queue.none { it.video.available }, {}) {
            Box(Modifier.weight(1f).fillMaxHeight()) { page() }
        }
        graph.modules.library.Overlay()
    }

    // ---- Home

    private fun home(out: Boolean = false) {
        val films = listOf(Samples.cosmos, Samples.sintel, Samples.tears, Samples.glacier, Samples.caminandes)
            .map { it.copy(available = !out) }
        fill(films, if (out) listOf(Samples.usb.copy(mounted = false), Samples.sd, Samples.tablet) else Samples.volumes)
        graph.queue = FakeQueue(Samples.queue.map { it.copy(video = it.video.copy(available = !out)) })
        pictures { null }
    }

    @Composable private fun Home() = InShell(MenuItem.HOME) { graph.modules.library.Home() }

    @Test fun main() { home(); screenTest("Main", mostDifferent = 2.0) { Home() } }
    @Test fun homeDay() { home(); screenTest("HomeDay", day = true, mostDifferent = 3.0) { Home() } }
    @Test fun homeSmall() { home(); screenTest("HomeSmall", compact = true, mostDifferent = 3.0) { Home() } }
    @Test fun homeSmallDay() { home(); screenTest("Home-small-day", compact = true, day = true) { Home() } }
    @Test fun homeOut() { home(out = true); screenTest("HomeOut", mostDifferent = 3.5) { Home() } }

    private fun homeTurnedRound() {
        home()
        graph.thumbnails = object : FakeThumbnails() {
            override suspend fun frame(v: Video, atMs: Long, widthPx: Int) = DesignFiles.img("franck-left")
        }
    }

    // The sheep is cut out by hand in the picture.
    @Test fun homeRight() { homeTurnedRound(); screenTest("HomeRight", rightHand = true, mostDifferent = 18.0) { Home() } }
    @Test fun homeSmallRight() {
        homeTurnedRound()
        screenTest("Home-small-right", compact = true, rightHand = true) { Home() }
    }

    @Test
    fun homeNew() {
        val new = listOf(Samples.coffee, Samples.sintel, Samples.tears, Samples.spring, Samples.caminandes)
            .mapIndexed { i, v -> v.copy(positionMs = 0, lastPlayedAt = null, watched = false, addedAt = 100L - i) }
        fill(new)
        graph.queue = FakeQueue(emptyList())
        pictures { if (it.id == 7L) "coffee-cafe" else null }
        screenTest("HomeNew", mostDifferent = 2.5) { Home() }
    }

    @Test
    fun homeOutWithoutAnotherDrive() {
        home(out = true)
        graph.library.volumes.value = listOf(Samples.usb.copy(mounted = false), Samples.tablet.copy(videoCount = 0))
        screenTest("HomeOut-nothing-else") { Home() }
    }

    @Test
    fun homeLongName() {
        fill(listOf(Samples.forest.copy(positionMs = 20_000, lastPlayedAt = 5), Samples.road, Samples.river))
        screenTest("Home-long-name") { Home() }
    }

    @Test
    fun homeEmpty() {
        fill(emptyList())
        screenTest("Home-empty") { Home() }
    }

    private fun homeEmpty(name: String, vararg drives: app.showtime.core.model.Volume, compact: Boolean = false, rightHand: Boolean = false) {
        fill(emptyList(), (drives.toList() + Samples.tablet).map { it.copy(videoCount = 0) })
        screenTest(name, compact = compact, rightHand = rightHand) { Home() }
    }

    @Test fun homeEmptyNoDrive() = homeEmpty("Home-empty-no-drive")
    @Test fun homeEmptyUsb() = homeEmpty("Home-empty-usb", Samples.usb)
    @Test fun homeEmptyCardSmall() { homeEmpty("Home-empty-card-small", Samples.sd, compact = true); assertFits("Look again") }
    @Test fun homeEmptyDrivesRight() = homeEmpty("Home-empty-drives-right", Samples.usb, Samples.sd, rightHand = true)

    // ---- Library

    /** Two folders and 19 films: 21 items, 42 videos. */
    private val shelf: List<Video> = buildList {
        fun inFolder(name: String, count: Int, first: List<Video>) {
            first.forEachIndexed { i, v -> add(v.copy(id = size + 1L, folder = name, addedAt = 1_000L - i)) }
            repeat(count - first.size) { i -> add(first[0].copy(id = size + 1L, folder = name, addedAt = 900L - i)) }
        }
        inFolder("Trips/Alps by air", 14, listOf(Samples.road, Samples.glacier, Samples.lake))
        inFolder("For the kids", 9, listOf(Samples.caminandes, Samples.coffee, Samples.spring).map { it.copy(addedAt = 0) })
        listOf(Samples.coffee, Samples.cosmos, Samples.sintel, Samples.tears, Samples.spring, Samples.caminandes, Samples.grandad)
            .forEachIndexed { i, v -> add(v.copy(id = size + 1L, folder = null, addedAt = 500L - i)) }
        repeat(12) { i -> add(Samples.valley.copy(id = size + 1L, folder = null, title = "Valley $i", addedAt = 400L - i)) }
    }

    private fun library(out: Boolean = false) {
        fill(
            shelf.map { it.copy(available = !out) },
            if (out) listOf(Samples.usb.copy(mounted = false), Samples.sd, Samples.tablet) else Samples.volumes,
        )
        val names = mapOf(
            "12 Aug 2026, 10:32" to "t-a-road", "Above the glacier" to "t-a-peaks", "Lake at dusk" to "t-a-island",
            "Caminandes 3" to "t-cam3", "Coffee Run" to "t-coffee", "Spring" to "t-spring2", "Cosmos Laundromat" to "t-cosmos",
            "Sintel" to "t-sintel2", "Tears of Steel" to "t-tears",
        )
        pictures { names[it.title] ?: "t-a-valley" }
    }

    @Composable private fun Library(volume: String = Samples.USB) =
        InShell(MenuItem.LIBRARY) { graph.modules.library.Library(Destination.Library(volume)) }

    // The count is on two lines now, and the chevrons are centred: docs/DESIGN-NOTES.md.
    @Test fun library_() { library(); screenTest("Library", mostDifferent = 3.0) { Library() } }
    @Test fun libraryDay() { library(); screenTest("LibraryDay", day = true, mostDifferent = 3.5) { Library() } }
    @Test fun librarySmall() { library(); screenTest("Library-small", compact = true) { Library() }; assertWhole("Cosmos Laundromat", "Tears of Steel"); assertFits("Tears of Steel", "USB drive", "SD card", "This tablet", "42", "118") }
    @Test fun libraryRight() { library(); screenTest("Library-right", rightHand = true) { Library() } }
    @Test fun libraryOut() { library(out = true); screenTest("Library-out") { Library() } }
    @Test fun libraryOutDay() { library(out = true); screenTest("Library-out-day", day = true) { Library() } }
    @Test fun libraryOutSmall() { library(out = true); screenTest("Library-out-small", compact = true) { Library() } }

    /** Every mark on it is an SD card. */
    @Test
    fun libraryCardOut() {
        library()
        graph.videos.films.value = shelf.map { it.copy(available = false, volumeId = Samples.SD, volumeKind = VolumeKind.SD) }
        graph.library.volumes.value = listOf(Samples.usb, Samples.sd.copy(mounted = false), Samples.tablet)
        screenTest("Library-card-out") { Library(Samples.SD) }
    }

    @Test
    fun homeCardOut() {
        home(out = true)
        graph.videos.films.value = graph.videos.films.value.map { it.copy(volumeId = Samples.SD, volumeKind = VolumeKind.SD) }
        graph.library.volumes.value = listOf(Samples.usb, Samples.sd.copy(mounted = false), Samples.tablet)
        screenTest("Home-card-out", compact = true) { Home() }
    }

    @Test
    fun libraryFourDrives() {
        library()
        graph.library.volumes.value = listOf(Samples.usb, Samples.usb.copy(id = "usb-2", videoCount = 3), Samples.sd, Samples.tablet)
        screenTest("Library-four-drives", compact = true) { Library() }
    }

    @Test
    fun libraryChosenOnly() {
        fill(shelf.takeLast(3))
        graph.library.access.value = VideoAccess.SELECTED
        screenTest("Library-chosen-only") { Library() }
    }

    @Test
    fun libraryEmptyDrive() {
        library()
        graph.library.folderPicker = Intent("pick")
        screenTest("Library-nothing-here") { Library(Samples.SD) }
    }

    @Test
    fun sort() {
        library()
        screenTest("Sort", mostDifferent = 2.5, before = {
            compose.onNodeWithContentDescription("Sort by: Newest").performClick()
        }) { Library() }
    }

    @Test
    fun sortSmallRight() {
        library()
        screenTest("Sort-small-right", compact = true, rightHand = true, before = {
            compose.onNodeWithContentDescription("Sort by: Newest").performClick()
        }) { Library() }
    }

    // ---- Folder

    private fun folder(out: Boolean = false) {
        val first = listOf(Samples.lake, Samples.glacier, Samples.forest, Samples.road, Samples.river, Samples.valley)
        val nov14 = 1_794_650_000_000L
        val films = first.mapIndexed { i, v -> v.copy(addedAt = nov14 - i) } +
            List(8) { Samples.valley.copy(id = 50L + it, addedAt = nov14 - 100 - it) }
        fill(films.map { it.copy(available = !out) })
        pictures { if (it.id >= 50) "t-a-valley" else null }
    }

    @Composable private fun Folder() =
        InShell(MenuItem.LIBRARY) { graph.modules.library.Folder(Destination.Folder(Samples.USB, "Alps by air")) }

    @Test fun folder_() { folder(); screenTest("Folder", mostDifferent = 3.0) { Folder() } }
    @Test fun folderDay() { folder(); screenTest("Folder-day", day = true) { Folder() } }
    @Test fun folderSmall() { folder(); screenTest("Folder-small", compact = true) { Folder() } }
    @Test fun folderRight() { folder(); screenTest("Folder-right", rightHand = true) { Folder() } }
    @Test fun folderOut() { folder(out = true); screenTest("Folder-out") { Folder() } }

    // ---- Film

    private fun film(change: (Video) -> Video = { it }) {
        fill(listOf(Samples.sintel.copy(positionMs = 345_000).let(change)))
        graph.queue = FakeQueue(Samples.queue.take(2))
    }

    @Composable private fun Film() = InShell(MenuItem.LIBRARY) { graph.modules.library.Film(Destination.Film(2)) }

    @Test fun film_() { film(); screenTest("Film", mostDifferent = 2.5) { Film() } }
    @Test fun filmDay() { film(); screenTest("Film-day", day = true) { Film() } }
    @Test fun filmSmall() { film(); screenTest("Film-small", compact = true) { Film() } }
    @Test fun filmRight() { film(); screenTest("Film-right", rightHand = true) { Film() } }
    @Test fun filmOut() { film { it.copy(available = false) }; screenTest("Film-out") { Film() } }

    @Test
    fun filmNewWithALongName() {
        film {
            it.copy(
                title = Samples.forest.title + ", as seen from the other side of the valley", positionMs = 0,
                subtitleLanguages = emptyList(), fileName = "Snow_forest_above_the_village_second_flight_as_seen.mp4",
            )
        }
        screenTest("Film-long-name") { Film() }
    }

    private fun add() = compose.onNodeWithText("Add to Up next").performClick().let { }

    // The bar that covered the picture is gone: docs/DESIGN-NOTES.md.
    @Test fun added() { film(); screenTest("Added", mostDifferent = 13.5, before = ::add) { Film() } }
    @Test fun addedSmall() { film(); screenTest("Added-small", compact = true, before = ::add) { Film() } }

    // ---- Full-screen messages

    @Test fun delete() { fill(Samples.films); screenTest("Delete", mostDifferent = 2.5) { graph.modules.library.Delete(Destination.Delete(2)) } }
    @Test fun deleteRight() { fill(Samples.films); screenTest("Delete-right", rightHand = true) { graph.modules.library.Delete(Destination.Delete(2)) } }

    @Test
    fun deleteSmallLongName() {
        fill(Samples.films)
        screenTest("Delete-small", compact = true) { graph.modules.library.Delete(Destination.Delete(9)) }
    }

    private fun new() {
        fill(emptyList(), listOf(Samples.tablet.copy(videoCount = 0)))
        graph.settings.settings.value = AppSettings()
    }

    @Test fun welcome() { new(); screenTest("Welcome", mostDifferent = 2.5) { graph.modules.library.Welcome() } }
    @Test fun welcomeDay() { new(); screenTest("WelcomeDay", day = true, mostDifferent = 2.5) { graph.modules.library.Welcome() } }

    @Test
    fun welcomeSmall() {
        new()
        screenTest("Welcome-small", compact = true) { graph.modules.library.Welcome() }
        assertFits("Use videos on this tablet")
    }

    @Test
    fun permissionSmall() {
        new()
        graph.library.access.value = VideoAccess.NONE
        screenTest("Permission-small", compact = true) { graph.modules.library.Permission() }
        assertFits("Allow videos", "Go back")
    }

    @Test
    fun homeStillLooking() {
        fill(emptyList())
        graph.library.scan.value = ScanState.Reading(0, null, Samples.USB)
        graph.modules.library.showedReading = true
        screenTest("Home-still-looking", compact = true) { Home() }
    }

    @Test
    fun driveNotListed() {
        fill(emptyList(), listOf(Samples.sd.copy(videoCount = 0), Samples.tablet))
        graph.library.unseen += Samples.SD
        graph.library.folderPicker = Intent("pick")
        screenTest("EmptyDrive-not-listed", compact = true) { graph.modules.library.EmptyDrive(Destination.EmptyDrive(Samples.SD)) }
        assertFits("Choose folder", "This tablet")
    }

    @Test
    fun driveNotListedWithoutAPicker() {
        fill(emptyList(), listOf(Samples.usb.copy(videoCount = 0), Samples.tablet))
        graph.library.unseen += Samples.USB
        screenTest("EmptyDrive-not-listed-no-picker") { Empty() }
        assertFits("This tablet")
    }

    private fun notListed(compact: Boolean) {
        library()
        graph.library.unseen += Samples.SD
        graph.library.folderPicker = Intent("pick")
        screenTest(if (compact) "Library-not-listed-small" else "Library-not-listed", compact = compact) { Library(Samples.SD) }
        assertFits("Choose folder", "We cannot see its videos yet")
    }

    @Test fun libraryNotListed() = notListed(compact = false)
    @Test fun libraryNotListedSmall() = notListed(compact = true)

    @Test
    fun deleteRunning() {
        fill(Samples.films)
        graph.library.deleteWaits = kotlinx.coroutines.CompletableDeferred()
        screenTest("Delete-running", before = { compose.onNodeWithText("Delete video").performClick() }) {
            graph.modules.library.Delete(Destination.Delete(2))
        }
    }

    private fun deleteBlocked(name: String, compact: Boolean = false, rightHand: Boolean = false) {
        fill(Samples.films)
        graph.library.deleteResult = app.showtime.core.model.DeleteResult.NeedsPermission
        val owner = object : androidx.activity.result.ActivityResultRegistryOwner {
            override val activityResultRegistry = object : androidx.activity.result.ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I,
                    options: androidx.core.app.ActivityOptionsCompat?,
                ) {
                    dispatchResult(requestCode, false)
                }
            }
        }
        screenTest(name, compact = compact, rightHand = rightHand, before = { compose.onNodeWithText("Delete video").performClick() }) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides owner) {
                graph.modules.library.Delete(Destination.Delete(2))
            }
        }
        compose.onNodeWithText("Open settings").assertExists()
    }

    @Test fun deleteNotAllowed() = deleteBlocked("Delete-not-allowed")
    @Test fun deleteNotAllowedSmall() = deleteBlocked("Delete-not-allowed-small", compact = true)
    @Test fun deleteNotAllowedRight() = deleteBlocked("Delete-not-allowed-right", rightHand = true)

    @Test
    fun filmSubtitlesUnknown() {
        film { it.copy(subtitleLanguages = listOf("und")) }
        screenTest("Film-subtitles-unknown") { Film() }
    }

    @Test
    fun filmSubtitlesUnknownSmall() {
        film { it.copy(subtitleLanguages = listOf("und")) }
        screenTest("Film-subtitles-unknown-small", compact = true) { Film() }
    }

    /** More videos than most sticks hold. */
    private fun manyVideos(compact: Boolean) {
        library()
        graph.library.volumes.value = Samples.volumes.map { it.copy(videoCount = 12_345) }
        screenTest(if (compact) "Library-many-small" else "Library-many", compact = compact) { Library() }
        assertFits("USB drive", "SD card", "This tablet")
    }

    @Test fun libraryMany() = manyVideos(compact = false)
    @Test fun libraryManySmall() = manyVideos(compact = true)

    @Test
    fun permission() {
        new()
        graph.library.access.value = VideoAccess.NONE
        screenTest("Permission", mostDifferent = 2.5) { graph.modules.library.Permission() }
    }

    private fun reading(state: ScanState) {
        fill(emptyList())
        graph.library.scan.value = state
    }

    @Composable private fun Reading() = graph.modules.library.Reading(Destination.Reading(Samples.USB))

    @Test fun reading_() { reading(ScanState.Reading(31, .72f, Samples.USB)); screenTest("Reading", mostDifferent = 2.5) { Reading() } }
    @Test fun readingFirst() { reading(ScanState.Reading(0, null, Samples.USB)); screenTest("Reading-first", compact = true) { Reading() } }

    @Test
    fun folderQuestion() {
        reading(ScanState.NeedsFolder(Samples.usb))
        graph.library.folderPicker = Intent("pick")
        screenTest("Folder-question") { Reading() }
    }

    @Test
    fun folderQuestionSmallDay() {
        reading(ScanState.NeedsFolder(Samples.sd.copy(kind = VolumeKind.SD)))
        graph.library.folderPicker = Intent("pick")
        screenTest("Folder-question-small", compact = true, day = true) { Reading() }
    }

    private fun empty(files: Int?) {
        fill(emptyList(), listOf(Samples.usb.copy(videoCount = 0), Samples.sd))
        graph.library.files = files
    }

    @Composable private fun Empty() = graph.modules.library.EmptyDrive(Destination.EmptyDrive(Samples.USB))

    @Test fun emptyDrive() { empty(214); screenTest("EmptyDrive", mostDifferent = 2.5) { Empty() } }
    @Test fun emptyDriveUnknown() { empty(null); screenTest("EmptyDrive-small", compact = true) { Empty() } }
}
