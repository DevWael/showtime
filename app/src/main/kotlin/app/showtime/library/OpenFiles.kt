package app.showtime.library

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException

/**
 * Every file this package has open, by drive. Android kills an app that still holds a file on a drive being taken
 * out, so [close] shuts them all at once; whoever was reading gets an error and stops.
 */
class OpenFiles {
    private class Entry(val volumeId: String, val videoId: Long?) {
        val files = ArrayList<Closeable>()
    }

    private val open = LinkedHashSet<Entry>()
    private val leaving = HashSet<String>()

    val count: Int get() = synchronized(this) { open.size }

    /**
     * Opens with [make] and remembers the file. Close what you get, not the file itself. [make] hands whatever it opens
     * on the way to `hold` at once, so that it can be shut while the rest still takes its time.
     */
    fun <T : Closeable> open(volumeId: String, videoId: Long?, make: (hold: (Closeable) -> Unit) -> T): Held<T> {
        val entry = Entry(volumeId, videoId)
        synchronized(this) {
            if (volumeId in leaving) throw IOException("The drive is going out")
            open += entry
        }
        fun hold(file: Closeable) {
            val late = synchronized(this) { (entry !in open).also { if (!it) entry.files += file } }
            if (late) {
                file.closeQuietly()
                throw IOException("Shut while it was being opened")
            }
        }
        var done = false
        try {
            return Held(make(::hold).also(::hold)) { take { it === entry } }.also { done = true }
        } finally {
            if (!done) take { it === entry }
        }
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
        // First what was opened first, of all of them: the files themselves. A reader can take its time to end.
        for (i in 0 until (gone.maxOfOrNull { it.files.size } ?: 0)) gone.forEach { it.files.getOrNull(i)?.closeQuietly() }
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

/**
 * Runs [read], which can hang for ever on a broken film or a dying drive, for no longer than [limitMs]. Null when it
 * failed or took too long. After too long it calls [onLate] and shuts the film's file, which usually ends the reading.
 */
internal suspend fun <T : Any> OpenFiles.readInTime(
    scope: CoroutineScope, videoId: Long, limitMs: Long, onLate: () -> Unit = {}, read: () -> T?,
): T? {
    // Not a child of who asks: reading cannot be interrupted, and nobody else may have to wait for it.
    val work = scope.async(Dispatchers.IO) {
        try {
            read()
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
    val answer = withTimeoutOrNull(limitMs) { work.await() }
    if (!work.isCompleted) {
        work.cancel()
        onLate()
        // Shutting can hang as well.
        scope.launch(Dispatchers.IO) { closeVideo(videoId) }
    }
    return answer
}
