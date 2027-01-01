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
@Config(application = Application::class, sdk = [29, 33, 36])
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
            val dying = object : PretendFile() {
                var reads = 0
                override fun size() = real.size() * 50
                override fun read(dst: ByteBuffer, position: Long): Int =
                    if (++reads > 1) throw IOException("EIO") else real.read(ByteBuffer.wrap(dst.array(), 0, 2_000), position)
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

    /** Two hours at 24 pictures a second, of 2, 4 and 8 GB, with a line every five seconds. None may be missing. */
    @Test
    fun filmsOfTwoHoursAreReadToTheEnd() {
        for (name in listOf("mkv", "mp4")) {
            for (pictureBytes in listOf(12_000, 23_000, 45_000)) {
                val file = if (name == "mkv") longMatroska(PICTURES, pictureBytes) else longMp4(PICTURES, pictureBytes)
                val film = FilmSubtitles.read(file)
                val what = "$name of ${file.size() / 1_000_000} MB"
                println("$what: ${film.tracks.single().lines.size} of $LINES lines, read ${file.taken / 1_000_000} MB in ${file.reads} pieces")
                assertEquals(what, LINES, film.tracks.single().lines.size)
                assertEquals(what, "Line ${LINES - 1}", film.tracks.single().lines.last().text)
                assertEquals(what, (LINES - 1) * 5_000L, film.tracks.single().lines.last().startMs)
                assertTrue(what, film.whole)
                assertTrue("$what: a small piece for each picture", file.taken < PICTURES * 5_000L)
            }
        }
    }

    @Test
    fun aFilmThatWasGivenUpSaysSo() {
        val film = FilmSubtitles.read(longMatroska(2_000, 20_000), mostBytes = 1_000_000)
        assertEquals(false, film.whole)
        assertTrue("what was read is kept", film.tracks.single().lines.isNotEmpty())
        assertTrue(read(bytes("two-tracks.mkv")).whole)
        assertTrue("without subtitles there is nothing more to know", read(bytes("no-text.mp4")).whole)
    }

    /** Media3 needs minutes for a megabyte of these. */
    @Test(timeout = 20_000)
    fun aLineMadeToKeepUsBusy() {
        val film = FilmSubtitles.read(longMatroska(48, 1_000) { if (it == 0) "{\\".repeat(400_000) else "Line $it" })
        assertEquals(emptyList<String>(), film.tracks.flatMap { it.lines }.map { it.text }.filter { it.length > 500 })
    }

    private fun size(n: Long) = ByteBuffer.allocate(8).putLong(n or (1L shl 56)).array()
    private fun id(id: Long): ByteArray = ByteBuffer.allocate(8).putLong(id).array().dropWhile { it == 0.toByte() }.toByteArray()
    private fun e(id: Long, vararg inside: ByteArray) = inside.fold(ByteArray(0)) { a, b -> a + b }.let { id(id) + size(it.size.toLong()) + it }
    private fun n(id: Long, value: Long) = e(id, ByteBuffer.allocate(8).putLong(value).array())
    private fun s(id: Long, value: String) = e(id, value.toByteArray())

    private fun longMatroska(pictures: Int, pictureBytes: Int, line: (Int) -> String = { "Line $it" }) = BigFile().apply {
        add(e(0x1A45DFA3, n(0x4286, 1), n(0x42F7, 1), n(0x42F2, 4), n(0x42F3, 8), s(0x4282, "matroska"), n(0x4287, 4), n(0x4285, 2)))
        add(id(0x18538067) + byteArrayOf(1, -1, -1, -1, -1, -1, -1, -1))
        add(e(0x1549A966, n(0x2AD7B1, 1_000_000)))
        val video = e(0xAE, n(0xD7, 1), n(0x73C5, 1), n(0x83, 1), s(0x86, "V_MPEG4/ISO/ASP"), e(0xE0, n(0xB0, 64), n(0xBA, 36)))
        val text = e(0xAE, n(0xD7, 2), n(0x73C5, 2), n(0x83, 17), s(0x86, "S_TEXT/UTF8"), s(0x22B59C, "eng"))
        add(e(0x1654AE6B, video, text))
        // A cluster is a second of film.
        for (second in 0 until pictures / 24) {
            val words = if (second % 5 != 0) ByteArray(0) else {
                e(0xA0, e(0xA1, byteArrayOf(0x82.toByte(), 0, 0, 0), line(second / 5).toByteArray()), n(0x9B, 500))
            }
            val time = n(0xE7, second * 1_000L)
            add(id(0x1F43B675) + size(time.size + 24L * (1 + 8 + 4 + pictureBytes) + words.size) + time)
            repeat(24) {
                add(id(0xA3) + size(4L + pictureBytes) + byteArrayOf(0x81.toByte(), 0, (it * 40 shr 8).toByte(), (it * 40).toByte()))
                addNothing(pictureBytes)
                if (it == 11) add(words)
            }
        }
    }

    private fun box(type: String, vararg inside: ByteArray): ByteArray {
        val body = inside.fold(ByteArray(0)) { a, b -> a + b }
        return ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()
    }

    private fun ints(vararg n: Int): ByteArray = ByteBuffer.allocate(n.size * 4).also { n.forEach(it::putInt) }.array()
    private fun table(count: Int, width: Int, fill: ByteBuffer.(Int) -> Unit): ByteArray =
        ByteBuffer.allocate(count * width).also { for (i in 0 until count) it.fill(i) }.array()

    private fun longMp4(pictures: Int, pictureBytes: Int) = BigFile().apply {
        add(box("ftyp", "isom".toByteArray(), ints(0), "isom".toByteArray()))
        val seconds = pictures / 24
        val lines = (seconds + 4) / 5
        val words = Array(lines) { "Line $it".toByteArray().let { t -> byteArrayOf(0, t.size.toByte()) + t } }
        add(ints(1) + "mdat".toByteArray() + ByteBuffer.allocate(8).putLong(16L + pictures.toLong() * pictureBytes + words.sumOf { it.size }).array())
        // A chunk is a second of film, and a line follows every fifth.
        val chunks = LongArray(seconds)
        val lineAt = LongArray(lines)
        for (second in 0 until seconds) {
            chunks[second] = size()
            repeat(24) { addNothing(pictureBytes) }
            if (second % 5 == 0) {
                lineAt[second / 5] = size()
                add(words[second / 5])
            }
        }
        fun track(id: Int, kind: String, head: ByteArray, sample: ByteArray, each: Int, count: Int, perChunk: Int, sizes: ByteArray, at: LongArray): ByteArray {
            val matrix = ints(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)
            return box(
                "trak",
                box("tkhd", ints(7, 0, 0, id, 0, seconds * 1000, 0, 0, 0, 0), matrix, ints(64 shl 16, 36 shl 16)),
                box(
                    "mdia",
                    box("mdhd", ints(0, 0, 0, 24_000, seconds * 24_000), byteArrayOf(0x15, 0xC7.toByte(), 0, 0)),
                    box("hdlr", ints(0, 0), kind.toByteArray(), ints(0, 0, 0), byteArrayOf(0)),
                    box(
                        "minf", head,
                        box(
                            "stbl", box("stsd", ints(0, 1), sample), box("stts", ints(0, 1, count, each)),
                            box("stsc", ints(0, 1, 1, perChunk, 1)), box("stsz", sizes),
                            box("co64", ints(0, at.size), table(at.size, 8) { putLong(at[it]) }),
                        ),
                    ),
                ),
            )
        }
        val picture = box("s263", ints(0, 1, 0, 0, 0, 0), byteArrayOf(0, 64, 0, 36), ints(0x480000, 0x480000, 0, 0x10000), ByteArray(30), byteArrayOf(0, 24, -1, -1))
        val text = box("tx3g", ints(0, 1, 0, 0, 0, 0, 0, 0, 0, 0), ByteArray(6))
        add(
            box(
                "moov",
                box("mvhd", ints(0, 0, 0, 1000, seconds * 1000, 0x10000, 0x01000000, 0, 0, 0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000, 0, 0, 0, 0, 0, 0, 3)),
                track(1, "vide", box("vmhd", ints(1, 0, 0)), picture, 1_000, pictures, 24, ints(0, pictureBytes, pictures), chunks),
                track(2, "text", box("nmhd", ints(0)), text, 120_000, lines, 1, ints(0, 0, lines) + table(lines, 4) { putInt(words[it].size) }, lineAt),
            ),
        )
    }

    private companion object {
        const val PICTURES = 2 * 3600 * 24
        const val LINES = 2 * 3600 / 5
    }
}

