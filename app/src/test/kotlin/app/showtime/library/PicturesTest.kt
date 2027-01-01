package app.showtime.library

import android.graphics.Bitmap
import android.graphics.Color
import app.showtime.core.device.DriveFiles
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
    private val files = DriveFiles()
    private val opened = AtomicInteger()
    private val closed = AtomicInteger()
    private val film = Samples.spring
    private var stamp = "v1"

    /** Black until [blackUntil], then red. */
    private var blackUntil = 0L
    private var readable = true

    private val tries = AtomicInteger()
    private var now = 0L
    private val readers = FilmReaders { _, _ ->
        tries.incrementAndGet()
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
        now = { now },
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

    private fun waitMinutes(minutes: Int) { now += minutes * 60_000L }

    @Test
    fun aDriveThatWasSlowGetsItsPicturesLater() {
        readable = false
        val p = pictures()
        assertNull("nothing was asked for yet", runBlocking { p.posterAgainIn(film) })
        assertNull(poster(p))
        assertEquals(60_000L, runBlocking { p.posterAgainIn(film) })
        readable = true
        now += 59_999
        assertNull(poster(p))
        now += 1
        assertNotNull(poster(p))
        assertNull(runBlocking { p.posterAgainIn(film) })
    }

    @Test
    fun aBrokenFilmIsLeftAloneLongerEachTimeAndThenForGood() {
        readable = false
        val p = pictures()
        poster(p)
        for ((i, minutes) in listOf(1, 5, 30).withIndex()) {
            waitMinutes(minutes - 1)
            poster(p)
            assertEquals("before $minutes minutes", i + 1, tries.get())
            waitMinutes(1)
            poster(p)
            assertEquals("after $minutes minutes", i + 2, tries.get())
        }
        waitMinutes(10_000)
        assertNull(poster(p))
        assertEquals(4, tries.get())
        assertNull("nobody waits for it", runBlocking { p.posterAgainIn(film) })
        // Its drive was out and is back.
        p.forget(film.volumeId)
        readable = true
        assertNotNull(poster(p))
    }

    @Test
    fun aFilmThatStillHangsIsNotOpenedAgain() = runBlocking {
        var hangs = true
        val p = hanging(100) { hangs }
        assertNull(p.poster(film, 256))
        assertNull(p.frame(film, 5_000, 320))
        assertEquals(2, hanging.get())
        waitMinutes(1)
        assertNull(p.poster(film, 256))
        assertNull(p.frame(film, 5_000, 320))
        assertEquals("no second one beside it", 2, hanging.get())
        hangs = false
        letGo.countDown()
        Thread.sleep(300)
        assertNull("it has to wait again", p.frame(film, 5_000, 320))
        waitMinutes(5)
        assertNotNull(p.poster(film, 256))
        assertNotNull(p.frame(film, 5_000, 320))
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
        files.cut(setOf(film.volumeId))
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

    @Test
    fun halfAPictureIsNotKept() {
        val dir = File(folder.root, "half")
        val red = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        PictureFiles(dir, 1L shl 20).write("old", red)
        val failing = listOf<(Bitmap, java.io.OutputStream) -> Boolean>(
            { b, out -> b.compress(Bitmap.CompressFormat.JPEG, 86, out); false },
            { _, out -> out.write(1); throw IOException("No space left") },
        )
        for (pack in failing) {
            val files = PictureFiles(dir, 1L shl 20, pack)
            files.write("new", red)
            assertEquals("nothing left lying about", emptyList<String>(), dir.list()!!.filter { it.endsWith(".tmp") })
            assertNull(files.read("new", 16))
            files.write("old", red)
            assertNotNull("the good one stays", files.read("old", 16))
        }
    }

    // ---- Films that hang

    private val letGo = java.util.concurrent.CountDownLatch(1)
    @After fun letThemGo() = letGo.countDown()

    private val hanging = AtomicInteger()
    private fun hanging(limitMs: Long, hangs: (String) -> Boolean) = FilmPictures(
        PictureFiles(File(folder.root, "p"), 1L shl 20), files,
        { uri, hold -> if (hangs(uri)) { hanging.incrementAndGet(); letGo.await() }; readers.open(uri, hold) },
        scope, { "${it.id} $stamp" }, memoryBytes = 1 shl 22, idleMs = 200, limitMs = limitMs, now = { now },
    )

    @Test
    fun filmsThatHangDoNotHoldUpTheOthers() = runBlocking {
        val bad = List(4) { film.copy(id = 50L + it, uri = "hangs") }
        val p = hanging(300) { it == "hangs" }
        val waiting = bad.map { async { p.poster(it, 256) } }
        // Both places are taken before the good one asks.
        while (hanging.get() < 2) kotlinx.coroutines.delay(5)
        val start = System.nanoTime()
        fun took() = (System.nanoTime() - start) / 1_000_000
        // By the clock: a wait for a hanging film does not listen to a time limit from outside.
        kotlinx.coroutines.delay(1)
        val good = p.poster(film, 256)
        assertTrue("${took()} ms", took() < 3_000)
        assertNotNull("a good one behind four bad ones", good)
        waiting.awaitAll().forEach { assertNull(it) }

        val drag = took()
        assertNull(p.frame(bad[0], 5_000, 320))
        assertNotNull("dragging goes on", p.frame(film, 5_000, 320))
        assertTrue("${took() - drag} ms", took() - drag < 3_000)
        val from = System.nanoTime()
        assertNull(p.frame(bad[0], 6_000, 320))
        assertTrue("it is not waited for twice", System.nanoTime() - from < 250_000_000)
    }

    @Test
    fun aFileIsShutWhileItIsStillBeingOpened() {
        val shut = java.util.concurrent.CountDownLatch(1)
        val held = java.util.concurrent.CountDownLatch(1)
        var error: Throwable? = null
        val opening = Thread {
            try {
                files.open("usb", 1) { hold ->
                    hold(java.io.Closeable { shut.countDown() })
                    held.countDown()
                    // As setDataSource does: it ends when its file is shut.
                    if (!shut.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw AssertionError("nobody shut it")
                    java.io.Closeable { }
                }
            } catch (e: Throwable) {
                error = e
            }
        }.apply { start() }
        held.await()
        files.cut(setOf("usb"))
        opening.join()
        assertTrue("$error", error is IOException)
        assertEquals(0, files.count)
    }

    @Test
    fun theFileIsHandedOverBeforeItIsRead() {
        // A file that is no film: reading it fails, and by then it must be known.
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val file = File(folder.root, "no.mp4").apply { writeText("no film") }
        val handed = mutableListOf<java.io.Closeable>()
        try {
            SystemFilmReaders(app.contentResolver).open(android.net.Uri.fromFile(file).toString()) {
                handed += it
                throw IOException("The drive is going out")
            }
            throw AssertionError("It went on")
        } catch (e: IOException) {
            assertEquals("The drive is going out", e.message)
        }
        assertEquals(1, handed.size)
    }
}
