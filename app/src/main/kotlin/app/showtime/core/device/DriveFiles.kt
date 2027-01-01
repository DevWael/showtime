package app.showtime.core.device

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** No drive is on its way out. */
val NothingGoing: StateFlow<Set<String>> = MutableStateFlow(emptySet())

/**
 * Every file the app has open on a drive, by drive. Android kills an app that still holds a file on a drive that is
 * taken out, a few tenths of a second after it says so. So whoever opens one does it through here, and [cut] shuts them
 * all at once; whoever was reading gets an error and stops.
 *
 * Any thread may call any of this.
 */
class DriveFiles(private val clockNs: () -> Long = System::nanoTime) {
    /** [volumeId] is null when nobody can tell. */
    private class Entry(val volumeId: String?, val videoId: Long?) {
        /** The files themselves, which shut in no time, and then what reads them, which can take its time to end. */
        val files = ArrayList<Closeable>()
        var reader: Closeable? = null
    }

    private val open = LinkedHashSet<Entry>()

    /** The drives on their way out or out, and when the first sign of it came. */
    private val leaving = HashMap<String, Long>()
    private val state = MutableStateFlow<Set<String>>(emptySet())

    /** Drives that are going or gone, from the first sign until they are [back]. Nothing opens there. */
    val going: StateFlow<Set<String>> = state

    val count: Int get() = synchronized(this) { open.size }

    /**
     * Opens with [make] and remembers the file. Close what you get, not the file itself. [make] hands whatever it opens
     * on the way to `hold` at once, so that it can be shut while the rest still takes its time. What was held is closed
     * here and nowhere else: of two threads that close one file, the second can hit another file with the same number.
     *
     * A reader that makes a copy of the file's descriptor, as VLC does, keeps the drive busy with that copy. It has to
     * hand over something that shuts the copy as well.
     *
     * With [volumeId] null the file is shut when any drive goes: an error is better than being killed.
     */
    fun <T : Closeable> open(volumeId: String?, videoId: Long? = null, make: (hold: (Closeable) -> Unit) -> T): Held<T> {
        val entry = Entry(volumeId, videoId)
        synchronized(this) {
            if (isShut(volumeId)) throw IOException("The drive is going out")
            open += entry
        }
        fun keep(file: Closeable, add: (Closeable) -> Unit) {
            val late = synchronized(this) { (entry !in open).also { if (!it) add(file) } }
            if (late) {
                file.closeQuietly()
                throw IOException("Shut while it was being opened")
            }
        }
        var done = false
        try {
            val made = make { file -> keep(file) { entry.files += it } }
            keep(made) { entry.reader = it }
            return Held(made, { synchronized(this) { entry !in open } }) { closeHere { it === entry } }.also { done = true }
        } finally {
            if (!done) closeHere { it === entry }
        }
    }

    /** True while nothing may be opened there. */
    fun isGoing(volumeId: String?): Boolean = synchronized(this) { isShut(volumeId) }

    private fun isShut(volumeId: String?) =
        if (volumeId != null) volumeId in leaving else leaving.values.any { clockNs() - it < UNSURE_NS }

    /**
     * From now on nothing opens on these drives, until [back]. It only notes this down, so it may be called under a lock;
     * [cut] has to follow. True when it was not known before.
     */
    fun mark(volumeIds: Set<String>): Boolean = synchronized(this) {
        val new = volumeIds - leaving.keys
        new.forEach { leaving[it] = clockNs() }
        state.value = leaving.keys.toSet()
        new.isNotEmpty()
    }

    /**
     * Shuts everything on these drives, all of it at the same moment: one file that hangs holds up no other. Waits for
     * the files no longer than [mostMs], and for what reads them not at all.
     *
     * @param sinceNs when the sign came, on the clock of [System.nanoTime].
     */
    fun cut(volumeIds: Set<String>, sinceNs: Long = clockNs(), mostMs: Long = WAIT_MS) {
        val new = mark(volumeIds)
        val gone = take { it.volumeId == null || it.volumeId in volumeIds }
        // A reader without a file of its own is the file. One that is still being opened has neither, and ends by itself.
        val files = gone.sumOf { it.files.size.coerceAtLeast(if (it.reader != null) 1 else 0) }
        val left = CountDownLatch(files)
        val shut = AtomicInteger()
        for (entry in gone) {
            val first = entry.files.ifEmpty { listOfNotNull(entry.reader) }
            val reader = entry.reader.takeIf { entry.files.isNotEmpty() }
            val open = AtomicInteger(first.size)
            for (file in first) closers.execute {
                file.closeQuietly()
                if (shut.incrementAndGet() == files) say(files, sinceNs)
                left.countDown()
                if (open.decrementAndGet() == 0) reader?.closeQuietly()
            }
        }
        if (!left.await(mostMs, TimeUnit.MILLISECONDS)) Log.w(TAG, "${left.count} of $files open files take longer than $mostMs ms to shut")
        if (files == 0 && new) say(0, sinceNs)
    }

    private fun say(files: Int, sinceNs: Long) {
        Log.i(TAG, "A drive is going: $files open files shut, ${(clockNs() - sinceNs) / 1_000_000} ms after the sign")
    }

