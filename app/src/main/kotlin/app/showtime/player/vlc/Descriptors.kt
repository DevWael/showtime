package app.showtime.player.vlc

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.O_WRONLY
import android.util.Log
import java.io.File
import java.io.FileDescriptor
import java.io.IOException

/** A file and the copies somebody makes of its descriptor without telling. */
interface Copies {
    /** Finds them while there is time. When the drive goes there is none. Slow. */
    fun look()

    /**
     * Turns the file and every copy into a file that is not on the drive, in place: the numbers stay taken, so whoever
     * closes them later closes the right thing. Reading from it fails.
     */
    fun cover()

    /** The file itself is not closed. */
    fun forget()
}

/** Asks the drive nothing, which may hang by now. Not for more than one thread at a time, except for [look]. */
class RealCopies(private val file: ParcelFileDescriptor) : Copies {
    private val own = file.fd
    private val path = pathOf(own)
    private val nothing: FileDescriptor? = quietly { Os.open("/dev/null", O_WRONLY, 0) }

    @Volatile private var known = emptyList<Int>()

    override fun look() {
        known = copiesOf(own)
        // Once for practice: on a slow unit the first time of anything takes long, and the one that counts has no time.
        quietly { ParcelFileDescriptor.dup(file.fileDescriptor).use { shut(it.fd) } }
    }

    private fun shut(number: Int) {
        val nothing = nothing ?: return
        if (pathOf(number) == path) quietly { Os.dup2(nothing, number) }
    }

    override fun cover() {
        // Ours first: a copy made from now on is one of nothing.
        val spare = if (known.isEmpty()) quietly { ParcelFileDescriptor.dup(file.fileDescriptor) } else null
        shut(own)
        try {
            (if (spare != null) copiesOf(spare.fd) else known).forEach(::shut)
        } finally {
            quietly { spare?.close() }
        }
    }

    override fun forget() {
        nothing?.let { quietly { Os.close(it) } }
    }

    private fun copiesOf(number: Int): List<Int> = File(OPEN).list().orEmpty().mapNotNull { it.toIntOrNull() }
        .filter { it != number && it != own && pathOf(it) == path && isCopy(number, it) }

    private companion object {
        const val OPEN = "/proc/self/fd"
        const val TRIES = 20

        fun pathOf(number: Int): String? = try {
            Os.readlink("$OPEN/$number")
        } catch (_: ErrnoException) {
            null // Closed meanwhile.
        }

        /**
         * Copies always stand at the same place in the film. A file somebody else opened on it, such as who reads its
         * subtitles, does not: that one is shut by its owner when the drive goes, and its number can be another file's at once.
         */
        fun isCopy(of: Int, other: Int): Boolean {
            repeat(TRIES) {
                val before = placeOf(of)
                val there = placeOf(other)
                // While VLC reads, both move on together.
                if (before == placeOf(of)) return there == before
            }
            return true
        }

        fun placeOf(number: Int): String? = try {
            File("/proc/self/fdinfo/$number").useLines { lines -> lines.firstOrNull { it.startsWith("pos:") } }
        } catch (_: IOException) {
            null
        }

        fun <T> quietly(what: () -> T): T? = try {
            what()
        } catch (e: ErrnoException) {
            Log.w("Showtime", "A film's file could not be shut", e)
            null
        } catch (e: IOException) {
            Log.w("Showtime", "A film's file could not be shut", e)
            null
        } catch (e: RuntimeException) {
            // Closed meanwhile. Nothing here is worth ending the app for.
            Log.w("Showtime", "A film's file could not be shut", e)
            null
        }
    }
}
