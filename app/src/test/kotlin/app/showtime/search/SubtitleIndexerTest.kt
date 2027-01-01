package app.showtime.search

import android.app.Application
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.data.RoomVideoStore
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.data.SubtitleIndexRow
import app.showtime.core.data.VideoRow
import app.showtime.core.data.VideoStore
import app.showtime.core.data.VolumeRow
import app.showtime.core.model.Video
import app.showtime.core.model.VolumeKind
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SubtitleIndexerTest {
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(), ShowtimeDatabase::class.java,
    ).build()
    private val videos = RoomVideoStore(db.videos())
    private val source = Drive()
    private val indexer = SubtitleIndexer(db, videos, source, Dispatchers.IO)
    private val job = Job()
    private val scope = CoroutineScope(Dispatchers.IO + job)

    /** A drive in memory. */
    private class Drive : SubtitleSource {
        /** By the film's file name: its subtitle files with their text. */
        val files = mutableMapOf<String, List<Pair<SubtitleFile, String>>>()
        val inside = mutableMapOf<String, InsideFilm>()
        val reads = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Volatile var out = false
        @Volatile var whileReading: (Video, () -> Unit) -> Unit = { _, _ -> }

        override fun besides(film: Video) = if (out) null else files[film.fileName].orEmpty().map { it.first }
        override fun readFile(file: SubtitleFile, goOn: () -> Unit): ByteArray {
            if (out) throw IOException("gone")
            return files.values.flatten().first { it.first == file }.second.toByteArray()
        }

        override fun readFilm(film: Video, goOn: () -> Unit): InsideFilm {
            reads += film.fileName
            whileReading(film, goOn)
            if (out) throw IOException("gone")
            return inside[film.fileName] ?: InsideFilm(emptyList(), emptyList())
        }
    }

    private fun srt(vararg lines: Pair<Long, String>) = lines.joinToString("\n\n") { (at, text) ->
        "00:00:%02d,000 --> 00:00:%02d,000\n%s".format(at, at + 1, text)
    }

    private fun file(name: String, language: String?, modified: Long = 1) = SubtitleFile(Uri.parse("file:///$name"), name, language, 10, modified)
    private fun row(name: String, added: Long, volume: String = "usb", size: Long = 1) = VideoRow(
        volumeId = volume, path = name, uri = "content://$name", title = name.substringBefore('.'), fileName = name, folder = null,
        durationMs = 60_000, width = 1, height = 1, sizeBytes = size, addedAt = added, modifiedAt = 0, fromCamera = false,
        subtitleLanguages = emptyList(),
    )

    @Before
    fun fill() = runBlocking {
        db.volumes().upsert(VolumeRow("usb", VolumeKind.USB, true, 64, 38, 0))
        db.volumes().upsert(VolumeRow("sd", VolumeKind.SD, true, 64, 38, 0))
        videos.upsert("usb", listOf(row("a.mkv", 3), row("b.mkv", 2)), true)
        videos.upsert("sd", listOf(row("c.mkv", 1, "sd")), true)
        source.files["a.mkv"] = listOf(file("a.en.srt", "en") to srt(1L to "You are Franck.", 9L to "Señor?"))
        source.inside["b.mkv"] = InsideFilm(listOf(InsideFilm.Track("ar", listOf(TimedLine(5_000, 6_000, "يا صَدِيقِي")))), listOf("ar", "fr"))
    }

    @After
    fun close() = runBlocking {
        job.cancelAndJoin()
        db.close()
    }

    private suspend fun film(name: String) = videos.observe().first().first { it.fileName == name }
    private suspend fun lines(q: String) = indexer.find(q).map { it.startMs to it.text }

    @Test
    fun linesFromFilesAndFromInsideTheFilm() = runBlocking {
        assertEquals(SubtitleIndexer.Outcome.DONE, indexer.read(film("a.mkv")))
        assertEquals(SubtitleIndexer.Outcome.DONE, indexer.read(film("b.mkv")))
        assertEquals(listOf(1_000L to "You are Franck."), lines("franck"))
        assertEquals(listOf(9_000L to "Señor?"), lines("senor"))
        assertEquals("vowel signs do not matter, and the line comes back as it is", listOf(5_000L to "يا صَدِيقِي"), lines("صديقي"))
        assertEquals(listOf("en"), film("a.mkv").subtitleLanguages)
        assertEquals("also those which are only pictures", listOf("ar", "fr"), film("b.mkv").subtitleLanguages)
    }

    @Test
    fun unchangedFilmsAreNotReadAgain() = runBlocking {
        val a = film("a.mkv")
        indexer.read(a)
        assertEquals(SubtitleIndexer.Outcome.UNCHANGED, indexer.read(a))
        assertEquals(listOf("a.mkv"), source.reads)
    }

    @Test
    fun aChangedFileReplacesTheOldLines() = runBlocking {
        indexer.read(film("a.mkv"))
        source.files["a.mkv"] = listOf(file("a.it.srt", "it", modified = 2) to srt(3L to "Sei Franck."))
        assertEquals(SubtitleIndexer.Outcome.DONE, indexer.read(film("a.mkv")))
        assertEquals(listOf(3_000L to "Sei Franck."), lines("franck"))
        assertEquals(listOf("it"), film("a.mkv").subtitleLanguages)
        // The film itself changed.
        videos.upsert("usb", listOf(row("a.mkv", 3, size = 2), row("b.mkv", 2)), true)
        assertEquals(SubtitleIndexer.Outcome.DONE, indexer.read(film("a.mkv")))
    }

    @Test
    fun aDriveThatGoesWhileReadingLeavesWhatWasKnown() = runBlocking {
        indexer.read(film("a.mkv"))
        source.files["a.mkv"] = listOf(file("a.en.srt", "en", modified = 2) to srt(3L to "New words."))
        source.whileReading = { _, _ -> source.out = true }
        assertEquals(SubtitleIndexer.Outcome.NOT_REACHED, indexer.read(film("a.mkv")))
        assertEquals(1, lines("franck").size)
        assertEquals(listOf("en"), film("a.mkv").subtitleLanguages)

        // It answers, but with nothing: the unit has unmounted it, and we have been told.
        source.out = false
        source.whileReading = { _, _ -> runBlocking { db.volumes().setMounted(listOf("sd")) } }
        assertEquals(SubtitleIndexer.Outcome.NOT_REACHED, indexer.read(film("a.mkv")))
        assertEquals(1, lines("franck").size)

        source.whileReading = { _, _ -> }
        db.volumes().setMounted(listOf("usb", "sd"))
        assertEquals(SubtitleIndexer.Outcome.DONE, indexer.read(film("a.mkv")))
        assertEquals(1, lines("new words").size)
    }

    @Test
    fun aFilmDeletedWhileReading() = runBlocking {
        val a = film("a.mkv")
        source.whileReading = { _, _ -> runBlocking { videos.remove(a.id) } }
        assertEquals(SubtitleIndexer.Outcome.NOT_REACHED, indexer.read(a))
        assertEquals(emptyList<Any>(), lines("franck"))
    }

    @Test
    fun theSameWordsInTwoSubtitlesAreOnePlace() = runBlocking {
        source.files["a.mkv"] = listOf(
            file("a.de.srt", "de") to srt(1L to "Franck, hallo.", 9L to "Franck!"),
            file("a.en.srt", "en") to srt(1L to "Franck, hello.", 30L to "Franck?"),
        )
        indexer.read(film("a.mkv"))
        assertEquals(listOf(1_000L, 9_000L, 30_000L), lines("franck").map { it.first })
    }

    @Test
    fun whateverIsTypedIsHarmless() = runBlocking {
        source.files["a.mkv"] = listOf(
            file("a.srt", null) to srt(1L to "I don't know, it's 100% not near you OR me", 5L to "東京に行く", 7L to "東の京"),
        )
        indexer.read(film("a.mkv"))
        for (typed in listOf("%", "_", "\"", "'", "*", "(", "a\" OR \"b", "NEAR/2", "-", ":", "\\", "text:x", "x'; DROP TABLE videos; --")) {
            assertEquals("[$typed]", 0, indexer.find(typed).size)
        }
        for (typed in listOf("100%", "don't", "dont", "DON’T KNOW", "not near", "or me", "\"know\"", "near", "it's")) {
            assertEquals("[$typed]", listOf(1_000L), indexer.find(typed).map { it.startMs })
        }
        assertEquals("letters that stand together", listOf(5_000L), indexer.find("東京").map { it.startMs })
        assertEquals("a file without a language", listOf(FilmSubtitles.UNKNOWN), film("a.mkv").subtitleLanguages)
    }

    private suspend fun waitUntil(what: String, done: suspend () -> Boolean) = try {
        withTimeout(5_000) { while (!done()) delay(10) }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("$what did not happen; read so far: ${source.reads}", e)
    }

    @Test
    fun newestFirstAndOnlyOnce() = runBlocking {
        scope.launch { indexer.keepUp(MutableStateFlow(true), restMs = 0) }
        waitUntil("all three") { source.reads.size == 3 }
        videos.savePosition(film("a.mkv").id, 5_000)
        delay(200)
        assertEquals(listOf("a.mkv", "b.mkv", "c.mkv"), source.reads)
        // A new film is found by itself.
        videos.upsert("sd", listOf(row("c.mkv", 1, "sd"), row("d.mkv", 9, "sd")), true)
        waitUntil("d") { source.reads.last() == "d.mkv" && lines("franck").size == 1 }
        assertEquals(4, source.reads.size)
    }

    @Test
    fun itStandsAsideAndStartsThatFilmAgain() = runBlocking {
        val allowed = MutableStateFlow(true)
        val inB = CountDownLatch(1)
        source.whileReading = { film, goOn ->
            if (film.fileName == "b.mkv" && inB.count > 0) {
                inB.countDown()
                // Reads on until it is told to stop.
                while (true) { goOn(); Thread.sleep(5) }
            }
        }
        scope.launch { indexer.keepUp(allowed, restMs = 0) }
        assertTrue(inB.await(5, TimeUnit.SECONDS))
        allowed.value = false
        delay(200)
        assertEquals("nothing goes on while a film plays", listOf("a.mkv", "b.mkv"), source.reads)
        assertNull("half a film is not stored", db.subtitles().index(film("b.mkv").id))
        allowed.value = true
        waitUntil("c") { source.reads.size == 4 }
        assertEquals("a is done and not read again", listOf("a.mkv", "b.mkv", "b.mkv", "c.mkv"), source.reads)
        waitUntil("b") { lines("صديقي").size == 1 }
    }

    @Test
    fun aDriveThatComesBackIsLookedAtAgain() = runBlocking {
        db.volumes().setMounted(listOf("sd"))
        scope.launch { indexer.keepUp(MutableStateFlow(true), restMs = 0) }
        waitUntil("c") { source.reads.size == 1 }
        db.volumes().setMounted(listOf("usb", "sd"))
        waitUntil("the rest") { source.reads.size == 3 }
        assertEquals(listOf("c.mkv", "a.mkv", "b.mkv"), source.reads)
        // Out, a new subtitle file, and in again.
        db.volumes().setMounted(listOf("sd"))
        delay(100)
        source.files["a.mkv"] = listOf(file("a.en.srt", "en", modified = 2) to srt(3L to "Brand new."))
        db.volumes().setMounted(listOf("usb", "sd"))
        waitUntil("new words") { lines("brand new").size == 1 }
    }

    @Test
    fun ejectingClosesTheFilmAndStaysAway() = runBlocking {
        val inA = CountDownLatch(1)
        var open = false
        source.whileReading = { film, goOn ->
            if (film.fileName == "a.mkv" && inA.count > 0) {
                open = true
                inA.countDown()
                try {
                    while (true) { goOn(); Thread.sleep(5) }
                } finally {
                    open = false
                }
            }
        }
        scope.launch { indexer.keepUp(MutableStateFlow(true), restMs = 0) }
        assertTrue(inA.await(5, TimeUnit.SECONDS))
        indexer.keepOff("usb")
        assertTrue("closed when keepOff returns", !open)
        waitUntil("the other drive") { "c.mkv" in source.reads }
        delay(100)
        assertEquals(listOf("a.mkv", "c.mkv"), source.reads)
        assertEquals(SubtitleIndexer.Outcome.NOT_REACHED, indexer.read(film("b.mkv")))
        indexer.allow("usb")
        waitUntil("the rest") { source.reads.size == 4 }
    }

    /** Whoever asked for one film is told it could not be done, and is not stopped himself. */
    @Test
    fun ejectingDoesNotStopTheOneWhoAsked() = runBlocking {
        val inA = CountDownLatch(1)
        source.whileReading = { _, goOn -> inA.countDown(); while (true) { goOn(); Thread.sleep(5) } }
        val a = film("a.mkv")
        val outcome = scope.async { indexer.read(a) }
        inA.await(5, TimeUnit.SECONDS)
        indexer.keepOff("usb")
        assertEquals(SubtitleIndexer.Outcome.NOT_REACHED, outcome.await())
    }

    /** The store of films, with a word to say before the languages of a film are written. */
    private fun store(before: (Long) -> Unit) = object : VideoStore by videos {
        override suspend fun setSubtitleLanguages(id: Long, languages: List<String>) {
            before(id)
            videos.setSubtitleLanguages(id, languages)
        }
    }

    @Test
    fun aFilmThatFailsInAnyWayDoesNotStopTheOthers() = runBlocking {
        val a = film("a.mkv").id
        for (trouble in listOf(SQLiteDiskIOException(), SQLiteException("locked"), NullPointerException("a provider"), IllegalStateException())) {
            source.reads.clear()
            db.subtitles().apply { for (f in videos.observe().first()) saveIndex(SubtitleIndexRow(f.id, "old", 0, 0)) }
            var fails = 0
            val indexer = SubtitleIndexer(db, store { if (it == a) { fails++; throw trouble } }, source, Dispatchers.IO)
            val running = scope.launch { indexer.keepUp(MutableStateFlow(true), restMs = 0) }
            waitUntil("the others, after $trouble") { source.reads.size == 3 }
            delay(100)
            assertEquals("once, and not over and over", 1, fails)
            assertTrue(running.isActive)
            running.cancelAndJoin()
        }
    }

    @Test
    fun aFilmThatFailsInTheSourceDoesNotStopTheOthers() = runBlocking {
        source.whileReading = { film, _ -> if (film.fileName == "a.mkv") throw UnsupportedOperationException("a provider") }
        assertEquals(SubtitleIndexer.Outcome.NOT_REACHED, indexer.read(film("a.mkv")))
        assertNull("not taken for read", db.subtitles().index(film("a.mkv").id))
        source.reads.clear()
        scope.launch { indexer.keepUp(MutableStateFlow(true), restMs = 0) }
        waitUntil("the others") { source.reads.size == 3 }
    }

    @Test
    fun whenTheStorageIsFullItPauses() = runBlocking {
        var full = true
        val indexer = SubtitleIndexer(db, store { if (full) throw SQLiteFullException() }, source, Dispatchers.IO)
        assertEquals(SubtitleIndexer.Outcome.NO_ROOM, indexer.read(film("a.mkv")))
        source.reads.clear()
        scope.launch { indexer.keepUp(MutableStateFlow(true), restMs = 0, restAfterTroubleMs = 400) }
        waitUntil("the first") { source.reads.size == 1 }
        delay(200)
        assertEquals("it waits", listOf("a.mkv"), source.reads)
        full = false
        waitUntil("the rest") { source.reads.size == 3 }
        assertEquals("not the same one again at once", listOf("a.mkv", "b.mkv", "c.mkv"), source.reads)
    }

    @Test
    fun withoutRoomNothingIsReadAtAll() = runBlocking {
        var room = 1_000_000L
        val indexer = SubtitleIndexer(db, videos, source, Dispatchers.IO, room = { room })
        scope.launch { indexer.keepUp(MutableStateFlow(true), restMs = 0, restAfterTroubleMs = 50) }
        delay(200)
        assertEquals(emptyList<String>(), source.reads)
        room = 1_000_000_000
        waitUntil("all") { source.reads.size == 3 }
    }

    @Test
    fun aListOfFilmsThatCannotBeReadIsTriedAgain() = runBlocking {
        var asked = 0
        val broken = object : VideoStore by videos {
            override fun observe(volumeId: String?) = if (++asked < 3) flow { throw SQLiteDiskIOException() } else videos.observe(volumeId)
        }
        scope.launch { SubtitleIndexer(db, broken, source, Dispatchers.IO).keepUp(MutableStateFlow(true), restMs = 0, restAfterTroubleMs = 20) }
        waitUntil("all") { source.reads.size == 3 }
        delay(100)
        assertEquals("the list is asked for once, not for every film", 3, asked)
    }

    /** What was read is of use, but it is not all. */
    @Test
    fun aFilmThatWasGivenUpIsTriedAFewTimes() = runBlocking {
        source.files.clear()
        source.inside["a.mkv"] = InsideFilm(listOf(InsideFilm.Track("en", listOf(TimedLine(1_000, 2_000, "You are Franck.")))), listOf("en"), whole = false)
        val a = film("a.mkv")
        assertEquals(SubtitleIndexer.Outcome.DONE, indexer.read(a))
        assertEquals(1, lines("franck").size)
        val outcomes = List(4) { indexer.read(a) }
        assertEquals(listOf("DONE", "DONE", "UNCHANGED", "UNCHANGED"), outcomes.map { it.name })
        assertEquals(3, source.reads.size)
        assertEquals("only once in the list", 1, lines("franck").size)
        // Another file, another chance, and now all of it.
        source.inside["a.mkv"] = InsideFilm(source.inside["a.mkv"]!!.tracks, listOf("en"))
        videos.upsert("usb", listOf(row("a.mkv", 3, size = 2), row("b.mkv", 2)), true)
        assertEquals(SubtitleIndexer.Outcome.DONE, indexer.read(film("a.mkv")))
        assertEquals(SubtitleIndexer.Outcome.UNCHANGED, indexer.read(film("a.mkv")))
    }

    private fun many(count: Int, language: String, words: String = "you") =
        InsideFilm.Track(language, List(count) { TimedLine(it * 4_000L, it * 4_000L + 1_000, "$words $it") })

    @Test
    fun linesThatCanPlayAreNotHiddenByThoseThatCannot() = runBlocking {
        // The first film by number has far more lines than are shown, and its drive is out.
        source.inside["b.mkv"] = InsideFilm(listOf(many(600, "en")), listOf("en"))
        source.inside["c.mkv"] = InsideFilm(listOf(many(5, "en")), listOf("en"))
        val first = listOf(film("b.mkv"), film("c.mkv"))
        first.forEach { indexer.read(it) }
        assertTrue("the order of this test", first[0].id < first[1].id)
        db.volumes().setMounted(listOf("sd"))
        val found = indexer.find("you")
        assertEquals(List(5) { first[1].id }, found.take(5).map { it.videoId })
        assertEquals(Searcher.MOST_LINES + 1, found.size)
    }

    @Test
    fun theSameWordsInManySubtitlesDoNotUseUpTheRoom() = runBlocking {
        source.inside["b.mkv"] = InsideFilm(List(8) { many(250, "l$it") }, listOf("en"))
        indexer.read(film("b.mkv"))
        assertEquals("all of them, each once", List(250) { it * 4_000L }, indexer.find("you").map { it.startMs })
        source.inside["b.mkv"] = InsideFilm(List(4) { many(600, "l$it") }, listOf("en"))
        db.subtitles().removeLines(film("b.mkv").id)
        db.subtitles().saveIndex(SubtitleIndexRow(film("b.mkv").id, "old", 0, 0))
        indexer.read(film("b.mkv"))
        assertEquals("one more than is shown, so that it is known there are more", Searcher.MOST_LINES + 1, indexer.find("you").size)
    }

    @Test
    fun itTellsWhenItKnowsMore() = runBlocking {
        val before = indexer.changes.first()
        indexer.read(film("a.mkv"))
        val after = indexer.changes.first()
        assertTrue(after != before)
        indexer.read(film("a.mkv"))
        assertEquals("nothing new", after, indexer.changes.first())
    }

    /** A file of five million characters in one place: Eject must not wait for it. */
    @Test(timeout = 20_000)
    fun ejectingStopsInTheMiddleOfAFile() = runBlocking {
        source.files["a.mkv"] = listOf(file("a.en.srt", "en") to "x\n".repeat(2_000_000))
        val text = CountDownLatch(1)
        var asked = 0
        val slow = object : SubtitleSource by source {
            override fun readFile(file: SubtitleFile, goOn: () -> Unit) = source.readFile(file) { }.also { text.countDown() }
        }
        val indexer = SubtitleIndexer(db, videos, slow, Dispatchers.IO)
        val a = film("a.mkv")
        val outcome = scope.async { indexer.read(a).also { asked++ } }
        text.await()
        indexer.keepOff("usb")
        assertEquals(SubtitleIndexer.Outcome.NOT_REACHED, outcome.await())
        assertEquals("the film itself was not even opened", emptyList<String>(), source.reads)
    }
}
