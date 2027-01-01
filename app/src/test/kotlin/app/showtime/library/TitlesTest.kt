package app.showtime.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class TitlesTest {
    private fun title(file: String, locale: Locale = Locale.UK) = filmTitle(file, locale)

    @Test
    fun namesForPeople() {
        val expected = mapOf(
            "Sintel_4K.webm" to "Sintel",
            "Cosmos_Laundromat.mkv" to "Cosmos Laundromat",
            "Tears.of.Steel.2012.1080p.BluRay.x264-GRP.mkv" to "Tears of Steel",
            "Spring (2019).mp4" to "Spring",
            "[Blender] Coffee Run [1080p].mkv" to "Coffee Run",
            "Mr. Bean ep. 3.avi" to "Mr. Bean ep. 3",
            "Grandad’s 80th, part 2.mp4" to "Grandad’s 80th, part 2",
            "lake at dusk.mp4" to "Lake at dusk",
            "iPhone film.mov" to "iPhone film",
            // Numbers that belong to the name.
            "Blade.Runner.2049.2017.2160p.mkv" to "Blade Runner 2049",
            "Blade Runner 2049.mkv" to "Blade Runner 2049",
            "1917.2019.1080p.mkv" to "1917",
            "2012.1080p.mkv" to "2012",
            "Summer 2019.mp4" to "Summer 2019",
            "4K.mp4" to "4K",
            "Show.S01E02.720p.WEB-DL.mkv" to "Show S01E02",
            // Nothing left to clean.
            "___.mp4" to "___",
            "noending" to "Noending",
        )
        for ((file, name) in expected) assertEquals(file, FilmTitle(name, false), title(file))
    }

    @Test
    fun camerasNameByDate() {
        for (file in listOf(
            "VID_20260812_103200.mp4", "20260812_103200.mp4", "PXL_20260812_103200123.TS.mp4", "2026-08-12 10.32.00.mp4",
            "VID_20260812_103200_01.mp4",
        )) assertEquals(file, FilmTitle("12 Aug 2026, 10:32", true), title(file))
        assertEquals(FilmTitle("12 Aug 2026", true), title("VID-20260812-WA0003.mp4"))
        // As the unit writes it.
        assertEquals("12.08.2026, 10:32", title("VID_20260812_103200.mp4", Locale.GERMANY).text)
        assertTrue(title("VID_20260812_103200.mp4", Locale.US).text.startsWith("Aug 12, 2026"))
    }

    @Test
    fun whatOnlyLooksLikeADate() {
        assertEquals(FilmTitle("VID 20261332 103200", false), title("VID_20261332_103200.mp4"))
        assertFalse(title("20th_century.mp4").fromCamera)
    }

    @Test
    fun whatStaysOut() {
        for (path in listOf(
            "Films/.hidden/a.mp4", ".trashed-1790000000-a.mp4", "DCIM/.pending-17-a.mp4", "Android/data/x/a.mp4",
            "\$RECYCLE.BIN/a.mp4", "LOST.DIR/1",
        )) assertTrue(path, isOutOfSight(path))
        for (path in listOf("Films/a.mp4", "a.mp4", "My Android/a.mp4", "Android.mp4")) assertFalse(path, isOutOfSight(path))
        assertTrue(isVideoFile("a.MKV", "application/octet-stream"))
        assertTrue(isVideoFile("noending", "video/mp4"))
        assertFalse(isVideoFile("a.srt", "application/x-subrip"))
    }

    @Test
    fun placesOnADrive() {
        assertEquals("Films/a.mp4", pathOnDrive("Films/", "a.mp4", null))
        assertEquals("a.mp4", pathOnDrive("/", "a.mp4", "/storage/1234-ABCD/a.mp4"))
        assertEquals("Films/a.mp4", pathOnDrive(null, "a.mp4", "/storage/1234-ABCD/Films/a.mp4"))
        assertEquals("DCIM/a.mp4", pathOnDrive(null, null, "/storage/emulated/0/DCIM/a.mp4"))
    }
}
