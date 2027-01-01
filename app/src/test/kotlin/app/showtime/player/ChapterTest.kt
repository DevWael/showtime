package app.showtime.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.test.utils.FakeExtractorInput
import androidx.media3.test.utils.FakeExtractorOutput
import androidx.media3.test.utils.FakeTrackOutput
import androidx.media3.test.utils.TestUtil
import androidx.test.core.app.ApplicationProvider
import app.showtime.player.TestMedia.Mark
import app.showtime.player.chapters.Bytes
import app.showtime.player.chapters.Chapter
import app.showtime.player.chapters.ChapterReader
import app.showtime.player.chapters.Chapters
import app.showtime.player.chapters.MatroskaChapters
import app.showtime.player.chapters.chaptersIn
import app.showtime.player.film.FilmExtractors
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val MARKS = listOf(Mark(0, "The cliff"), Mark(4_000, "A man in a suit"), Mark(9_000, "Œuvre déjà vue"))
private val FOUND = MARKS.map { Chapter(it.startMs, it.title) }

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ChapterTest {
    private class InMemory(private val data: ByteArray) : Bytes {
        var most = 0
        override val length get() = data.size.toLong()
        override fun read(at: Long, into: ByteArray): Int {
            most = maxOf(most, into.size)
            val n = minOf(into.size.toLong(), data.size - at).toInt().coerceAtLeast(0)
            data.copyInto(into, 0, at.toInt(), at.toInt() + n)
            return n
        }
    }

    private fun mkv(data: ByteArray) = MatroskaChapters(InMemory(data)).read()

    // ---- mkv

    @Test
    fun `chapters in front of the film`() = assertEquals(FOUND, mkv(TestMedia.mkv(12_000, TestMedia.chapters(MARKS))))

    @Test
    fun `chapters behind the film are found through the index`() =
        assertEquals(FOUND, mkv(TestMedia.mkv(12_000, TestMedia.chapters(MARKS), chaptersLast = true)))

    @Test
    fun `a film without chapters has none`() = assertEquals(emptyList<Chapter>(), mkv(TestMedia.mkv(12_000)))

    @Test
    fun `chapters without a number of their own count too, hidden ones do not`() = assertEquals(
        listOf(Chapter(0, "One"), Chapter(5_000, "Two")),
        mkv(TestMedia.mkv(12_000, TestMedia.chapters(listOf(Mark(0, "One", uid = null), Mark(3_000, "Secret", hidden = true), Mark(5_000, "Two", uid = null))))),
    )

    @Test
    fun `one chapter around all others is not a chapter`() =
        assertEquals(FOUND, mkv(TestMedia.mkv(12_000, TestMedia.chapters(listOf(Mark(0, "The film", inside = MARKS))))))

    /** Like the one in TestUtil, but a track may be described again before its first sample, as mkv does with its index. */
    private fun samples(extractor: Extractor, data: ByteArray): FakeExtractorOutput {
        val output = FakeExtractorOutput { _, _ -> FakeTrackOutput(C.TRACK_TYPE_UNKNOWN, /* deduplicateConsecutiveFormats= */ true) }
        val input = FakeExtractorInput.Builder().setData(data).build()
        assertTrue(extractor.sniff(input))
        input.resetPeekPosition()
        extractor.init(output)
        val place = PositionHolder()
        while (true) {
            when (extractor.read(input, place)) {
                Extractor.RESULT_END_OF_INPUT -> return output
                Extractor.RESULT_SEEK -> input.setPosition(place.position.toInt())
            }
        }
    }

    @Test
    fun `chapters inside chapters stop Media3 and not us`() {
        fun theirs() = MatroskaExtractor(DefaultSubtitleParserFactory())
        val plain = TestMedia.mkv(12_000, TestMedia.chapters(MARKS))
        assertEquals(120, samples(theirs(), plain).trackOutputs.valueAt(1).sampleCount)

        val film = TestMedia.mkv(12_000, TestMedia.chapters(listOf(Mark(0, "The film", inside = MARKS))))
        // The reason for our own reader. When this no longer fails, Media3 has learned it.
        assertThrows(Exception::class.java) { samples(theirs(), film) }
        val output = samples(ours<MatroskaExtractor>(), film)
        assertEquals(2, output.numberOfTracks)
        assertEquals(120, output.trackOutputs.valueAt(1).sampleCount)
    }

    @Test
    fun `a file cut anywhere gives what is whole and never fails`() {
        val film = TestMedia.mkv(3_000, TestMedia.chapters(MARKS))
        for (end in 0..minOf(film.size, 2_500)) {
            val found = mkv(film.copyOf(end))
            assertTrue("cut at $end: $found", FOUND.containsAll(found))
        }
    }

    @Test
    fun `random damage never fails and never reads much`() {
        val film = TestMedia.mkv(3_000, TestMedia.chapters(MARKS))
        val dice = Random(7)
        repeat(3_000) {
            val broken = film.copyOf()
            repeat(1 + dice.nextInt(12)) { broken[dice.nextInt(1_500)] = dice.nextInt().toByte() }
            val file = InMemory(broken)
            MatroskaChapters(file).read()
            assertTrue(file.most <= 2 * 1024 * 1024)
        }
    }

    @Test
    fun `a list that claims to be huge is left alone`() {
        val huge = TestMedia.element(TestMedia.CHAPTERS, ByteArray(3 * 1024 * 1024))
        assertEquals(emptyList<Chapter>(), mkv(TestMedia.mkv(2_000, huge)))
    }

    @Test
    fun `nesting without end stops`() {
        var atom = TestMedia.element(0x91, 0)
        repeat(5_000) { atom = TestMedia.element(0xB6, atom) }
        assertTrue(mkv(TestMedia.mkv(2_000, TestMedia.element(TestMedia.CHAPTERS, TestMedia.element(0x45B9, atom)))).size <= 1)
    }

    @Test
    fun `it stops when nobody waits for it any more`() {
        var looks = 0
        val film = TestMedia.mkv(12_000, TestMedia.chapters(MARKS))
        assertEquals(emptyList<Chapter>(), MatroskaChapters(InMemory(film)) { ++looks < 5 }.read())
        assertEquals(5, looks)
    }

    @Test
    fun `reads a file by its address, and a missing one gives nothing`() = runBlocking {
        val file = File.createTempFile("film", ".mkv").apply { writeBytes(TestMedia.mkv(12_000, TestMedia.chapters(MARKS))) }
        val reader = ChapterReader(ApplicationProvider.getApplicationContext(), io = Dispatchers.Unconfined)
        assertEquals(FOUND, reader.read(Uri.fromFile(file).toString()))
        file.delete()
        assertEquals(emptyList<Chapter>(), reader.read(Uri.fromFile(file).toString()))
        assertEquals(emptyList<Chapter>(), reader.read("nonsense"))
    }

    // ---- mp4, which Media3 reads

    private inline fun <reified T : Extractor> ours() =
        FilmExtractors().createExtractors().single { it is T }

    private fun mp4(data: ByteArray): List<Chapter> {
        val output = TestUtil.extractAllSamplesFromByteArray(ours<androidx.media3.extractor.mp4.Mp4Extractor>(), data)
        return chaptersIn((0 until output.numberOfTracks).map { output.trackOutputs.valueAt(it).lastFormat!! })
    }

    @Test
    fun `Nero chapters in mp4`() = assertEquals(FOUND, mp4(TestMedia.mp4(12_000, nero = TestMedia.chpl(MARKS))))

    @Test
    fun `a QuickTime chapter track in mp4`() = assertEquals(FOUND, mp4(TestMedia.mp4(12_000, quickTime = MARKS)))

    @Test
    fun `mp4 without chapters`() = assertEquals(emptyList<Chapter>(), mp4(TestMedia.mp4(12_000)))

    @Test
    fun `a damaged Nero list does not stop the film`() {
        val list = TestMedia.chpl(MARKS)
        assertEquals(emptyList<Chapter>(), mp4(TestMedia.mp4(12_000, nero = TestMedia.box("chpl", list.copyOfRange(8, 40)))))
    }

    /** Media3 reads these names before the film itself and does not go on without them. Not ours to mend from outside. */
    @Test
    fun `a QuickTime chapter track outside the file stops Media3 itself`() {
        val whole = TestMedia.mp4(12_000, quickTime = MARKS)
        val cut = whole.copyOf(whole.size - 10)
        assertThrows(java.io.EOFException::class.java) { samples(androidx.media3.extractor.mp4.Mp4Extractor(DefaultSubtitleParserFactory()), cut) }
    }

    @Test
    fun `names in an encoding Media3 does not read become plain numbers`() {
        val found = mp4(TestMedia.mp4(12_000, quickTime = MARKS, encode = { byteArrayOf(-2, -1) + it.toByteArray(Charsets.UTF_16BE) }))
        assertEquals(listOf(null, null, null), Chapters.of(found, 12_000).list.map { it.title })
    }

    // ---- Putting them in order

    private fun tidy(vararg marks: Pair<Long, String?>) = Chapters.of(marks.map { Chapter(it.first, it.second) }, 60_000).list

    @Test
    fun `chapters are sorted and start at the start`() = assertEquals(
        listOf(Chapter(0, null), Chapter(10_000, "A"), Chapter(20_000, "B")),
        tidy(20_000L to "B", 10_000L to "A"),
    )

    @Test
    fun `marks at the same moment, before the start and after the end are left out`() = assertEquals(
        listOf(Chapter(0, "A"), Chapter(30_000, "C")),
        tidy(-5L to "X", 40L to "A", 500L to "B", 30_000L to "C", 59_900L to "end", 60_000L to "D", 9_000_000L to "E"),
    )

    @Test
    fun `one chapter is no chapters`() = assertTrue(tidy(0L to "The whole film").isEmpty())

    @Test
    fun `names that only repeat the number are left out`() = assertEquals(
        listOf(null, null, null, "Chapter and verse", "2001"),
        tidy(0L to "Chapter 01", 5_000L to "00:05:38.000", 10_000L to "  ", 15_000L to "Chapter\n and verse", 20_000L to "2001").map { it.title },
    )

    @Test
    fun `finds the chapter that plays`() {
        val c = Chapters.of(FOUND, 12_000)
        assertEquals(listOf(0, 0, 1, 1, 2, 2), listOf(0L, 3_999, 4_000, 8_999, 9_000, 99_000).map(c::indexAt))
        assertEquals(-1, Chapters.None.indexAt(5))
        assertEquals(12_000, c.endOf(2))
        assertNull(Chapters.None.list.firstOrNull())
    }
}
