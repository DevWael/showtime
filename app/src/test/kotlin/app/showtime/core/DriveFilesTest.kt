package app.showtime.core

import android.app.Application
import android.net.Uri
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.filesIn
import app.showtime.core.device.volumeOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val STICK = "1234-abcd"
private const val CARD = "9876-fedc"

/** The register of files open on drives. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DriveFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private var clock = 0L
    private val files = DriveFiles { clock }
    private val shut = CopyOnWriteArrayList<String>()

    private fun open(volume: String?, name: String) = files.open(volume) { Closeable { shut += name } }
    private fun opens(volume: String?) = try {
        open(volume, "again").close()
        true
    } catch (_: IOException) {
        false
    }

    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!done()) {
            assertTrue("Waited in vain. Shut: $shut", System.nanoTime() < end)
            Thread.sleep(2)
        }
    }

    @Test
    fun `only the files of that drive are shut, and those that may be anywhere`() {
        open(STICK, "stick")
        open(CARD, "card")
        open("external_primary", "tablet")
        open(null, "somewhere")
        files.cut(setOf(STICK))
        assertEquals(setOf("stick", "somewhere"), shut.toSet())
        assertEquals(setOf(STICK), files.going.value)
        assertEquals(2, files.count)
    }

    @Test
    fun `a file that hangs holds up neither the others nor who asked for it`() {
        val never = CountDownLatch(1)
        files.open(STICK) { Closeable { never.await() } }
        repeat(5) { open(STICK, "$it") }
        files.open(CARD) { Closeable { never.await() } }
        try {
            val from = System.nanoTime()
            files.cut(setOf(STICK, CARD), mostMs = 300)
            val took = (System.nanoTime() - from) / 1_000_000
            assertEquals(5, shut.size)
            assertTrue("It waits for what hangs, but not for long: $took ms", took in 290..2_000)
        } finally {
            never.countDown()
        }
    }

    @Test
    fun `the file goes first, and nobody waits for its reader`() {
        val release = CountDownLatch(1)
        files.open(STICK) { hold ->
            hold(Closeable { shut += "file" })
            Closeable { release.await(); shut += "reader" }
        }
        open(STICK, "other")
        files.cut(setOf(STICK), mostMs = 2_000)
        assertEquals("with the reader still at it", setOf("file", "other"), shut.toSet())
        release.countDown()
        until { "reader" in shut }
    }

    @Test
    fun `nothing opens there until it is back`() {
        assertTrue(files.mark(setOf(STICK)))
        assertFalse("known already", files.mark(setOf(STICK)))
        assertFalse(opens(STICK))
        assertFalse("nobody knows where that is", opens(null))
        assertTrue(opens(CARD))
        // The drive is long out by now.
        clock += 9_000_000_000
        assertFalse(opens(STICK))
        assertTrue(opens(null))
        files.back(STICK)
        assertTrue(opens(STICK))
        assertEquals(emptySet<String>(), files.going.value)
    }

    @Test
    fun `what was read while the file was shut is thrown away`() {
        assertEquals("all", open(STICK, "a").whole { "all" })
        val half = open(STICK, "b")
        try {
            half.whole { files.cut(setOf(STICK)); "half" }
            throw AssertionError("It was believed")
        } catch (_: IOException) {
        }
        assertEquals("each once", listOf("a", "b"), shut)
    }

    @Test
    fun `a folder is listed, and not while its drive goes`() {
        folder.newFile("a.srt")
        folder.newFile("b.mkv")
        assertEquals(setOf("a.srt", "b.mkv"), files.filesIn(folder.root).map { it.name }.toSet())
        assertEquals(0, files.count)
        assertEquals(emptyList<File>(), files.filesIn(File(folder.root, "none")))
        files.mark(setOf(STICK))
        assertEquals(emptyList<File>(), files.filesIn(folder.root))
    }

    @Test
    fun `the drive is told from the address`() {
        fun of(s: String) = volumeOf(Uri.parse(s))
        val own = "external_primary"
        assertEquals(STICK, of("content://media/1234-abcd/video/media/7"))
        assertEquals(STICK, of("content://media/1234-ABCD/file/7"))
        assertEquals(own, of("content://media/external_primary/video/media/7"))
        assertEquals(own, of("content://media/external/file/7"))
        assertEquals(STICK, of("file:///storage/1234-ABCD/Films/A%20film.mkv"))
        assertEquals(STICK, of("/storage/1234-ABCD/a.mkv"))
        assertEquals(STICK, of("file:///mnt/media_rw/1234-ABCD/a.mkv"))
        assertEquals("a0b1c2d3e4f56789", of("file:///storage/A0B1C2D3E4F56789/a.mkv"))
        assertEquals("57f8f4bc-abf4-655f-bf67-946fc0f9f25b", of("file:///storage/57f8f4bc-abf4-655f-bf67-946fc0f9f25b/a.mkv"))
        assertEquals(own, of("file:///storage/emulated/0/Movies/a.mkv"))
        assertEquals(own, of("file:///sdcard/a.mkv"))
        val drives = "content://com.android.externalstorage.documents"
        assertEquals(STICK, of("$drives/tree/1234-ABCD%3AFilms/document/1234-ABCD%3AFilms%2Fa.mkv"))
        assertEquals(STICK, of("$drives/document/1234-ABCD%3Aa.mkv"))
        assertEquals(own, of("$drives/tree/primary%3A/document/primary%3AMovies%2Fa.mkv"))
        for (unknown in listOf("", "file:///storage/usbotg/a.mkv", "file:///tmp/a.mkv", "content://elsewhere/1234-ABCD/a", "$drives/root/1234-ABCD", "http://a/b", "content://media")) {
            assertNull(unknown, of(unknown))
        }
    }
}
