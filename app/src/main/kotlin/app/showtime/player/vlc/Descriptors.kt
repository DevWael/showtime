package app.showtime.player.vlc

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants.O_WRONLY
import android.util.Log
import java.io.File
import java.io.IOException

private const val OPEN = "/proc/self/fd"

/**
 * Turns [file] and every copy of it into a file that is not on the drive, in place: the numbers stay taken, so whoever
 * closes them later closes the right thing. Reading from it fails.
 *
 * It asks the drive nothing, which may hang by now.
 */
internal fun coverWithCopies(file: ParcelFileDescriptor) {
    try {
        val own = file.fd
        val path = Os.readlink("$OPEN/$own")
        val nothing = Os.open("/dev/null", O_WRONLY, 0)
        // To compare with. It goes the same way in the end.
        val spare = ParcelFileDescriptor.dup(file.fileDescriptor)
        try {
            // Ours first: a copy made from now on is one of nothing.
            Os.dup2(nothing, own)
            File(OPEN).list().orEmpty().mapNotNull { it.toIntOrNull() }
                .filter { it != spare.fd && pathOf(it) == path && isCopy(spare.fd, it) }
                .forEach { Os.dup2(nothing, it) }
        } finally {
            spare.close()
            Os.close(nothing)
        }
    } catch (e: ErrnoException) {
        Log.w("Showtime", "A film's file could not be shut", e)
    } catch (e: IOException) {
        Log.w("Showtime", "A film's file could not be shut", e)
    }
}

private fun pathOf(number: Int): String? = try {
    Os.readlink("$OPEN/$number")
} catch (_: ErrnoException) {
    null // Closed meanwhile.
}

/**
 * Copies always stand at the same place in the film. A file somebody else opened on it, such as who reads its subtitles,
 * does not: that one is shut by its owner at this very moment, and its number can be another file's at once.
 */
private fun isCopy(of: Int, other: Int): Boolean {
    repeat(TRIES) {
        val before = placeOf(of)
        val there = placeOf(other)
        // While VLC reads, both move on together.
        if (before == placeOf(of)) return there == before
    }
    return true
}

private fun placeOf(number: Int): String? = try {
    File("/proc/self/fdinfo/$number").useLines { lines -> lines.firstOrNull { it.startsWith("pos:") } }
} catch (_: IOException) {
    null
}

private const val TRIES = 20
