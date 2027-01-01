package app.showtime.player.vlc

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The files VLC has open, like [app.showtime.player.film.OpenFiles] for Media3. VLC reads from a file the app opened for
 * it, so the app needs no path and knows when its drive can go.
 */
class HeldFiles(private val opener: (Uri) -> ParcelFileDescriptor) {
    constructor(context: Context) : this(
        { uri -> context.contentResolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException("$uri") },
    )

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var held = 0

    val count get() = lock.withLock { held }

    /** Counts from now on, also before it is really open: until it is closed a drive cannot go. */
    fun hold(uri: Uri): HeldFile {
        count(1)
        return HeldFile { opener(uri) }
    }

    /** True when everything is closed. Waits for it no longer than [ms]. */
    fun awaitClosed(ms: Long): Boolean = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(ms)
        while (held > 0 && left > 0) left = changed.awaitNanos(left)
        held == 0
    }

    /** Whether the drive still gives this file, tried at [part] of its length. Waits for the drive. */
    fun canRead(uri: Uri, part: Double): Boolean = taste(uri, TASTE) { size -> ((size - TASTE) * part.coerceIn(0.0, 1.0)).toLong() } != null

    /** The first [most] bytes, or null when it cannot be read. */
    fun start(uri: Uri, most: Int): ByteArray? = taste(uri, most) { 0 }

    private fun taste(uri: Uri, most: Int, at: (size: Long) -> Long): ByteArray? {
        val file = hold(uri)
        return try {
            val open = file.open()
            val bytes = ByteArray(most)
            val got = Os.pread(open.fileDescriptor, bytes, 0, most, at(open.statSize).coerceAtLeast(0))
            if (got > 0) bytes.copyOf(got) else null
        } catch (_: IOException) {
            null
        } catch (_: ErrnoException) {
            null
        } catch (_: SecurityException) {
            null
        } finally {
            file.close()
        }
    }

    private fun count(by: Int) = lock.withLock {
        held += by
        changed.signalAll()
    }

    /** One file. [close] may be called more than once; only the first counts. */
    inner class HeldFile internal constructor(private val opens: () -> ParcelFileDescriptor) {
        private var file: ParcelFileDescriptor? = null
        private var closed = false

        fun open(): ParcelFileDescriptor {
            val new = opens()
            synchronized(this) {
                if (!closed) {
                    file = new
                    return new
                }
            }
            new.close()
            throw IOException("Closed already")
        }

        fun close() {
            val old = synchronized(this) {
                if (closed) return
                closed = true
                file
            }
            try {
                old?.close()
            } catch (_: IOException) {
                // The drive is out. The file is gone with it.
            } finally {
                count(-1)
            }
        }
    }

    private companion object {
        const val TASTE = 4096
    }
}
