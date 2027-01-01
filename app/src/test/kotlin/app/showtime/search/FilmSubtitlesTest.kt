package app.showtime.search

import android.app.Application
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.CancellationException
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Small films made with ffmpeg: English as srt and Arabic as ass in the mkv, both as tx3g in the mp4. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 36])
class FilmSubtitlesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun bytes(name: String) = requireNotNull(javaClass.getResourceAsStream("/subtitles/$name")).readBytes()
    private fun read(bytes: ByteArray, goOn: () -> Unit = {}, most: Long = 1_000_000_000): InsideFilm {
        val file = folder.newFile().apply { writeBytes(bytes) }
        return FileChannel.open(file.toPath(), StandardOpenOption.READ).use { FilmSubtitles.read(it, goOn, most) }
    }

    private val english = listOf("You are Franck.", "I've come a long way for you, Franck.")
    private val arabic = listOf("إلى أين تذهب يا صديقي؟")

    @Test
    fun matroska() = both(read(bytes("two-tracks.mkv")))

    @Test
    fun mp4() = both(read(bytes("two-tracks.mp4")))

    private fun both(film: InsideFilm) {
        assertEquals(listOf("en", "ar"), film.languages)
        assertEquals(listOf("en", "ar"), film.tracks.map { it.language })
        assertEquals(english, film.tracks[0].lines.map { it.text })
        assertEquals(arabic, film.tracks[1].lines.map { it.text })
        val times = film.tracks[0].lines.map { it.startMs } + film.tracks[1].lines.map { it.startMs }
        listOf(500L, 2_000L, 1_000L).zip(times).forEach { (wanted, is_) -> assertTrue("$times", is_ in wanted - 25..wanted + 25) }
    }

    @Test
    fun noTextInside() {
        val film = read(bytes("no-text.mp4"))
        assertEquals(0, film.tracks.size)
        assertEquals(emptyList<String>(), film.languages)
    }

    @Test
    fun cutOffFilmsGiveWhatIsThere() {
        for (name in listOf("two-tracks.mkv", "two-tracks.mp4", "no-text.mp4")) {
            val whole = bytes(name)
            for (size in 0..whole.size step 97) read(whole.copyOf(size))
        }
        val mkv = bytes("two-tracks.mkv")
        val half = read(mkv.copyOf(mkv.size * 2 / 3))
        assertEquals("the first line comes early in the file", english[0], half.tracks.first().lines.first().text)
    }

    @Test(timeout = 120_000)
    fun brokenFilmsDoNotThrowOrHang() {
        val random = Random(7)
        for (name in listOf("two-tracks.mkv", "two-tracks.mp4")) {
            repeat(150) {
                val broken = bytes(name)
                repeat(12) { broken[random.nextInt(broken.size)] = random.nextInt().toByte() }
                read(broken)
            }
        }
        read(random.nextBytes(100_000))
        read("1\n00:00:01,000 --> 00:00:02,000\nnot a film".toByteArray())
    }

    @Test
    fun aFileThatNeverEndsIsLetGo() {
        val film = read(bytes("two-tracks.mkv"), most = 40)
        assertEquals(0, film.tracks.size)
    }

    @Test
    fun aDriveThatStopsIsNotABrokenFilm() {
        val file = folder.newFile().apply { writeBytes(bytes("two-tracks.mkv") + ByteArray(200_000)) }
        FileChannel.open(file.toPath(), StandardOpenOption.READ).use { real ->
            val dying = object : FileChannel() {
                var reads = 0
                override fun size() = real.size() * 50
                override fun read(dst: ByteBuffer, position: Long): Int =
                    if (++reads > 1) throw IOException("EIO") else real.read(ByteBuffer.wrap(dst.array(), 0, 2_000), position)

                override fun read(dst: ByteBuffer) = error("")
                override fun read(dsts: Array<out ByteBuffer>, offset: Int, length: Int) = error("")
                override fun write(src: ByteBuffer) = error("")
                override fun write(srcs: Array<out ByteBuffer>, offset: Int, length: Int) = error("")
                override fun write(src: ByteBuffer, position: Long) = error("")
                override fun position() = error("")
                override fun position(newPosition: Long) = error("")
                override fun truncate(size: Long) = error("")
                override fun force(metaData: Boolean) = error("")
                override fun transferTo(position: Long, count: Long, target: java.nio.channels.WritableByteChannel) = error("")
                override fun transferFrom(src: java.nio.channels.ReadableByteChannel, position: Long, count: Long) = error("")
                override fun map(mode: MapMode, position: Long, size: Long) = error("")
                override fun lock(position: Long, size: Long, shared: Boolean) = error("")
                override fun tryLock(position: Long, size: Long, shared: Boolean) = error("")
                override fun implCloseChannel() = Unit
            }
            assertThrows(IOException::class.java) { FilmSubtitles.read(dying) }
        }
    }

    @Test
    fun itStopsWhenTold() {
        var asked = 0
        assertThrows(CancellationException::class.java) {
            read(bytes("two-tracks.mkv"), { if (++asked == 5) throw CancellationException() })
        }
        assertEquals(5, asked)
    }

    /** Most of a film is picture. It is jumped over, which is what keeps a 4 GB film bearable. */
    @Test
    fun thePictureIsNotRead() {
        val big = bigFilm(folder.newFile(), pictures = 200, pictureBytes = 300_000)
        var fills = 0
        val film = FileChannel.open(big.toPath(), StandardOpenOption.READ).use { FilmSubtitles.read(it, { fills++ }) }
        assertEquals(200, film.tracks.single().lines.size)
        assertEquals("Line 199", film.tracks.single().lines.last().text)
        // At most one piece of 32 KB for each picture and its line, out of 60 MB. goOn is also asked at every step.
        assertTrue("asked $fills times", fills < 2_000)
        FileChannel.open(big.toPath(), StandardOpenOption.READ).use {
            val few = FilmSubtitles.read(it, mostBytes = 15_000_000)
            assertEquals("it needs less than a quarter of the file", 200, few.tracks.single().lines.size)
        }
    }

    /** A Matroska file by hand: one picture track of zeros, one text track. */
    private fun bigFilm(file: File, pictures: Int, pictureBytes: Int): File {
        fun size(n: Long) = ByteBuffer.allocate(8).putLong(n or (1L shl 56)).array()
        fun id(id: Long): ByteArray = ByteBuffer.allocate(8).putLong(id).array().dropWhile { it == 0.toByte() }.toByteArray()
        fun e(id: Long, vararg inside: ByteArray): ByteArray {
            val body = inside.fold(ByteArray(0)) { a, b -> a + b }
            return id(id) + size(body.size.toLong()) + body
        }
        fun n(id: Long, value: Long) = e(id, ByteBuffer.allocate(8).putLong(value).array())
        fun s(id: Long, value: String) = e(id, value.toByteArray())
        val head = e(0x1A45DFA3, n(0x4286, 1), n(0x42F7, 1), n(0x42F2, 4), n(0x42F3, 8), s(0x4282, "matroska"), n(0x4287, 4), n(0x4285, 2))
        val info = e(0x1549A966, n(0x2AD7B1, 1_000_000))
        val video = e(0xAE, n(0xD7, 1), n(0x73C5, 1), n(0x83, 1), s(0x86, "V_MPEG4/ISO/ASP"), e(0xE0, n(0xB0, 64), n(0xBA, 36)))
        val text = e(0xAE, n(0xD7, 2), n(0x73C5, 2), n(0x83, 17), s(0x86, "S_TEXT/UTF8"), s(0x22B59C, "eng"))
        file.outputStream().buffered().use { out ->
            out.write(head)
            out.write(id(0x18538067))
            out.write(byteArrayOf(1, -1, -1, -1, -1, -1, -1, -1))
            out.write(info)
            out.write(e(0x1654AE6B, video, text))
            for (i in 0 until pictures) {
                val picture = e(0xA3, byteArrayOf(0x81.toByte(), 0, 0, 0x80.toByte()), ByteArray(pictureBytes))
                val line = e(0xA0, e(0xA1, byteArrayOf(0x82.toByte(), 0, 0, 0), "Line $i".toByteArray()), n(0x9B, 500))
                out.write(e(0x1F43B675, n(0xE7, i * 1_000L), picture, line))
            }
        }
        return file
    }
}
