@file:OptIn(UnstableApi::class)

package app.showtime.player.film

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Opens films, and knows which are still open: the player closes a file a moment after it was told to, and until then a
 * drive cannot be taken out.
 */
class OpenFiles(context: Context, private val usual: DataSource.Factory = DefaultDataSource.Factory(context)) : DataSource.Factory {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var open = 0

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

        override fun open(dataSpec: DataSpec): Long {
            if (!counted) {
                counted = true
                count(1)
            }
            return source.open(dataSpec)
        }

        override fun close() {
            try {
                source.close()
            } finally {
                if (counted) {
                    counted = false
                    count(-1)
                }
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = source.read(buffer, offset, length)
        override fun getUri(): Uri? = source.uri
        override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders
        override fun addTransferListener(transferListener: TransferListener) = source.addTransferListener(transferListener)
    }
}
