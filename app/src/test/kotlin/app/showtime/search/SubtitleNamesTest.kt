package app.showtime.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleNamesTest {
    private fun language(file: String, film: String = "Sintel.mkv") =
        requireNotNull(SubtitleNames.belongs(film, file)) { "$file does not belong to $film" }.language

    @Test
    fun theLanguageInTheName() {
        assertNull(language("Sintel.srt"))
        assertEquals("en", language("Sintel.en.srt"))
        assertEquals("en", language("sintel.ENG.SRT"))
        assertEquals("ar", language("Sintel_Arabic.ass"))
        assertEquals("ar", language("Sintel.ara.ssa"))
        assertEquals("ar", language("Sintel.العربية.srt"))
        assertEquals("de", language("Sintel (Deutsch).srt"))
        assertEquals("de", language("Sintel.ger.srt"))
        assertEquals("pt-BR", language("Sintel.pt-BR.srt"))
        assertEquals("zh-Hans", language("Sintel.zh-Hans.srt"))
        assertEquals("en", language("Sintel.en.forced.srt"))
        assertEquals("en", language("Sintel.en.2.srt"))
        assertEquals("he", language("Sintel.iw.srt"))
        assertNull("for the hard of hearing", language("Sintel.sdh.srt"))
    }

    @Test
    fun anotherFilmsFile() {
        for (file in listOf("Sintel 2.srt", "Sintel2.srt", "Sintel.part2.en.srt", "Sintel making of.srt", "Spring.srt", "Sintel.txt", "Sintel.mkv", "srt")) {
            assertNull(file, SubtitleNames.belongs("Sintel.mkv", file))
        }
        assertNotNull(SubtitleNames.belongs("My.Film.2012.mp4", "My.Film.2012.en.srt"))
        assertNull(SubtitleNames.belongs("My.Film.mp4", "My.Film.2012.en.srt"))
    }

    @Test
    fun tagsInsideFilms() {
        assertEquals("en", SubtitleNames.tidyTag("eng"))
        assertEquals("fr", SubtitleNames.tidyTag("fre"))
        assertEquals("pt-BR", SubtitleNames.tidyTag("pt-BR"))
        assertEquals("hi", SubtitleNames.tidyTag("hi"))
        assertNull(SubtitleNames.tidyTag("und"))
        assertNull(SubtitleNames.tidyTag(null))
    }
}
