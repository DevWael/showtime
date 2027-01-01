@file:OptIn(UnstableApi::class)

package app.showtime.player.film

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import app.showtime.core.device.DriveFiles
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Opens films and what lies beside them, and knows which are still open: the player closes a file a moment after it was
 * told to, and until then a drive cannot be taken out.
 */
class OpenFiles(
    context: Context,
    /** Shuts all of it at once when a drive goes. */
    val onDrives: DriveFiles = DriveFiles(),
    private val usual: DataSource.Factory = DriveSource.Factory(context, onDrives),
) : DataSource.Factory {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var open = 0
    private val sources = HashSet<Counted>()

    val count get() = lock.withLock { open }

    override fun createDataSource(): DataSource = Counted(usual.createDataSource())

    /** The first bytes of a film, or null when it cannot be read. */
    suspend fun head(uri: String, most: Int): ByteArray? = withContext(Dispatchers.IO) {
        val source = createDataSource()
        try {
            source.open(DataSpec(Uri.parse(uri)))
            val head = ByteArray(most)
            var got = 0
            while (got < most) {
                val n = source.read(head, got, most - got)
                if (n < 0) break
                got += n
            }
            head.copyOf(got)
        } catch (_: IOException) {
            null
        } finally {
            source.close()
        }
    }

    /** For a file that is read without a [DataSource]. Open it through [onDrives]. */
    fun <T> counting(read: () -> T): T {
        count(1)
        try {
            return read()
        } finally {
            count(-1)
        }
    }

    /** Whoever reads one of the films that are open now gets no more of it, and so closes it at once. */
    fun cutOff() = lock.withLock { sources.forEach { it.cut = true } }

    /** True when everything is closed. Waits for it no longer than [ms]. */
    fun awaitClosed(ms: Long): Boolean = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(ms)
        while (open > 0 && left > 0) left = changed.awaitNanos(left)
        open == 0
    }

    private fun count(by: Int) = lock.withLock {
        open += by
        changed.signalAll()
    }

    private inner class Counted(private val source: DataSource) : DataSource {
        private var counted = false

        @Volatile var cut = false

        override fun open(dataSpec: DataSpec): Long {
            stopWhenCut()
            if (!counted) {
                counted = true
                lock.withLock { sources += this }
                count(1)
            }
            try {
                return source.open(dataSpec)
            } catch (e: SecurityException) {
                // Nobody who reads films expects anything but an IOException, and an app that crashes helps nobody.
                throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NO_PERMISSION)
            } catch (e: IllegalArgumentException) {
                // What Android's index says of a drive it does not know, or not yet.
                throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
            }
        }

        private fun stopWhenCut() {
            if (cut) throw InterruptedIOException()
        }

        override fun close() {
            try {
                source.close()
            } finally {
                if (counted) {
                    counted = false
                    lock.withLock { sources -= this }
                    count(-1)
                }
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            stopWhenCut()
            return source.read(buffer, offset, length)
        }

        override fun getUri(): Uri? = source.uri
        override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders
        override fun addTransferListener(transferListener: TransferListener) = source.addTransferListener(transferListener)
    }
}