    /** The drive is in again, or stayed after all. */
    fun back(volumeId: String) = synchronized(this) {
        leaving -= volumeId
        state.value = leaving.keys.toSet()
    }

    /** Before a film is deleted. */
    fun closeVideo(videoId: Long) = closeHere { it.videoId == videoId }

    private fun closeHere(which: (Entry) -> Boolean) {
        val gone = take(which)
        gone.forEach { entry -> entry.files.forEach { it.closeQuietly() } }
        gone.forEach { it.reader?.closeQuietly() }
    }

    /** Whoever takes an entry is the only one to close it. */
    private fun take(which: (Entry) -> Boolean) = synchronized(this) { open.filter(which).also { open -= it.toSet() } }

    /** [isShut]: closed, by its owner or because its drive goes. */
    class Held<T>(val file: T, private val shut: () -> Boolean, private val onClose: () -> Unit) : Closeable {
        val isShut: Boolean get() = shut()
        override fun close() = onClose()

        /** What was read from a file that was shut meanwhile is worth nothing: it can look like the end of it. */
        fun <R> whole(read: (T) -> R): R = use { read(file).also { if (isShut) throw IOException("The drive is going out") } }
    }

    private companion object {
        const val TAG = "DriveFiles"
        const val WAIT_MS = 200L

        /** So long files that may be anywhere stay shut. By then the drive is out. */
        const val UNSURE_NS = 8_000_000_000L

        private val number = AtomicInteger()
        /** Two always stand ready, and have shut something before: on a slow unit that first time alone costs too long. */
        private val closers = ThreadPoolExecutor(2, Int.MAX_VALUE, 10, TimeUnit.SECONDS, SynchronousQueue()) { run ->
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
                run.run()
            }, "drive-files-${number.incrementAndGet()}").apply { isDaemon = true }
        }.apply { repeat(corePoolSize) { execute { Closeable {}.closeQuietly() } } }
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

/** Opens the file behind an address. Read it through its `fileDescriptor`, never with a stream that closes the file too. */
fun DriveFiles.openUri(resolver: ContentResolver, uri: Uri, volumeId: String? = volumeOf(uri)): DriveFiles.Held<ParcelFileDescriptor> =
    open(volumeId) { resolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException("Nothing at $uri") }

/** What is in a folder, or nothing when it cannot be read. Listing it holds the drive too. */
fun DriveFiles.filesIn(folder: File): List<File> = try {
    open(volumeOf(Uri.fromFile(folder))) { Files.newDirectoryStream(folder.toPath()) }.whole { all -> all.map { it.toFile() } }
} catch (_: IOException) {
    emptyList()
} catch (_: DirectoryIteratorException) {
    emptyList()
} catch (_: SecurityException) {
    emptyList()
}

private const val DRIVES_AUTHORITY = "com.android.externalstorage.documents"
private const val OWN = MediaStore.VOLUME_EXTERNAL_PRIMARY

/** "1234-ABCD" and the longer ones. Some units call the folder of a drive "usbotg", and that is not its id. */
private val driveId = Regex("[0-9A-Fa-f]{4,}(-[0-9A-Fa-f]{4,})*")

/** Which drive a file is on, named as in the library. Null when its address does not say. */
fun volumeOf(uri: Uri): String? = when {
    uri.scheme == null || uri.scheme == ContentResolver.SCHEME_FILE -> volumeOfPath(uri.path.orEmpty())
    uri.scheme != ContentResolver.SCHEME_CONTENT -> null
    uri.authority == MediaStore.AUTHORITY -> when (val name = uri.pathSegments.firstOrNull()?.lowercase(Locale.US)) {
        MediaStore.VOLUME_EXTERNAL, MediaStore.VOLUME_INTERNAL -> OWN
        else -> name
    }
    uri.authority == DRIVES_AUTHORITY -> {
        val parts = uri.pathSegments
        // A file in an opened folder carries the folder first and then itself.
        val id = when {
            parts.getOrNull(2) == "document" -> parts.getOrNull(3)
            parts.firstOrNull() in listOf("document", "tree") -> parts.getOrNull(1)
            else -> null
        }
        when (val root = id?.substringBefore(':', "")) {
            null, "" -> null
            "primary", "home" -> OWN
            else -> root.lowercase(Locale.US)
        }
    }
    else -> null
}

private fun volumeOfPath(path: String): String? {
    val parts = path.split('/').filter { it.isNotEmpty() }
    val place = when {
        parts.firstOrNull() == "sdcard" || parts.take(2) == listOf("data", "media") -> return OWN
        parts.firstOrNull() == "storage" -> parts.getOrNull(1)
        parts.take(2) == listOf("mnt", "media_rw") -> parts.getOrNull(2)
        else -> null
    } ?: return null
    return when {
        place == "emulated" || place == "self" -> OWN
        driveId.matches(place) -> place.lowercase(Locale.US)
        else -> null
    }
}

/**
 * Runs [read], which can hang for ever on a broken film or a dying drive, for no longer than [limitMs]. Null when it
 * failed or took too long. After too long it calls [onLate] and shuts the film's file, which usually ends the reading.
 */
internal suspend fun <T : Any> DriveFiles.readInTime(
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
