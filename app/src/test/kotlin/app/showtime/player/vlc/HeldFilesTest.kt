package app.showtime.player.vlc

import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [29, 36])
class HeldFilesTest {
    private val film = File.createTempFile("film", ".wmv").apply { writeBytes(ByteArray(100)); deleteOnExit() }
    private val files = HeldFiles { ParcelFileDescriptor.open(film, ParcelFileDescriptor.MODE_READ_ONLY) }

    @Test
    fun `a film that closes while its copies are looked for does no harm`() {
        val held = files.hold(Uri.fromFile(film))
        val open = held.open()
        held.close()
        held.lookForCopies()
        assertFalse(open.fileDescriptor.valid())
        assertEquals(0, files.count)
    }

    /** There are no copies here, and Robolectric's files have no numbers. Whatever goes wrong, the film plays on. */
    @Test
    fun `looking for copies never fails`() {
        val held = files.hold(Uri.fromFile(film))
        val open = held.open()
        held.lookForCopies()
        assertTrue(open.fileDescriptor.valid())
        held.close()
        assertFalse(open.fileDescriptor.valid())
    }

    @Test
    fun `nothing is looked for before it is open`() {
        files.hold(Uri.fromFile(film)).apply { lookForCopies(); close() }
        assertEquals(0, files.count)
    }
}
