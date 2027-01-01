package app.showtime.library

import java.io.Closeable
import java.io.IOException

/**
 * Every file this package has open, by drive. Android kills an app that still holds a file on a drive being taken
 * out, so [close] shuts them all at once; whoever was reading gets an error and stops.
 */
class OpenFiles {
    private class Entry(val volumeId: String, val videoId: Long?, val file: Closeable)

    private val open = LinkedHashSet<Entry>()
    private val leaving = HashSet<String>()

    val count: Int get() = synchronized(this) { open.size }

    /** Opens with [make] and remembers the file. Close what you get, not the file itself. */
    fun <T : Closeable> open(volumeId: String, videoId: Long?, make: () -> T): Held<T> {
        if (isLeaving(volumeId)) throw IOException("The drive is going out")
        val file = make()
        val entry = Entry(volumeId, videoId, file)
        // It may have left while the file was being opened.
        val late = synchronized(this) { (volumeId in leaving).also { if (!it) open += entry } }
        if (late) {
            file.closeQuietly()
            throw IOException("The drive is going out")
        }
        return Held(file) { take { it === entry } }
    }

    /** Shuts everything on this drive, and lets nothing open there until [back]. */
    fun close(volumeId: String) {
        synchronized(this) { leaving += volumeId }
        take { it.volumeId == volumeId }
    }

    fun back(volumeId: String) = synchronized(this) { leaving -= volumeId }

    /** Before a film is deleted. */
    fun closeVideo(videoId: Long) = take { it.videoId == videoId }

    internal fun isLeaving(volumeId: String) = synchronized(this) { volumeId in leaving }

    private fun take(which: (Entry) -> Boolean) {
        val gone = synchronized(this) { open.filter(which).also { open -= it.toSet() } }
        gone.forEach { it.file.closeQuietly() }
    }

    class Held<T>(val file: T, private val onClose: () -> Unit) : Closeable {
        override fun close() = onClose()
    }
}

internal fun Closeable.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // Gone already.
    } catch (_: RuntimeException) {
        // A media reader that was never fully opened.
    }
}
