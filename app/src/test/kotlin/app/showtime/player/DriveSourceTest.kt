@file:OptIn(UnstableApi::class)

package app.showtime.player

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.device.DriveFiles
import app.showtime.player.film.DriveSource
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Files in which the film does not start at 0, and ones without a length. */
private class Pieces : ContentProvider() {
    lateinit var file: File

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        val open = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val (from, length) = uri.pathSegments.map { it.toLong() }
        return AssetFileDescriptor(open, from, length)
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "video/mp4"
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** Our own way of reading films. How the kernel of a unit shuts a file under a reader is not something this can show. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 36])
class DriveSourceTest {
    @get:Rule val folder = TemporaryFolder()
    private val data = ByteArray(300_000) { (it * 31 + it / 256).toByte() }
    private val file by lazy { folder.newFile("film.mkv").apply { writeBytes(data) } }
    private val files = DriveFiles()
    private val source: DataSource = DriveSource.Factory(ApplicationProvider.getApplicationContext(), files).createDataSource()
    private lateinit var pieces: Pieces

    @Before fun provide() {
        pieces = Robolectric.buildContentProvider(Pieces::class.java).create("pieces").get().also { it.file = file }
    }

    @After fun close() = source.close()

    private fun part(from: Long, length: Long) = Uri.parse("content://pieces/$from/$length")
    private fun spec(uri: Uri, at: Long = 0, length: Long = C.LENGTH_UNSET.toLong()) = DataSpec(uri, at, length)
    private fun read(spec: DataSpec): Pair<Long, ByteArray> {
        val length = source.open(spec)
        return (length to DataSourceUtil.readToEnd(source)).also { source.close() }
    }

    private fun code(what: () -> Unit): Int = try {
        what()
        throw AssertionError("It worked")
    } catch (e: DataSourceException) {
        e.reason
    }

    @Test
    fun `a file, from any place and as much as was asked for`() {
        val uri = Uri.fromFile(file)
        read(spec(uri)).let { (length, all) -> assertEquals(300_000, length); assertArrayEquals(data, all) }
        read(spec(uri, 299_000)).let { (length, all) -> assertEquals(1_000, length); assertArrayEquals(data.copyOfRange(299_000, 300_000), all) }
        read(spec(uri, 10, 100)).let { (length, all) -> assertEquals(100, length); assertArrayEquals(data.copyOfRange(10, 110), all) }
        read(spec(Uri.parse(file.path), 300_000)).let { (length, all) -> assertEquals("right at the end", 0, length); assertEquals(0, all.size) }
        assertEquals(0, files.count)
    }

    @Test
    fun `a film inside another file`() {
        val uri = part(1_000, 5_000)
        read(spec(uri)).let { (length, all) -> assertEquals(5_000, length); assertArrayEquals(data.copyOfRange(1_000, 6_000), all) }
        read(spec(uri, 4_990)).let { (length, all) -> assertEquals(10, length); assertArrayEquals(data.copyOfRange(5_990, 6_000), all) }
        assertEquals(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, code { source.open(spec(uri, 5_001)) })
    }

    @Test
    fun `past the end, and nothing there`() {
        assertEquals(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, code { source.open(spec(Uri.fromFile(file), 300_001)) })
        source.close()
        assertEquals("closed after a fault as well", 0, files.count)
        assertEquals(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, code { source.open(spec(Uri.fromFile(File(folder.root, "no.mkv")))) })
        source.close()
        assertEquals(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, code { source.open(spec(Uri.parse("content://nobody/1"))) })
    }

    @Test
    fun `what comes through a pipe has no length`() {
        val (pipe, end) = pipe()
        val writer = CompletableFuture.runAsync { end.get().use { it.write(data, 0, 5_000) } }
        val (length, all) = read(spec(Uri.fromFile(pipe)))
        assertEquals(C.LENGTH_UNSET.toLong(), length)
        assertArrayEquals(data.copyOf(5_000), all)
        writer.get(5, TimeUnit.SECONDS)
    }

    private fun pipe(): Pair<File, CompletableFuture<FileOutputStream>> {
        val pipe = File(folder.root, "pipe")
        assertEquals(0, ProcessBuilder("mkfifo", pipe.path).start().waitFor())
        // Opening either end waits for the other one.
        return pipe to CompletableFuture.supplyAsync { FileOutputStream(pipe) }
    }

    /** Ends with what the reader got: the number of bytes, or the error. */
    private fun reading() = CompletableFuture.supplyAsync {
        try {
            source.read(ByteArray(1_000), 0, 1_000)
        } catch (e: Throwable) {
            e
        }
    }

    @Test
    fun `cut in the middle of a read it fails, and never ends`() {
        for (more in listOf(true, false)) {
            val (pipe, end) = pipe()
            source.open(spec(Uri.fromFile(pipe)))
            val got = reading()
            Thread.sleep(100)
            assertTrue("it waits for the drive", !got.isDone)
            files.cut(setOf("1234-abcd"))
            // Here the reader only wakes up with something to read, or with the end of it. It may believe neither.
            end.get().use { if (more) it.write(1) }
            val error = got.get(5, TimeUnit.SECONDS)
            assertTrue("$error", error is IOException)
            assertTrue("the next one too", reading().get() is IOException)
            source.close()
            files.back("1234-abcd")
            pipe.delete()
        }
    }

    @Test
    fun `once cut it reads nothing, whatever file has its number now, and opens again when the drive is back`() {
        val uri = Uri.fromFile(file)
        source.open(spec(uri))
        assertEquals(1_000, reading().get())
        files.cut(setOf("1234-abcd"))
        val others = List(20) { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
        repeat(3) { assertTrue(reading().get() is IOException) }
        source.close()
        assertEquals("while it goes", PlaybackException.ERROR_CODE_IO_UNSPECIFIED, code { source.open(spec(uri)) })
        source.close()
        files.back("1234-abcd")
        assertArrayEquals("the same source", data, read(spec(uri)).second)
        others.forEach { it.close() }
    }

    @Test
    fun `read and cut at the same moment, again and again`() {
        val uri = Uri.fromFile(file)
        repeat(200) { round ->
            source.open(spec(uri))
            val reader = CompletableFuture.supplyAsync {
                val piece = ByteArray(97)
                var at = 0
                try {
                    while (true) {
                        val n = source.read(piece, 0, piece.size)
                        if (n < 0) return@supplyAsync at == data.size
                        for (i in 0 until n) if (piece[i] != data[at + i]) return@supplyAsync false
                        at += n
                    }
                } catch (_: IOException) {
                    true
                }
            }
            Thread.sleep(0, (round % 20) * 20_000)
            files.cut(setOf("1234-abcd"))
            assertEquals("round $round: a false end, or bytes of another file", true, reader.get(5, TimeUnit.SECONDS))
            source.close()
            files.back("1234-abcd")
        }
    }
}