/** A file that is only a place in memory. */
private abstract class PretendFile : FileChannel() {
    override fun read(dst: ByteBuffer): Int = error("")
    override fun read(dsts: Array<out ByteBuffer>, offset: Int, length: Int): Long = error("")
    override fun write(src: ByteBuffer): Int = error("")
    override fun write(srcs: Array<out ByteBuffer>, offset: Int, length: Int): Long = error("")
    override fun write(src: ByteBuffer, position: Long): Int = error("")
    override fun position(): Long = error("")
    override fun position(newPosition: Long): FileChannel = error("")
    override fun truncate(size: Long): FileChannel = error("")
    override fun force(metaData: Boolean) = error("")
    override fun transferTo(position: Long, count: Long, target: java.nio.channels.WritableByteChannel): Long = error("")
    override fun transferFrom(src: java.nio.channels.ReadableByteChannel, position: Long, count: Long): Long = error("")
    override fun map(mode: MapMode, position: Long, size: Long): java.nio.MappedByteBuffer = error("")
    override fun lock(position: Long, size: Long, shared: Boolean): java.nio.channels.FileLock = error("")
    override fun tryLock(position: Long, size: Long, shared: Boolean): java.nio.channels.FileLock = error("")
    override fun implCloseChannel() = Unit
}

/** Gigabytes, of which only the parts that are not zero are kept. */
private class BigFile : PretendFile() {
    private var end = 0L
    private val starts = ArrayList<Long>()
    private val parts = ArrayList<ByteArray>()
    var taken = 0L
    var reads = 0

    fun add(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        starts += end
        parts += bytes
        end += bytes.size
    }

    fun addNothing(count: Int) {
        end += count
    }

    override fun size() = end

    override fun read(dst: ByteBuffer, position: Long): Int {
        val count = minOf(dst.remaining().toLong(), end - position).toInt()
        if (count <= 0) return -1
        val piece = ByteArray(count)
        var i = starts.binarySearch(position).let { if (it < 0) maxOf(-it - 2, 0) else it }
        while (i < starts.size && starts[i] < position + count) {
            val from = maxOf(starts[i], position)
            val to = minOf(starts[i] + parts[i].size, position + count)
            if (from < to) parts[i].copyInto(piece, (from - position).toInt(), (from - starts[i]).toInt(), (to - starts[i]).toInt())
            i++
        }
        dst.put(piece)
        taken += count
        reads++
        return count
    }
}
