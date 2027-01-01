package app.showtime.core

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.data.RoomQueueRepository
import app.showtime.core.data.RoomVideoStore
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.data.VideoRow
import app.showtime.core.data.VolumeRow
import app.showtime.core.data.nextPlayable
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.VolumeKind
import app.showtime.search.Searcher
import app.showtime.testing.FakeSpokenLines
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Films the library hides, in the real stores: out of Up next and out of search, and back in their old place. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HiddenFilmsTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ShowtimeDatabase::class.java)
        .allowMainThreadQueries().build()
    private val job = Job()
    private val hidden = MutableStateFlow<Map<String, Map<String, Any>>?>(emptyMap())
    private val store = RoomVideoStore(db.videos(), hidden)
    private val queue = RoomQueueRepository(db.queue(), CoroutineScope(Dispatchers.Default + job), hidden)
    private val ids: Map<String, Long>

    init {
        ids = runBlocking {
            db.volumes().upsert(VolumeRow("usb", VolumeKind.USB, true, 0, 0, 0))
            val names = ('a'..'e').map { it.toString() }
            store.upsert("usb", names.map { row(it) }, removeMissing = false)
            store.observe().first().associate { it.title to it.id }
        }
    }

    private fun row(name: String) = VideoRow(
        volumeId = "usb", path = "Films/$name.mp4", uri = "content://$name", title = name, fileName = "$name.mp4", folder = "Films",
        durationMs = 1, width = 1, height = 1, sizeBytes = 1, addedAt = 1, modifiedAt = 1, fromCamera = false, subtitleLanguages = emptyList(),
    )

    @After
    fun close() = runBlocking {
        job.cancelAndJoin()
        db.close()
    }

    private fun id(name: String) = ids.getValue(name)
    private fun hide(vararg names: String) {
        hidden.value = if (names.isEmpty()) emptyMap() else mapOf("usb" to names.associate { "Films/$it.mp4" to true })
    }

    /** What is stored, hidden or not, in its order. */
    private suspend fun stored() = db.queue().views().joinToString("") { it.video.title }
    private suspend fun shown(expected: String) = withTimeout(5_000) { queue.entries.first { list -> list.joinToString("") { it.video.title } == expected } }
    private suspend fun entry(name: String) = db.queue().views().first { it.video.title == name }.entryId
    private suspend fun fill(names: String) = queue.replaceAll(names.map { id(it.toString()) })

    @Test
    fun aHiddenFilmIsNotInUpNextAndComesBackInItsPlace() = runBlocking {
        fill("abc")
        shown("abc")
        hide("a", "b")
        assertEquals("c", shown("c").nextPlayable!!.video.title)
        assertEquals("abc", stored())
        assertEquals("the next one that is shown", "c", queue.takeNext()!!.video.title)
        assertNull("the others are not taken", queue.takeNext())
        hide()
        shown("ab")
        Unit
    }

    @Test
    fun placesAreThoseOfTheListOnScreen() = runBlocking {
        fill("abcd")
        hide("b")
        shown("acd")
        // d up one place, among a, c and d.
        queue.move(entry("d"), 1)
        shown("adc")
        assertEquals("adbc".toSet(), stored().toSet())
        assertEquals(4, stored().length)
        queue.move(entry("a"), 2)
        shown("dca")
        // Undo of an add, and a film in the middle.
        val added = queue.addAt(id("e"), 1)
        assertEquals(1, added.index)
        shown("deca")
        queue.remove(added.entryId)
        assertEquals(3, queue.add(id("e")).index)
        shown("dcae")
        hide()
        assertEquals("none lost, none twice", "abcde", stored().toCharArray().sorted().joinToString(""))
    }

    @Test
    fun hiddenOnesKeepTheirOrderAndTheirNeighbours() = runBlocking {
        fill("abcde")
        hide("b", "d")
        shown("ace")
        queue.move(entry("e"), 2)
        assertEquals("it is there already", "abcde", stored())
        queue.move(entry("e"), 0)
        assertEquals("eabcd", stored())
        queue.move(entry("e"), 2)
        assertEquals("abcde".replace("de", "ed").length, stored().length)
        assertTrue(stored(), stored().indexOf('b') < stored().indexOf('d'))
        assertTrue(stored(), stored().startsWith("ab"))
    }

    @Test
    fun undoPutsAFilmBackBetweenTheSameHiddenOnes() = runBlocking {
        fill("abcde")
        hide("a", "b", "d")
        shown("ce")
        for ((name, index) in listOf("c" to 0, "e" to 1)) {
            val taken = queue.remove(entry(name))!!
            assertEquals(index, taken.index)
            assertTrue(queue.putBack(taken))
            assertEquals("abcde", stored())
        }
        // The list changed in between, so the old place is no longer the right one.
        val taken = queue.remove(entry("c"))!!
        queue.add(id("c"))
        assertTrue(queue.putBack(taken.copy(index = 2)))
        shown("ecc")
        hide()
        assertEquals("abcde", stored().toSet().sorted().joinToString(""))
    }

    @Test
    fun playingAllLeavesHiddenOnesWhereTheyAre() = runBlocking {
        fill("abc")
        hide("b", "d")
        assertEquals(id("e"), queue.playAll(listOf(id("d"), id("e"), id("c"))))
        assertEquals("cab", stored())
        shown("ca")
        Unit
    }

    @Test
    fun emptyingTheListEmptiesAllOfIt() = runBlocking {
        fill("abc")
        hide("b")
        queue.clear()
        hide()
        assertEquals("", stored())
    }

    @Test
    fun nothingIsShownBeforeItIsKnown() = runBlocking {
        fill("ab")
        shown("ab")
        hidden.value = null
        val late = RoomQueueRepository(db.queue(), CoroutineScope(Dispatchers.Default + job), hidden)
        kotlinx.coroutines.delay(200)
        assertEquals(0, late.entries.value.size)
        hide("a")
        withTimeout(5_000) { late.entries.first { it.size == 1 } }
        Unit
    }

    @Test
    fun searchLeavesThemOut() = runBlocking {
        hide("b")
        assertEquals(listOf("a", "c", "d", "e"), store.observe().first().map { it.title }.sorted())
        assertEquals("one that plays goes on", "b", store.observeOne(id("b")).first()!!.title)
        val lines = FakeSpokenLines(listOf(SpokenLine(id("b"), 1, "hello b"), SpokenLine(id("c"), 1, "hello b")))
        suspend fun ask() = withTimeout(5_000) { Searcher(store, lines).answers(MutableStateFlow("b"), 0).filterNotNull().first() }
        ask().let { answer ->
            assertEquals(emptyList<String>(), answer.films.map { it.video.title })
            assertEquals(listOf("c"), answer.lines.map { it.video.title })
        }
        hide()
        assertEquals(listOf("b"), ask().films.map { it.video.title })
        assertEquals(2, ask().lines.size)
    }
}
