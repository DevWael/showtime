package app.showtime.search

import app.cash.turbine.test
import app.showtime.core.data.SpokenLineIndex
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.Video
import app.showtime.testing.FakeSpokenLines
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.Samples
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearcherTest {
    private val store = FakeVideoStore()

    private suspend fun ask(words: String, lines: List<SpokenLine> = emptyList()) =
        withTimeout(5_000) { Searcher(store, FakeSpokenLines(lines)).answers(MutableStateFlow(words), 0).filterNotNull().first() }

    @Test
    fun titlesAndLines() = runBlocking {
        val answer = ask("sintel", listOf(SpokenLine(2, 457_000, "These are dragon lands, Sintel."), SpokenLine(99, 1, "Sintel, from a film that is gone")))
        assertEquals(listOf("Sintel"), answer.films.map { it.video.title })
        assertEquals(listOf(457_000L), answer.lines.map { it.line.startMs })
        assertEquals("Sintel", answer.lines.single().let { it.line.text.substring(it.marks.single()) })
        assertNull("nothing to guess when something was found", answer.closest)
    }

    @Test
    fun linesOfFilmsThatCanPlayComeFirst() = runBlocking {
        store.films.value = Samples.films.map { if (it.id == 1L) it.copy(available = false) else it }
        val answer = ask("you", listOf(SpokenLine(1, 1_000, "You there"), SpokenLine(2, 9_000, "You"), SpokenLine(2, 12_000, "And you")))
        assertEquals(listOf(9_000L, 12_000L, 1_000L), answer.lines.map { it.line.startMs })
    }

    @Test
    fun nothingFound() = runBlocking {
        val answer = ask("sintle")
        assertTrue(answer.nothing)
        assertEquals("Sintel", answer.closest?.title)
        assertNull(ask("qwertyuiop").closest)
    }

    /** The first search is slow and cannot be stopped. Its answer must not come after that of the second. */
    @Test
    fun anOldAnswerNeverReplacesANewerOne() = runBlocking {
        val slow = CompletableDeferred<Unit>()
        val asked = MutableStateFlow(0)
        val index = object : SpokenLineIndex {
            override suspend fun index(v: Video) = Unit
            override suspend fun find(q: String): List<SpokenLine> {
                asked.value++
                if (q == "fra") withContext(NonCancellable) { slow.await() }
                return listOf(SpokenLine(1, 1, q))
            }
        }
        val typed = MutableStateFlow("fra")
        Searcher(store, index).answers(typed, 0).test {
            asked.first { it == 1 }
            typed.value = "franck"
            delay(100)
            slow.complete(Unit)
            assertEquals("franck", awaitItem()?.typed)
            delay(200)
            expectNoEvents()
            typed.value = " "
            assertNull("nothing typed, nothing to show", awaitItem())
            cancel()
        }
    }

    @Test
    fun typingFastAsksOnce() = runBlocking {
        val asked = mutableListOf<String>()
        val index = object : SpokenLineIndex {
            override suspend fun index(v: Video) = Unit
            override suspend fun find(q: String) = emptyList<SpokenLine>().also { asked += q }
        }
        val typed = MutableStateFlow("s")
        Searcher(store, index).answers(typed, 150).test {
            for (words in listOf("si", "sin", "sint")) { delay(20); typed.value = words }
            assertEquals("sint", awaitItem()?.typed)
            cancel()
        }
        assertEquals(listOf("sint"), asked)
    }

    @Test
    fun itAnswersAgainWhenADriveComes() = runBlocking {
        store.films.value = emptyList()
        Searcher(store, FakeSpokenLines()).answers(MutableStateFlow("sintel"), 0).test {
            assertTrue(awaitItem()!!.nothing)
            store.films.value = Samples.films
            assertEquals(1, awaitItem()!!.films.size)
            cancel()
        }
    }

    @Test
    fun manyLines() = runBlocking {
        fun lines(count: Int) = List(count) { SpokenLine(2, it * 10_000L, "you") }
        assertEquals("exactly as many as fit", 300 to false, ask("you", lines(300)).let { it.lines.size to it.more })
        assertEquals(300 to true, ask("you", lines(301)).let { it.lines.size to it.more })
    }

    @Test
    fun itAnswersAgainWhenMoreLinesWereRead() = runBlocking {
        val index = FakeSpokenLines()
        Searcher(store, index).answers(MutableStateFlow("dragon"), 0, restMs = 50).test {
            assertTrue(awaitItem()!!.nothing)
            index.lines = listOf(SpokenLine(2, 1, "Dragon"))
            index.changes.value++
            assertEquals(1, awaitItem()!!.lines.size)
            // Nothing new in it: nothing is shown anew.
            index.changes.value++
            delay(200)
            expectNoEvents()
            cancel()
        }
    }

    @Test
    fun manyChangesAskNowAndThen() = runBlocking {
        var asked = 0
        val index = object : SpokenLineIndex {
            override val changes = MutableStateFlow(0)
            override suspend fun index(v: Video) = Unit
            override suspend fun find(q: String) = listOf(SpokenLine(2, changes.value.toLong(), q)).also { asked++ }
        }
        Searcher(store, index).answers(MutableStateFlow("sintel"), 0, restMs = 200).test {
            repeat(50) { index.changes.value++; delay(5) }
            var last = awaitItem()
            while (last!!.lines.single().line.startMs != 50L) last = awaitItem()
            assertTrue("asked $asked times", asked <= 5)
            cancel()
        }
    }

    @Test
    fun aDatabaseThatFailsStillGivesTitles() = runBlocking {
        val index = object : SpokenLineIndex {
            override suspend fun index(v: Video) = Unit
            override suspend fun find(q: String): List<SpokenLine> = throw android.database.sqlite.SQLiteException("disk")
        }
        val answer = withTimeout(5_000) { Searcher(store, index).answers(MutableStateFlow("sintel"), 0).filterNotNull().first() }
        assertEquals(1, answer.films.size)
    }
}
