package app.showtime.core

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.model.Page
import app.showtime.core.model.VolumeKind
import app.showtime.core.ui.Wording
import app.showtime.core.ui.clock
import app.showtime.testing.Samples
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class WordingTest {
    private val words = Wording(ApplicationProvider.getApplicationContext<Application>().resources)
    private val minute = 60_000L

    @Test
    fun clocks() {
        assertEquals("0:00", clock(-5))
        assertEquals("0:48", clock(48_900))
        assertEquals("3:05", clock(185_000))
        assertEquals("14:48", clock(888_000))
        assertEquals("42:10", clock(2_530_000))
        assertEquals("1:02:03", clock(3_723_000))
    }

    @Test
    fun timeLeftIsNeverRoundedUp() {
        assertEquals("6 min left", words.left(730_000, 338_000))
        assertEquals("1 min left", words.left(730_000, 729_000))
        assertEquals("1 h 12 min left", words.left(100 * minute, 28 * minute))
    }

    @Test
    fun aboutSoLong() {
        val queue = Samples.queue.sumOf { it.video.durationMs - it.video.positionMs }
        assertEquals("3 films, about 20 minutes", words.filmsAndTime(3, queue))
        assertEquals("about 1 minute", words.about(1_000))
        assertEquals("about 7 minutes", words.about(7 * minute))
        assertEquals("about 1 hour", words.about(61 * minute))
        assertEquals("about 2 hours 5 minutes", words.about(124 * minute))
    }

    @Test
    fun detailsMatchTheDesign() {
        val expected = mapOf(
            Samples.cosmos to "6 min left",
            Samples.sintel to "9 min left",
            Samples.tears to "7 min left",
            Samples.glacier to "2 min left",
            Samples.caminandes to "2 min left",
            Samples.spring to "7:44",
            Samples.coffee to "3:05, watched",
            Samples.road to "1:12, camera file",
            Samples.sintel.copy(available = false) to "On USB drive",
        )
        for ((video, text) in expected) assertEquals(video.title, text, words.detail(video))
        assertEquals("14:48, 9 min left", words.lengthAndLeft(Samples.sintel))
        assertEquals("Play Sintel", words.play(Samples.sintel))
        assertEquals(
            "Sintel, put in the SD card to play",
            words.play(Samples.sintel.copy(available = false, volumeKind = VolumeKind.SD)),
        )
    }

    @Test
    fun space() {
        assertEquals("42 videos, 38 of 64 GB used", words.space(42, Samples.usb.usedBytes, Samples.usb.totalBytes))
        assertEquals("1 video, 0 of 64 GB used", words.space(1, 5, Samples.usb.totalBytes))
    }

    @Test
    fun spaceOnSmallDrives() {
        val gb = 1_000_000_000L
        val mb = 1_000_000L
        assertEquals("3 videos, 1.2 of 8.0 GB used", words.space(3, 1_234 * mb, 8 * gb))
        assertEquals("3 videos, 0.1 of 2.0 GB used", words.space(3, 400_000, 2 * gb))
        assertEquals("3 videos, 9.9 of 9.9 GB used", words.space(3, 9_900 * mb, 9_900 * mb))
        assertEquals("3 videos, 3 of 10 GB used", words.space(3, 2_600 * mb, 10 * gb))
        assertEquals("3 videos, 90 of 512 MB used", words.space(3, 90 * mb, 512 * mb))
        assertEquals("1 video, 1 of 64 MB used", words.space(1, 5, 64 * mb))
        assertEquals("0 videos, 0.9 of 1.0 GB used", words.space(0, 900 * mb, 999_900_000))
        assertEquals("the unit does not say", "3 videos", words.space(3, 0, 0))
    }

    @Test
    @Config(qualifiers = "de")
    fun spaceHasThePointOfTheLanguage() = assertEquals("3 videos, 1,2 of 8,0 GB used", words.space(3, 1_234_000_000, 8_000_000_000))

    @Test
    fun pages() {
        val first = Page(0, 6, 21)
        assertEquals(listOf(1, 6, 4), listOf(first.first, first.last, first.count))
        assertEquals(false, first.hasPrevious)
        val last = first.next().next().next()
        assertEquals(listOf(19, 21), listOf(last.first, last.last))
        assertEquals(last, last.next())
        // Films went away while the last page was open.
        val shrunk = last.copy(total = 7)
        assertEquals(listOf(7, 7), listOf(shrunk.first, shrunk.last))
        assertEquals(listOf(7), shrunk.of((1..7).toList()))
        assertEquals(0, Page(0, 6, 0).first)
    }
}

/** Android puts all strings files together, so a name used in two of them breaks the build. */
class StringsFilesTest {
    private val folders = listOf("library", "player", "queue", "search", "settings", "voice")

    @Test
    fun namesStartWithTheirFolder() = folders.forEach { folder ->
        val text = File("src/main/res/values/strings_$folder.xml").readText()
        val names = Regex("<(?:string|plurals|string-array)[^>]*\\bname=\"([^\"]+)\"").findAll(text).map { it.groupValues[1] }
        assertEquals("in strings_$folder.xml", emptyList<String>(), names.filterNot { it.startsWith("${folder}_") }.toList())
    }
}
