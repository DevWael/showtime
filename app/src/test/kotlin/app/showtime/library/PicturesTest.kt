package app.showtime.library

import android.graphics.Bitmap
import android.graphics.Color
import app.showtime.core.model.Video
import app.showtime.testing.Samples
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicturesTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val files = OpenFiles()
    private val opened = AtomicInteger()
    private val closed = AtomicInteger()
    private val film = Samples.spring
    private var stamp = "v1"

    /** Black until [blackUntil], then red. */
    private var blackUntil = 0L
    private var readable = true

    private val readers = FilmReaders {
        if (!readable) throw IOException("broken")
        opened.incrementAndGet()
        object : FilmReader {
            var shut = false
            override val durationMs = 100_000L
            override val width = 1920
            override val height = 1080
            override fun frame(atMs: Long, widthPx: Int): Bitmap {
                check(!shut) { "closed" }
                return Bitmap.createBitmap(widthPx, widthPx * 9 / 16, Bitmap.Config.ARGB_8888)
                    .apply { eraseColor(if (atMs < blackUntil) Color.BLACK else Color.RED) }
            }

            override fun close() {
                shut = true
                closed.incrementAndGet()
            }
        }
    }

    private fun pictures() = FilmPictures(
        PictureFiles(File(folder.root, "p"), 1L shl 20), files, readers, scope, { "${it.id} $stamp" }, memoryBytes = 1 shl 22, idleMs = 200,
    )

    @After fun stop() = scope.cancel()

    private fun poster(p: FilmPictures, v: Video = film, width: Int = 256) = runBlocking { p.poster(v, width) }

    @Test
    fun aPosterIsMadeOnceAndOutlivesItsDrive() {
        val first = pictures()
        runBlocking { List(6) { async { first.poster(film, 256) } }.awaitAll() }.forEach { assertNotNull(it) }
        assertEquals("once for all who ask", 1, opened.get())
        assertEquals("and shut again", 0, files.count)
        // A new start of the app, with the drive out.
        val out = film.copy(available = false)
        assertNotNull(poster(pictures(), out))
        assertEquals(1, opened.get())
        // Another film's drive is out too, and it never had one.
        assertNull(poster(pictures(), Samples.lake.copy(available = false)))
        // The file was changed.
        stamp = "v2"
        assertNotNull(poster(pictures()))
        assertEquals(2, opened.get())
    }

    @Test
    fun aSmallPictureIsReadSmall() {
        val p = pictures()
        poster(p, width = 1072)
        assertTrue("${poster(p, width = 136)!!.width}", poster(p, width = 136)!!.width in 134..270)
        assertTrue(poster(p, width = 1072)!!.width >= 1072)
    }

    @Test
    fun aBlackStartIsPassedOver() {
        blackUntil = 20_000
        val c = poster(pictures())!!.getPixel(50, 50)
        assertTrue("red is ${Color.red(c)}", Color.red(c) > 200)
        // All of it black: then black it is.
        blackUntil = Long.MAX_VALUE
        stamp = "night"
        assertNotNull(poster(pictures()))
    }

    @Test
    fun aBrokenFilmIsTriedOnce() {
        readable = false
        val p = pictures()
        assertNull(poster(p))
        readable = true
        assertNull("not at every look", poster(p))
        stamp = "repaired"
        assertNotNull(poster(p))
    }

    @Test
    fun draggingUsesOneReaderAndLetsGoOfIt() {
        val p = pictures()
        runBlocking { for (at in 0..20) assertNotNull(p.frame(film, at * 1_000L, 320)) }
        assertEquals(1, opened.get())
        runBlocking { p.frame(Samples.lake, 5, 320) }
        assertEquals("another film", listOf(2, 1), listOf(opened.get(), closed.get()))
        Thread.sleep(600)
        assertEquals("nothing stays open", 0, files.count)
        assertEquals(2, closed.get())
    }

    @Test
    fun aDriveThatGoesShutsTheReader() = runBlocking {
        val p = pictures()
        p.frame(film, 1, 320)
        files.close(film.volumeId)
        p.forget(film.volumeId)
        assertEquals(1, closed.get())
        assertNull(p.frame(film, 2, 320))
        files.back(film.volumeId)
        assertNotNull(p.frame(film, 2, 320))
    }

    @Test
    fun thePlaceReachedIsKeptForADriveThatIsOut() = runBlocking {
        val p = pictures()
        val left = film.copy(positionMs = 7_000)
        assertNotNull(p.frame(left, 7_000, 1072))
        val out = left.copy(available = false)
        assertNotNull(pictures().frame(out, 7_000, 1072))
        assertNull("other frames are not", pictures().frame(out, 8_000, 1072))
    }

    @Test
    fun theOldestPicturesGoWhenThereAreTooMany() {
        val dir = File(folder.root, "full")
        val store = PictureFiles(dir, 3_000)
        dir.mkdirs()
        for (i in 1..5) File(dir, "$i").apply { writeBytes(ByteArray(1_000)); setLastModified(i * 10_000L) }
        store.trim()
        assertEquals(setOf("3", "4", "5"), dir.list()!!.toSet())
    }
}
