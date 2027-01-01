package app.showtime.search

import app.showtime.testing.Samples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TitlesTest {
    private fun find(typed: String) = Titles.find(Query.of(typed)!!, Samples.films).map { it.video.title }

    @Test
    fun byTheStartOfItsWords() {
        assertEquals(listOf("Sintel"), find("SINTEL"))
        assertEquals(listOf("Cosmos Laundromat"), find("laun"))
        assertEquals(listOf("Grandad’s 80th, part 2"), find("grandads 80"))
        assertEquals(listOf("Lake at dusk"), find("dusk lake"))
        assertEquals(emptyList<String>(), find("intel"))
    }

    @Test
    fun titlesThatStartWithItComeFirstAndMissingFilmsLast() {
        val films = listOf(Samples.tears, Samples.sintel.copy(title = "Steel"), Samples.coffee.copy(title = "Steel run", available = false))
        assertEquals(listOf("Steel", "Tears of Steel", "Steel run"), Titles.find(Query.of("steel")!!, films).map { it.video.title })
    }

    @Test
    fun letters() {
        assertEquals(0, Titles.edits("sintel", "sintel"))
        assertEquals("two neighbours swapped", 1, Titles.edits("sintle", "sintel"))
        assertEquals(1, Titles.edits("sntel", "sintel"))
        assertEquals(1, Titles.edits("sinttel", "sintel"))
        assertEquals(3, Titles.edits("kitten", "sitting"))
        assertEquals(6, Titles.edits("", "sintel"))
    }

    @Test
    fun theClosestTitle() {
        fun closest(typed: String) = Titles.closest(typed, Samples.films)?.title
        assertEquals("Sintel", closest("sintle"))
        assertEquals("a part of a title", "Cosmos Laundromat", closest("cosmso"))
        assertEquals("Cosmos Laundromat", closest("cosmos laundromad"))
        assertEquals("two words as one", "Coffee Run", closest("cofferun"))
        assertEquals("Spring", closest("Sprïnng"))
        assertNull(closest("zebra"))
        assertNull("too short to guess", closest("si"))
        assertNull(Titles.closest("sintle", emptyList()))
    }

    @Test
    fun theClosestOneThatCanPlay() {
        val out = Samples.sintel.copy(id = 50, title = "Sintal", available = false)
        assertEquals("Sintel", Titles.closest("sintil", listOf(out, Samples.sintel))?.title)
        val arabic = Samples.sintel.copy(title = "الرسالة")
        assertEquals("الرسالة", Titles.closest("الرساله", listOf(arabic))?.title)
        assertEquals("الرسالة", Titles.closest("الرسلة", listOf(arabic))?.title)
    }
}
