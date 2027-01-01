package app.showtime.queue

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.data.QueueRepository
import app.showtime.core.data.RoomQueueRepository
import app.showtime.core.data.RoomVideoStore
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.data.VideoRow
import app.showtime.core.data.VolumeRow
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.RepeatMode
import app.showtime.core.model.VolumeKind
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.Samples
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class QueueRowsTest {
    private val films = listOf(Samples.cosmos, Samples.sintel, Samples.tears, Samples.glacier)
    private val queue = FakeQueue(films.mapIndexed { i, f -> QueueEntry(i + 1L, f) })
    private val videos = FakeVideoStore()

    private fun TestScope.model() = QueueRows(queue, videos, backgroundScope, backgroundScope, undoMs = 6_000).also { runCurrent() }

    /** "1 2- 3": the second was just taken off. */
    private fun QueueRows.shown() = rows.value.joinToString(" ") { "${it.entryId}${if (it.removed) "-" else ""}" }
    private fun stored() = queue.entries.value.joinToString(" ") { it.entryId.toString() }

    @Test
    fun removeThenUndo() = runTest {
        val model = model()
        model.remove(2)
        assertEquals("at once, before the store knows", "1 2- 3 4", model.shown())
        advanceTimeBy(1_000)
        assertEquals("1 3 4", stored())
        assertEquals("1 2- 3 4", model.shown())
        model.undo(2)
        advanceTimeBy(1_000)
        assertEquals("1 2 3 4", stored())
        assertEquals("1 2 3 4", model.shown())
        advanceTimeBy(10_000)
        assertEquals("the old clock does not take it away", "1 2 3 4", model.shown())
    }

    @Test
    fun undoGoesAfterAWhile() = runTest {
        val model = model()
        model.remove(2)
        advanceTimeBy(5_900)
        assertEquals("1 2- 3 4", model.shown())
        advanceTimeBy(200)
        assertEquals("1 3 4", model.shown())
        model.undo(2)
        advanceTimeBy(1_000)
        assertEquals("1 3 4", stored())
    }

    @Test
    fun severalInQuickSuccessionAndBackInAnyOrder() = runTest {
        for (order in listOf(listOf(1L, 2L, 3L), listOf(3L, 2L, 1L), listOf(2L, 1L, 3L), listOf(2L, 3L, 1L))) {
            val model = model()
            model.remove(1)
            model.remove(2)
            model.remove(3)
            advanceTimeBy(100)
            assertEquals("1- 2- 3- 4", model.shown())
            order.forEach(model::undo)
            advanceTimeBy(2_000)
            assertEquals("undone as $order", "1 2 3 4", stored())
            assertEquals("1 2 3 4", model.shown())
        }
    }

    @Test
    fun removeAndUndoBeforeTheStoreHasAnswered() = runTest {
        val model = model()
        repeat(3) {
            model.remove(2)
            model.undo(2)
        }
        assertEquals("1 2 3 4", model.shown())
        advanceTimeBy(3_000)
        assertEquals("1 2 3 4", stored())
        assertEquals("1 2 3 4", model.shown())
    }

    /** News from the store that was sent before the tap and arrives after it. */
    @Test
    fun aTapAtAnyMomentWhileThePageOpens() = runTest {
        for (moment in 0..12) {
            queue.entries.value = films.mapIndexed { i, f -> QueueEntry(i + 1L, f) }
            val model = QueueRows(queue, videos, backgroundScope, backgroundScope, undoMs = 6_000)
            repeat(moment) { yield() }
            model.move(1, 1)
            repeat(30) {
                assertEquals("tap after $moment", "2 1 3 4", model.shown())
                yield()
            }
            advanceTimeBy(1_000)
            assertEquals("2 1 3 4", stored())
        }
    }

    @Test
    fun theLastOne() = runTest {
        queue.replaceAll(listOf(Samples.spring.id))
        val model = model()
        val id = queue.entries.value.single().entryId
        model.remove(id)
        advanceTimeBy(1_000)
        assertEquals("the place stays for Undo", "$id-", model.shown())
        model.undo(id)
        advanceTimeBy(1_000)
        assertEquals("$id", model.shown())
        model.remove(id)
        advanceTimeBy(7_000)
        assertEquals("", model.shown())
        assertEquals("", stored())
    }

    @Test
    fun moving() = runTest {
        val model = model()
        model.move(1, 1)
        model.move(1, 1)
        assertEquals("both taps show at once", "2 3 1 4", model.shown())
        model.move(4, -1)
        model.move(2, -1)
        model.move(3, 9)
        advanceTimeBy(2_000)
        assertEquals("2 3 4 1", model.shown())
        assertEquals("2 3 4 1", stored())
    }

    @Test
    fun movingPastAPlaceThatIsKept() = runTest {
        val model = model()
        model.remove(2)
        advanceTimeBy(100)
        model.move(3, -1)
        advanceTimeBy(1_000)
        assertEquals("3 1 4", stored())
        model.undo(2)
        advanceTimeBy(1_000)
        assertEquals(stored(), model.shown())
        assertEquals(setOf("1", "2", "3", "4"), stored().split(" ").toSet())
    }

    /** The player takes the next film, and somebody adds one, while a place is kept. */
    @Test
    fun theListChangesElsewhere() = runTest {
        val model = model()
        model.remove(3)
        advanceTimeBy(100)
        queue.takeNext()
        val new = queue.add(Samples.lake.id).entryId
        advanceTimeBy(100)
        assertEquals("2 3- 4 $new", model.shown())
        model.undo(3)
        advanceTimeBy(1_000)
        assertEquals("2 3 4 $new", stored())
        assertEquals("2 3 4 $new", model.shown())
    }

    @Test
    fun aRowTakenOffElsewhereJustGoes() = runTest {
        val model = model()
        queue.remove(2)
        runCurrent()
        assertEquals("1 3 4", model.shown())
        model.undo(2)
        model.remove(2)
        advanceTimeBy(1_000)
        assertEquals("1 3 4", stored())
    }

    @Test
    fun aFilmDeletedMeanwhileCannotComeBack() = runTest {
        val model = model()
        model.remove(2)
        advanceTimeBy(100)
        videos.remove(Samples.sintel.id)
        runCurrent()
        assertEquals("no Undo that does nothing", "1 3 4", model.shown())
    }

    /** The same, but the tap comes before the news. */
    @Test
    fun undoOfAFilmThatIsGone() = runTest {
        val left = FakeQueue(queue.entries.value, films - Samples.sintel)
        val model = QueueRows(left, videos, backgroundScope, backgroundScope)
        runCurrent()
        model.remove(2)
        advanceTimeBy(100)
        model.undo(2)
        runCurrent()
        assertEquals("it does not stay as a row that leads nowhere", "1 3 4", model.shown())
        assertEquals(listOf(1L, 3L, 4L), left.entries.value.map { it.entryId })
    }

    @Test
    fun theSameFilmTwice() = runTest {
        queue.replaceAll(listOf(Samples.spring.id, Samples.coffee.id, Samples.spring.id))
        val (a, b, c) = queue.entries.value.map { it.entryId }
        val model = model()
        model.remove(c)
        advanceTimeBy(1_000)
        assertEquals("$a $b $c-", model.shown())
        assertEquals("$a $b", stored())
        model.undo(c)
        advanceTimeBy(1_000)
        assertEquals("$a $b $c", stored())
    }

    @Test
    fun playingTakesItOffOnceAndOnlyOnce() = runTest {
        val model = model()
        val started = mutableListOf<String>()
        model.play(2) { started += it.title }
        model.play(3) { started += it.title }
        advanceTimeBy(1_000)
        assertEquals(listOf("Sintel"), started)
        assertEquals("1 3 4", stored())
        assertEquals("no Undo for a film that plays", "1 3 4", model.shown())
        model.play(3) { started += it.title }
        runCurrent()
        assertEquals(listOf("Sintel", "Tears of Steel"), started)
    }

    @Test
    fun playAllPassesOverAMissingDrive() = runTest {
        queue.entries.value = films.mapIndexed { i, f -> QueueEntry(i + 1L, f.copy(available = i >= 2)) }
        val model = model()
        val started = mutableListOf<String>()
        model.playAll { started += it.title }
        model.playAll { started += it.title }
        runCurrent()
        assertEquals(listOf("Tears of Steel"), started)
        assertEquals("1 2 4", stored())
    }

    @Test
    fun whatThePageSays() {
        fun rows(vararg films: app.showtime.core.model.Video) = films.mapIndexed { i, f -> QueueRow(i.toLong(), f) }
        val out = Samples.spring.copy(available = false)
        assertEquals(QueueHeading.Films(2, 464_000 + 546_000), heading(rows(Samples.spring, Samples.sintel)))
        assertEquals("what cannot play takes no time", QueueHeading.Films(2, 464_000), heading(rows(Samples.spring, Samples.sintel.copy(available = false))))
        assertEquals(QueueHeading.Out(usb = true, sd = false), heading(rows(out)))
        assertEquals(QueueHeading.Out(usb = false, sd = true), heading(rows(out.copy(volumeKind = VolumeKind.SD))))
        assertEquals(QueueHeading.Out(usb = true, sd = true), heading(rows(out, out.copy(volumeKind = VolumeKind.SD))))
        assertEquals(QueueHeading.Films(0, 0), heading(rows(out).map { it.copy(removed = true) }))
    }

    @Test
    fun repeatGoesRound() = assertEquals(
        listOf(RepeatMode.ALL, RepeatMode.ONE, RepeatMode.OFF),
        generateSequence(RepeatMode.OFF.next) { it.next }.take(3).toList(),
    )
}

