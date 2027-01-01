package app.showtime.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsTest {
    private fun marked(text: String, typed: String, starts: Boolean = false) =
        Query.of(typed)!!.hits(text, starts)?.map { text.substring(it.first, it.last + 1) }

    @Test
    fun capitalsAccentsAndPunctuationDoNotMatter() {
        assertEquals(listOf("Franck"), marked("You are Franck.", "franck"))
        assertEquals(listOf("Señor"), marked("¿Señor?", "senor"))
        assertEquals(listOf("SENOR"), marked("SENOR!", "señor"))
        // Written as a letter and an accent of its own.
        assertEquals(listOf("Cafe\u0301"), marked("Cafe\u0301 au lait", "cafe"))
        assertEquals(listOf("Straße"), marked("Die Straße", "strasse"))
        assertEquals(listOf("Łódź"), marked("do Łódź", "lodz"))
        assertEquals(listOf("ΟΔΟΣ"), marked("Η ΟΔΟΣ", "οδος"))
        assertEquals(listOf("İstanbul"), marked("İstanbul", "istanbul"))
    }

    @Test
    fun apostrophes() {
        assertEquals(listOf("don’t"), marked("I don’t know", "dont"))
        assertEquals(listOf("don't"), marked("I don't know", "don’t"))
        assertEquals(listOf("homme"), marked("C’est l’homme", "homme"))
        assertEquals(listOf("l’homme"), marked("C’est l’homme", "l'homme"))
        assertEquals(listOf("rock"), marked("'rock' n roll", "rock"))
    }

    @Test
    fun everyWordMustBeThereAndOnlyTheLastMayBeUnfinished() {
        assertEquals(listOf("come", "a", "lo"), marked("I’ve come a long way", "come a lo"))
        assertNull(marked("I’ve come a long way", "com a long"))
        assertNull(marked("I’ve come a long way", "come nowhere"))
        assertEquals(listOf("Cos", "Lau"), marked("Cosmos Laundromat", "lau cos", starts = true))
        assertNull("in the middle of a word", marked("Cosmos", "smos"))
    }

    @Test
    fun arabicWithAndWithoutSigns() {
        // With vowel signs, without hamza, and with the other way to end a word.
        assertEquals(listOf("صَدِيقِي"), marked("يا صَدِيقِي العزيز", "صديقي"))
        assertEquals(listOf("أحمد"), marked("أين أحمد؟", "احمد"))
        assertEquals(listOf("مدرسة"), marked("في مدرسة", "مدرسه"))
        assertEquals(listOf("٢٥"), marked("الحلقة ٢٥", "25"))
        assertNull(marked("يا صديقي", "عدو"))
    }

    @Test
    fun scriptsWithoutSpaces() {
        assertEquals(listOf("東京"), marked("私は東京に行く", "東京"))
        assertNull("the same letters apart", marked("東の京", "東京"))
        assertEquals(listOf("รัก"), marked("ฉันรักเธอ", "รัก"))
        assertEquals(listOf("дом"), marked("Мой дом", "дом"))
        assertEquals(listOf("안녕"), marked("안녕하세요", "안녕"))
    }

    @Test
    fun nothingToLookFor() {
        for (typed in listOf("", "  ", "%", "_", "\"", "'", "* - ( )", "¿?", "😀")) assertNull("[$typed]", Query.of(typed))
    }

    @Test
    fun whatIsTypedMeansNothingToTheDatabase() {
        val harmless = Regex("\"[\\p{L}\\p{N} ]+\\*?\"( \"[\\p{L}\\p{N} ]+\\*?\")*")
        for (typed in listOf(
            "a\" OR \"b", "NEAR/2 x", "-not", "text:franck", "NOT AND OR", "a*b", "100%", "_x_", "x'; DROP TABLE videos", "(a", "^a",
        )) {
            val match = Query.of(typed)!!.match()
            assertTrue(match, harmless.matches(match))
        }
        assertEquals("\"100*\"", Query.of("100%")!!.match())
        assertEquals("\"come\" \"a\" \"lo*\"", Query.of("Come, a  lo")!!.match())
        assertEquals("\"東 京*\"", Query.of("東京")!!.match())
        assertNotNull(Query.of("x ".repeat(5_000)))
    }

    @Test
    fun theStoredTextGivesTheLineBack() {
        assertEquals("You are Franck.", storedText("You are Franck."))
        for (line in listOf("Señor?", "I don't know", "يا صَدِيقِي", "東京")) {
            assertTrue(storedText(line) != line)
            assertEquals(line, shownText(storedText(line)))
        }
    }
}
