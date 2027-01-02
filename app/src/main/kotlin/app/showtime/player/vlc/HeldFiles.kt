package app.showtime.player.vlc

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.volumeOf
import java.io.Closeable
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The files VLC has open, like [app.showtime.player.film.OpenFiles] for Media3. VLC reads from a file the app opened for
 * it, so the app needs no path and knows when its drive can go.
 */
class HeldFiles(
    /** Shuts them at once when their drive goes. */
    private val onDrives: DriveFiles = DriveFiles(),
    private val copiesOf: (ParcelFileDescriptor) -> Copies = ::RealCopies,
    private val opener: (Uri) -> ParcelFileDescriptor,
) {
    constructor(context: Context, onDrives: DriveFiles) : this(
        onDrives, opener = { uri -> context.contentResolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException("$uri") },
    )

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    /** In the order in which they were asked for. */
    private val held = ArrayList<HeldFile>()

    val count get() = lock.withLock { held.size }

    /** Counts from now on, also before it is really open: until it is closed a drive cannot go. */
    fun hold(uri: Uri): HeldFile = HeldFile(uri).also { lock.withLock { held += it } }

    /** True when everything that is on its way out is closed. Waits for it no longer than [ms]. */
    fun awaitClosed(ms: Long): Boolean = await(ms, { true }) { held.none { it.leaving } }

    /**
     * True when VLC has closed every film from before this one. Until then it may have the only decoder of the unit, and
     * the next film would do without. Waits no longer than [ms], and only while it is [wanted].
     */
    fun awaitEarlier(file: HeldFile, ms: Long, wanted: () -> Boolean): Boolean =
        await(ms, wanted) { held.takeWhile { it !== file }.none { it.leaving } }

    private fun await(ms: Long, wanted: () -> Boolean, done: () -> Boolean): Boolean = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(ms)
        while (!done() && left > 0 && wanted()) {
            val part = minOf(left, TimeUnit.MILLISECONDS.toNanos(LOOK_AGAIN_MS))
            left -= part - changed.awaitNanos(part)
        }
        done()
    }

    /** Whether the drive still gives this file, tried at [part] of its length. Waits for the drive. */
    fun canRead(uri: Uri, part: Double): Boolean {
        val file = hold(uri).apply { leave() }
        return try {
            val open = file.open()
            // Also further on: what VLC read a moment ago Android still knows by heart, with the drive gone.
            listOf(part, part + FURTHER).all {
                val at = ((open.statSize - TASTE) * it.coerceIn(0.0, 1.0)).toLong().coerceAtLeast(0)
                Os.pread(open.fileDescriptor, ByteArray(TASTE), 0, TASTE, at) > 0
            }
        } catch (_: IOException) {
            false
        } catch (_: ErrnoException) {
            false
        } catch (_: SecurityException) {
            false
        } finally {
            file.close()
        }
    }

    /**
     * What VLC reads from. VLC makes a copy of the descriptor, in its own time, and keeps it until it has stopped. So when
     * the drive goes, both are turned into a file that is not on it, and ours is closed only after VLC is done: until then
     * its number must not become another file, which VLC would then copy.
     */
    private inner class Shared(val file: ParcelFileDescriptor) : Closeable {
        val copies = copiesOf(file)
        private var over = false
        @Volatile var cut = false
            private set

        /** The drive goes. */
        @Synchronized
        override fun close() {
            if (over || cut) return
            cut = true
            copies.cover()
        }

        @Synchronized
        fun finish() {
            if (over) return
            over = true
            copies.forget()
            file.close()
        }
    }

    /** For [DriveFiles]: VLC stops in its own time, as the player has it do. */
    private class Reader : Closeable {
        override fun close() = Unit
    }

    /** One file. [close] may be called more than once; only the first counts. */
    inner class HeldFile internal constructor(private val uri: Uri) {
        private var file: Shared? = null
        private var entry: Closeable? = null
        private var closed = false

        /** Nobody wants it any more. It is closed as soon as VLC has let go of it. */
        internal var leaving = false
            private set

        /** Its drive went, or is going. To VLC that looks like the end of the film. */
        val isCut: Boolean get() = synchronized(this) { file }?.cut == true

        /** VLC has made its copy by now. Finds it, so that it can be shut in no time. Slow. */
        fun lookForCopies() {
            synchronized(this) { file }?.copies?.look()
        }

        fun leave() = lock.withLock { leaving = true }

        /** Every failure is an [IOException], except when Android does not allow it. */
        fun open(): ParcelFileDescriptor {
            var new: Shared? = null
            try {
                val held = onDrives.open(volumeOf(uri)) { hold ->
                    hold(Shared(opener(uri)).also { new = it })
                    Reader()
                }
                synchronized(this) {
                    if (!closed) {
                        file = new
                        entry = held
                        return new!!.file
                    }
                }
                new?.finish()
                held.close()
            } catch (e: SecurityException) {
                throw e
            } catch (e: IOException) {
                new?.finish()
                throw e
            } catch (e: IllegalArgumentException) {
                // "Volume not found", for a drive that is gone. As in OpenFiles.
                throw FileNotFoundException(e.message).apply { initCause(e) }
            } catch (e: RuntimeException) {
                throw IOException(e)
            }
            throw IOException("Closed already")
        }

        fun close() {
            val old = synchronized(this) {
                if (closed) return
                closed = true
                file
            }
            try {
                old?.finish()
                entry?.close()
            } catch (_: IOException) {
                // The drive is out. The file is gone with it.
            } finally {
                lock.withLock {
                    held -= this
                    changed.signalAll()
                }
            }
        }
    }

    private companion object {
        const val TASTE = 4096
        const val FURTHER = 0.02
        const val LOOK_AGAIN_MS = 50L
    }
}
