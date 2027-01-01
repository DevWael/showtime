package app.showtime.player.vlc

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.media3.common.Format
import androidx.test.core.app.ApplicationProvider
import app.showtime.player.TestMedia
import app.showtime.player.TestMedia.Spoken
import app.showtime.player.film.OpenFiles
import app.showtime.player.subtitles.CueStore
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Media3 reading the lines of a film it has no decoder for. The film and the reader are real. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [29, 36])
class FilmLinesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val files = OpenFiles(context)
    private val lines = Media3Lines(context, files)
    private fun film(data: ByteArray) = Uri.fromFile(File.createTempFile("film", ".mkv").apply { writeBytes(data); deleteOnExit() })

    private val dts = film(
        TestMedia.mkv(
            120_000,
            audioCodec = "A_DTS",
            subtitles = mapOf(
                "eng" to listOf(Spoken(1_000, 2_000, "First"), Spoken(15_000, 2_000, "Second"), Spoken(90_000, 2_000, "Late")),
                "por" to listOf(Spoken(1_000, 2_000, "Primeira")),
            ),
        ),
    )

    /** The name by which the store knows the track. */
    private val english = Format.Builder().setId("3").build()

    private fun CueStore.says(ms: Long) = at(ms * 1_000).map { it.text.toString() }

    private suspend fun until(done: () -> Boolean) = withTimeout(10_000) { while (!done()) delay(10) }

    /** The reader looks at its errors again and again, by Android's clock, which stands still here unless it is moved. */
    private fun tracks(uri: Uri): SeenTracks = runBlocking {
        val seen = async(Dispatchers.Default) { lines.tracks(uri) }
        until {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            seen.isCompleted
        }
        // Media3 closes the film a moment later, in a thread of its own.
        until { files.count == 0 }
        seen.await()
    }

    @Test
    fun `finds the tracks of a film with DTS`() {
        val seen = tracks(dts)
        assertEquals(listOf("en"), seen.sounds.map { it.language })
        assertEquals(listOf("en", "pt"), seen.subtitles.map { it.language })
    }

    @Test
    fun `a file Media3 cannot read has none`() {
        assertEquals(SeenTracks(), tracks(film(ByteArray(5_000) { 7 })))
        assertEquals(SeenTracks(), tracks(Uri.parse("file:///nowhere/film.wmv")))
    }

    @Test
    fun `reads the lines around the place, also after a jump and back`() = runBlocking {
        val store = CueStore().apply { follow(english) }
        var place = 0L
        val work = CoroutineScope(Dispatchers.Default).launch { lines.follow(dts, 0, english, store) { place } }
        until { store.says(15_500) == listOf("Second") }
        assertEquals(listOf("First"), store.says(1_500))
        assertTrue("not yet wanted", store.says(90_500).isEmpty())
        place = 88_000
        until { store.says(90_500) == listOf("Late") }
        place = 500
        until { store.says(1_500) == listOf("First") }
        work.cancelAndJoin()
        assertEquals("the film is closed", 0, files.count)
    }

    @Test
    fun `the second track is the second`() = runBlocking {
        val store = CueStore().apply { follow(english) }
        val work = CoroutineScope(Dispatchers.Default).launch { lines.follow(dts, 1, english, store) { 0 } }
        until { store.says(1_500) == listOf("Primeira") }
        work.cancelAndJoin()
    }

    @Test
    fun `a reader that trips over the film ends nothing but itself`() = runBlocking {
        var trips = true
        val usual = androidx.media3.datasource.DefaultDataSource.Factory(context)
        val tripping = OpenFiles(context) {
            val source = usual.createDataSource()
            object : androidx.media3.datasource.DataSource by source {
                override fun read(buffer: ByteArray, offset: Int, length: Int) =
                    if (trips) throw IllegalStateException("odd file") else source.read(buffer, offset, length)

                override fun getResponseHeaders() = source.responseHeaders
            }
        }
        val reader = Media3Lines(context, tripping)
        val store = CueStore().apply { follow(english) }
        withTimeout(10_000) { reader.follow(dts, 0, english, store) { 0 } }
        assertEquals(0, tripping.count)
        trips = false
        val work = CoroutineScope(Dispatchers.Default).launch { reader.follow(dts, 0, english, store) { 0 } }
        until { store.says(1_500) == listOf("First") }
        work.cancelAndJoin()
        assertTrue("and being cancelled still counts as that", work.isCancelled)
    }

    // ---- The files VLC holds

    private fun held(out: () -> Boolean = { false }) = HeldFiles { uri ->
        if (out()) throw java.io.FileNotFoundException() else ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    @Test
    fun `a file is closed once and cannot be opened after`() {
        val files = held()
        val a = files.hold(dts)
        val b = files.hold(dts)
        val open = a.open()
        assertEquals(2, files.count)
        a.close()
        a.close()
        assertEquals("the other one still counts", 1, files.count)
        assertFalse(open.fileDescriptor.valid())
        b.close()
        try {
            b.open()
            throw AssertionError("It opened")
        } catch (_: java.io.IOException) {
        }
        assertTrue(files.awaitClosed(0))
    }

    @Test
    fun `tells whether the drive still gives the file`() {
        var out = false
        val files = held { out }
        assertTrue(files.canRead(dts, 0.0))
        assertTrue(files.canRead(dts, 1.0))
        assertFalse("an empty file gives nothing", files.canRead(film(ByteArray(0)), 0.5))
        out = true
        assertFalse(files.canRead(dts, 0.5))
        assertEquals(0, files.count)
    }
}
