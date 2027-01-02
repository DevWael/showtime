package app.showtime.core

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.showtime.core.data.DataStoreSettingsRepository
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.data.RoomQueueRepository
import app.showtime.core.data.RoomRecentSearches
import app.showtime.core.data.RoomVideoStore
import app.showtime.core.data.SubtitleIndexRow
import app.showtime.core.data.SubtitleLineRow
import app.showtime.core.data.VideoRow
import app.showtime.core.data.VolumeRow
import app.showtime.core.data.ftsQuery
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.model.DriverSide
import app.showtime.core.model.PictureColours
import app.showtime.core.model.PictureFit
import app.showtime.core.model.RepeatMode
import app.showtime.core.model.Seats
import app.showtime.core.model.SortOrder
import app.showtime.core.model.SubtitleBackground
import app.showtime.core.model.SubtitleSize
import app.showtime.core.model.SubtitlesOn
import app.showtime.core.model.TrackChoice
import app.showtime.core.model.VolumeKind
import app.showtime.core.model.WhenCarStarts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class SettingsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun <T> withSettings(f: suspend (DataStoreSettingsRepository) -> T): T = runBlocking {
        val job = Job()
        val repository = DataStoreSettingsRepository(folder.root.resolve("settings.json"), CoroutineScope(Dispatchers.IO + job))
        repository.loaded.first { it }
        f(repository).also { job.cancelAndJoin() }
    }

    private val everythingChanged = AppSettings(
        driverSide = DriverSide.RIGHT,
        whenCarStarts = WhenCarStarts.START_PLAYING,
        dayNight = DayNight.DAY,
        brightness = 62,
        fit = PictureFit.FILL_SCREEN,
        colours = PictureColours.VIVID,
        dimAtNight = false,
        dimWhenPaused = false,
        seats = Seats.BACK,
        clearerVoices = true,
        softenLoudScenes = true,
        audioLanguage = "it",
        speed = 1.25f,
        subtitlesOn = SubtitlesOn.WHEN_I_ASK,
        subtitleLanguage = "pt",
        subtitleSize = SubtitleSize.LARGE,
        subtitleBackground = SubtitleBackground.NONE,
        playOneAfterAnother = false,
        repeat = RepeatMode.ALL,
        sort = SortOrder.LONGEST,
        libraryVolumeId = "usb",
        welcomed = true,
    )

    @Test
    fun roundTrip() {
        assertEquals(AppSettings(), withSettings { it.settings.value })
        withSettings { repository -> repository.update { everythingChanged } }
        assertEquals(everythingChanged, withSettings { it.settings.value })
    }

    @Test
    fun aValueFromANewerVersionFallsBack() {
        folder.root.resolve("settings.json").writeText("""{"sort":"BY_COLOUR","speed":1.5,"new":true}""")
        assertEquals(AppSettings(speed = 1.5f), withSettings { it.settings.value })
    }

    @Test
    fun aBrokenFileStartsAfresh() {
        folder.root.resolve("settings.json").writeText("not json")
        assertEquals(AppSettings(), withSettings { it.settings.value })
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DatabaseTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(), ShowtimeDatabase::class.java,
    ).build()
    private val job = Job()
    private val store = RoomVideoStore(db.videos()) { 1_000 }
    private val queue = RoomQueueRepository(db.queue(), CoroutineScope(Dispatchers.IO + job))

    @Before
    fun fill() = runBlocking {
        db.volumes().upsert(VolumeRow("usb", VolumeKind.USB, true, 64, 38, 0))
        db.volumes().upsert(VolumeRow("sd", VolumeKind.SD, true, 128, 97, 0))
        store.upsert("usb", listOf(row("a.mp4"), row("b.mp4"), row("c.mp4")), removeMissing = true)
        store.upsert("sd", listOf(row("d.mp4")), removeMissing = true)
    }

    @After
    fun close() = runBlocking {
        job.cancelAndJoin()
        db.close()
    }

    private fun row(path: String, added: Long = 0) = VideoRow(
        volumeId = "", path = path, uri = "content://$path", title = path.dropLast(4), fileName = path, folder = null,
        durationMs = 60_000, width = 1, height = 1, sizeBytes = 1, addedAt = added, modifiedAt = 0, fromCamera = false,
        subtitleLanguages = listOf("en", "it"),
    )

    private suspend fun id(title: String) = store.observe().first().first { it.title == title }.id
    private suspend fun titles() = db.queue().views().map { it.video.title }

    @Test
    fun aNewScanKeepsWhatTheViewerDid() = runBlocking {
        val a = id("a")
        store.savePosition(a, 20_000)
        // The scan does not know the languages.
        val again = row("a.mp4").copy(uri = "content://new", subtitleLanguages = emptyList())
        store.upsert("usb", listOf(again, row("e.mp4")), removeMissing = true)
        val after = store.find(a)!!
        assertEquals(20_000, after.positionMs)
        assertEquals("content://new", after.uri)
        assertEquals(listOf("en", "it"), after.subtitleLanguages)
        assertEquals(setOf("a", "e", "d"), store.observe().first().map { it.title }.toSet())
    }

    @Test
    fun aLengthIsOnlyLearntWhereThereIsNone() = runBlocking {
        store.upsert("usb", listOf(row("old.wmv").copy(title = "old", durationMs = 0)), removeMissing = false)
        val old = id("old")
        store.savePosition(old, 20_000)
        store.observe("usb").test {
            assertEquals(0, awaitItem().first { it.id == old }.durationMs)
            store.saveLength(old, 80_000)
            val now = awaitItem().first { it.id == old }
            assertEquals("the lists hear of it", listOf(80_000L, 20_000L), listOf(now.durationMs, now.positionMs))
            assertEquals(0.25f, now.progress)
            cancelAndIgnoreRemainingEvents()
        }
        store.saveLength(old, 90_000)
        assertEquals("the first one stays", 80_000, store.find(old)!!.durationMs)
        assertFalse(store.saveLength(old, 90_000, instead = 70_000))
        assertEquals("nor does another one go", 80_000, store.find(old)!!.durationMs)
        assertTrue(store.saveLength(old, 90_000, instead = 80_000))
        assertEquals("only what the player said itself", 90_000, store.find(old)!!.durationMs)
        store.saveLength(id("a"), 90_000)
        assertEquals("known before", 60_000, store.find(id("a"))!!.durationMs)
        store.upsert("usb", listOf(row("no.wmv").copy(title = "no", durationMs = 0)), removeMissing = false)
        for (ms in listOf(0L, -1L, Long.MIN_VALUE + 1)) store.saveLength(id("no"), ms)
        assertEquals(0, store.find(id("no"))!!.durationMs)
        store.remove(old)
        store.saveLength(old, 80_000)
        assertNull("gone meanwhile", store.find(old))
    }

    @Test
    fun aNewScanKeepsALengthTheSameFileHas() = runBlocking {
        val scanned = row("old.wmv").copy(title = "old", durationMs = 0)
        suspend fun scan(row: VideoRow) = store.upsert("usb", listOf(row), removeMissing = false)
        scan(scanned)
        val old = id("old")
        suspend fun length() = store.find(old)!!.durationMs
        store.saveLength(old, 80_000)
        scan(scanned.copy(uri = "content://new"))
        assertEquals(80_000, length())
        scan(scanned.copy(durationMs = 81_000))
        assertEquals("the scan knows better", 81_000, length())
        // Another file under the same name. Its length is learnt anew.
        for (other in listOf(scanned.copy(sizeBytes = 2), scanned.copy(sizeBytes = 2, modifiedAt = 7))) {
            scan(other)
            assertEquals(0, length())
            store.saveLength(old, 70_000)
            assertEquals(70_000, length())
        }
    }

    @Test
    fun watchedAndStartedAgain() = runBlocking {
        val a = id("a")
        store.savePosition(a, 59_000)
        store.markWatched(a)
        assertEquals(true to 0L, store.find(a)!!.let { it.watched to it.positionMs })
        store.savePosition(a, 5_000)
        assertFalse(store.find(a)!!.watched)
    }

    @Test
    fun aDriveThatIsOutTurnsItsFilmsGrey() = runBlocking {
        db.volumes().setMounted(listOf("sd"))
        assertFalse(store.find(id("a"))!!.available)
        assertTrue(store.find(id("d"))!!.available)
    }

    @Test
    fun queueAddMoveRemoveUndo() = runBlocking {
        val (a, b, c) = listOf(id("a"), id("b"), id("c"))
        assertEquals(0, queue.add(a).index)
        queue.add(b)
        val third = queue.add(c)
        assertEquals(2, third.index)
        queue.move(third.entryId, 0)
        assertEquals(listOf("c", "a", "b"), titles())

        val before = db.queue().rows()
        val taken = queue.remove(before[1].entryId)!!
        assertEquals(listOf("c", "b"), titles())
        queue.putBack(taken)
        queue.putBack(taken)
        assertEquals(before, db.queue().rows())

        // The same film twice, and undo of an add.
        val again = queue.addAt(a, 0)
        assertEquals(listOf("a", "c", "a", "b"), titles())
        queue.remove(again.entryId)
        assertEquals(listOf("c", "a", "b"), titles())
        assertNull(queue.remove(999))

        queue.replaceAll(listOf(b, a))
        assertEquals(listOf("b", "a"), titles())
    }

    @Test
    fun aFilmRemovedInTheMeantimeIsGone() = runBlocking {
        val (a, b) = listOf(id("a"), id("b"))
        queue.add(a)
        queue.add(b)
        val taken = queue.remove(db.queue().rows().first().entryId)!!
        store.remove(a)
        assertFalse(queue.putBack(taken))
        assertTrue(queue.add(a).gone)
        assertTrue(queue.addAt(a, 0).gone)
        assertEquals(listOf("b"), titles())
        queue.replaceAll(listOf(a, id("c"), b))
        assertEquals(listOf("c", "b"), titles())

        val last = queue.remove(db.queue().rows().last().entryId)!!
        assertTrue(queue.putBack(last))
        assertFalse(queue.add(b).gone)
        assertEquals(listOf("c", "b", "b"), titles())
    }

    @Test
    fun playingAllKeepsTheList() = runBlocking {
        val (a, b, c, d) = listOf("a", "b", "c", "d").map { id(it) }
        // Nothing in the list yet.
        assertEquals(a, queue.playAll(listOf(a, b, c)))
        assertEquals(listOf("b", "c"), titles())

        // What was there stays, behind the new ones and in its old order.
        queue.replaceAll(listOf(d, c))
        val old = db.queue().rows()
        assertEquals(a, queue.playAll(listOf(a, b)))
        assertEquals(listOf("b", "d", "c"), titles())
        assertEquals(old.map { it.entryId }, db.queue().rows().drop(1).map { it.entryId })

        // A film in the list moves, also when it was in there twice. The first one plays now.
        queue.replaceAll(listOf(c, a, d, b, c))
        assertEquals(a, queue.playAll(listOf(a, c, b)))
        assertEquals(listOf("c", "b", "d"), titles())
        assertEquals(listOf(0, 1, 2), db.queue().rows().map { it.position })
    }

    @Test
    fun playingAllPassesOverWhatCannotPlay() = runBlocking {
        val (a, b, c, d) = listOf("a", "b", "c", "d").map { id(it) }
        queue.add(c)
        store.remove(a)
        assertEquals("the first one is gone", b, queue.playAll(listOf(a, b, c)))
        assertEquals(listOf("c"), titles())
        // Only the card is in, and only d is on it.
        db.volumes().setMounted(listOf("sd"))
        assertEquals(d, queue.playAll(listOf(b, d, c)))
        assertEquals(listOf("c"), titles())
        assertNull(queue.playAll(listOf(b, c)))
        assertEquals("nothing to play, nothing changed", listOf("c"), titles())
    }

    @Test
    fun takeNextPassesOverAMissingDrive() = runBlocking {
        queue.replaceAll(listOf(id("a"), id("d"), id("b")))
        db.volumes().setMounted(listOf("sd"))
        assertEquals("d", queue.takeNext()!!.video.title)
        assertNull(queue.takeNext())
        assertEquals(listOf("a", "b"), titles())
    }

    @Test
    fun deletingAFilmTakesItOffTheQueue() = runBlocking {
        queue.add(id("a"))
        queue.add(id("b"))
        queue.entries.test {
            do { val list = awaitItem() } while (list.size < 2)
            store.remove(id("a"))
            var list = awaitItem()
            while (list.size != 1) list = awaitItem()
            assertEquals("b", list.single().video.title)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun trackChoices() = runBlocking {
        val a = id("a")
        assertEquals(TrackChoice(a), store.trackChoice(a))
        val choice = TrackChoice(a, "s1", false, "a2", 500)
        store.saveTrackChoice(choice)
        assertEquals(choice, store.trackChoice(a))
    }

    @Test
    fun spokenLines() = runBlocking {
        val a = id("a")
        fun line(at: Long, text: String) =
            SubtitleLineRow(videoId = a, language = "en", startMs = at, endMs = at + 1, text = text)
        db.subtitles().replace(
            SubtitleIndexRow(a, "v1", 3, 0),
            listOf(line(2, "You are Franck."), line(1, "I’ve come a long way for you, Franck."), line(3, "Señor?")),
        )
        suspend fun find(q: String) = db.subtitles().find(ftsQuery(q)!!).map { it.startMs }
        assertEquals(listOf(1L, 2L), find("franck"))
        assertEquals(listOf(1L), find("come a lo"))
        assertEquals(listOf(3L), find("senor"))
        db.subtitles().replace(SubtitleIndexRow(a, "v2", 1, 0), listOf(line(9, "Nobody")))
        assertEquals(emptyList<Long>(), find("franck"))
        store.remove(a)
        assertEquals(emptyList<Long>(), find("nobody"))
    }

    @Test
    fun recentSearches() = runBlocking {
        var now = 0L
        val recent = RoomRecentSearches(db.recentSearches()) { ++now }
        listOf("Franck", "sintel", " franck ", "").forEach { recent.add(it) }
        assertEquals(listOf("franck", "sintel"), recent.recent.first())
        recent.clear()
        assertEquals(emptyList<String>(), recent.recent.first())
    }
}
