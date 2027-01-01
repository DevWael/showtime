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
}