/** The same against the real store, which answers later and from other threads. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class QueueRowsStoreTest {
    @Test
    fun tapsFasterThanTheStore() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ShowtimeDatabase::class.java).build()
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val job = Job()
        val scope = CoroutineScope(main + job)
        try {
            val videos = RoomVideoStore(db.videos())
            db.volumes().upsert(VolumeRow("usb", VolumeKind.USB, true, 1, 1, 0))
            videos.upsert(
                "usb",
                (1..5).map {
                    VideoRow(
                        volumeId = "usb", path = "$it", uri = "$it", title = "$it", fileName = "$it", folder = null, durationMs = 1,
                        width = 1, height = 1, sizeBytes = 1, addedAt = it.toLong(), modifiedAt = 0, fromCamera = false, subtitleLanguages = emptyList(),
                    )
                },
                true,
            )
            val queue: QueueRepository = RoomQueueRepository(db.queue(), scope)
            queue.replaceAll(videos.observe().first().reversed().map { it.id })
            val ids = withTimeout(5_000) { queue.entries.first { it.size == 5 } }.map { it.entryId }
            val model = withContext(main) { QueueRows(queue, videos, scope, scope) }
            withContext(main) {
                model.remove(ids[0])
                model.remove(ids[1])
                model.move(ids[2], 1)
                model.undo(ids[1])
                model.move(ids[4], -1)
                model.undo(ids[0])
            }
            val wanted = withContext(main) { model.rows.value.map { it.entryId } }
            withTimeout(5_000) { queue.entries.first { list -> list.map { it.entryId } == wanted } }
            delay(700)
            assertEquals(wanted, model.rows.value.map { it.entryId })
            assertTrue(model.rows.value.none { it.removed })
            // A film removed from the library, and then Undo at once.
            withContext(main) { model.remove(ids[3]) }
            withTimeout(5_000) { queue.entries.first { it.size == 4 } }
            videos.remove(videos.observe().first().first { it.title == "4" }.id)
            withContext(main) { model.undo(ids[3]) }
            withTimeout(5_000) { model.rows.first { it.size == 4 } }
            assertEquals(wanted - ids[3], model.rows.value.map { it.entryId })
        } finally {
            job.cancelAndJoin()
            db.close()
            main.close()
        }
    }
}
