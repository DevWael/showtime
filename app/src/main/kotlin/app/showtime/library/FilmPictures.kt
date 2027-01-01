package app.showtime.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
import android.util.LruCache
import androidx.core.graphics.get
import app.showtime.core.data.Thumbnails
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.readInTime
import app.showtime.core.model.Video
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Pictures on disk, the ones not looked at for longest going first when there are too many. */
class PictureFiles(
    private val dir: File,
    private val maxBytes: Long,
    private val pack: (Bitmap, OutputStream) -> Boolean = { picture, out -> picture.compress(Bitmap.CompressFormat.JPEG, 86, out) },
) {
    private var writes = 0

    fun read(key: String, widthPx: Int): Bitmap? {
        val file = File(dir, key)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        if (size.outWidth <= 0) return null
        file.setLastModified(System.currentTimeMillis())
        return BitmapFactory.decodeFile(
            file.path,
            BitmapFactory.Options().apply {
                inSampleSize = 1
                while (size.outWidth / (inSampleSize * 2) >= widthPx) inSampleSize *= 2
                inPreferredConfig = Bitmap.Config.RGB_565.takeIf { widthPx <= 400 } ?: Bitmap.Config.ARGB_8888
            },
        )
    }

    fun write(key: String, picture: Bitmap) {
        var half: File? = null
        val whole = try {
            dir.mkdirs()
            // Under another name first, so half a picture is never read.
            half = File.createTempFile("new", null, dir)
            half.outputStream().use { pack(picture, it) } && half.renameTo(File(dir, key))
        } catch (_: IOException) {
            false
        }
        if (!whole) {
            // The unit is full. The picture is made again next time.
            half?.delete()
            return
        }
        val trim = synchronized(this) { writes++ % 25 == 0 }
        if (trim) trim()
    }

    fun trim() {
        val all = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        var sum = 0L
        for (file in all) {
            sum += file.length()
            if (sum > maxBytes) file.delete()
        }
    }
}

/** A frame with next to nothing on it: a fade from black, or a title card that has not come yet. */
internal fun isBlack(picture: Bitmap): Boolean {
    var light = 0
    for (y in 1..12) for (x in 1..16) {
        val c = picture[picture.width * x / 17, picture.height * y / 13]
        if ((Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10 > 26) light++
    }
    return light < 8
}

/**
 * What gave no picture. Each is left alone for a while, longer every time, and in the end until its drive has been out:
 * a slow drive gets another chance, and is not kept busy for ever.
 */
private class Misses(private val now: () -> Long) {
    private class Miss(val volumeId: String, val times: Int, val until: Long)

    private val all = ConcurrentHashMap<String, Miss>()

    fun add(key: String, volumeId: String) {
        val times = all[key]?.times ?: 0
        all[key] = Miss(volumeId, times + 1, PAUSES_MS.getOrNull(times)?.let { now() + it } ?: NEVER)
    }

    /** How long to leave it alone. 0 when it can be tried, null when it is not tried again. */
    fun left(key: String): Long? {
        val until = all[key]?.until ?: return 0
        return if (until == NEVER) null else (until - now()).coerceAtLeast(0)
    }

    operator fun contains(key: String) = all.containsKey(key)
    fun isPaused(key: String) = left(key) != 0L
    fun remove(key: String) {
        all.remove(key)
    }

    fun forget(volumeId: String) = all.values.removeAll { it.volumeId == volumeId }

    private companion object {
        val PAUSES_MS = listOf(1, 5, 30).map { it * 60_000L }
        const val NEVER = Long.MAX_VALUE
    }
}

/**
 * Posters and frames. A poster is made once per version of a file and kept on disk, so films of a drive that is out
 * still have theirs. At most two are made at a time, never on the main thread.
 *
 * @param stampOf the film's place, size and date: what makes a picture still the right one.
 */
class FilmPictures(
    private val saved: PictureFiles,
    private val files: DriveFiles,
    private val readers: FilmReaders,
    private val scope: CoroutineScope,
    private val stampOf: suspend (Video) -> String?,
    memoryBytes: Int = (Runtime.getRuntime().maxMemory() / 10).coerceAtMost(48L shl 20).toInt(),
    private val idleMs: Long = 4_000,
    private val work: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2),
    /** A film that gives no picture in this time is left alone for a while. */
    private val limitMs: Long = 10_000,
    /** Frames under a dragging finger do not wait behind posters. */
    private val dragging: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    now: () -> Long = SystemClock::elapsedRealtime,
) : Thumbnails {
    private val memory = object : LruCache<String, Bitmap>(memoryBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val making = Array(16) { Mutex() }
    /** Posters that could not be made. */
    private val none = Misses(now)

    /** What is being read, also when nobody waits for it any more. */
    private val reading = ConcurrentHashMap.newKeySet<String>()
    private val atATime = Semaphore(2)

    override suspend fun poster(v: Video, widthPx: Int): Bitmap? = withContext(work) {
        val stamp = stampOf(v) ?: return@withContext null
        val key = name(stamp)
        val step = (widthPx + 127) / 128
        val inMemory = "$key/$step"
        memory[inMemory] ?: making[Math.floorMod(key.hashCode(), making.size)].withLock {
            // Someone else may have made it while we waited.
            memory[inMemory] ?: (saved.read(key, widthPx) ?: make(v, key)?.let { saved.read(key, widthPx) ?: it })
                ?.also { memory.put(inMemory, it) }
        }
    }

    override suspend fun posterAgainIn(v: Video): Long? = withContext(work) {
        val key = stampOf(v)?.let(::name)
        if (key != null && v.available && key in none) none.left(key) else null
    }

    private suspend fun make(v: Video, key: String): Bitmap? {
        if (!v.available || none.isPaused(key)) return null
        if (key in reading) {
            // The last try still hangs. Another one would only hang beside it.
            none.add(key, v.volumeId)
            return null
        }
        val caller = currentCoroutineContext().job
        // Whoever no longer wants it still waits for its end: two at a time means two.
        val picture = atATime.withPermit {
            caller.ensureActive()
            withContext(NonCancellable) { files.readInTime(scope, v.id, limitMs) { noted(key) { bestFrame(v, caller) } } }
        }
        currentCoroutineContext().ensureActive()
        if (picture != null) {
            none.remove(key)
            saved.write(key, picture)
        } else if (!files.isGoing(v.volumeId)) none.add(key, v.volumeId)
        return picture
    }

    private fun <T> noted(key: String, read: () -> T): T {
        reading += key
        try {
            return read()
        } finally {
            reading -= key
        }
    }

    private fun bestFrame(v: Video, caller: Job): Bitmap? =
        files.open(v.volumeId, v.id) { hold -> readers.open(v.uri, hold) }.use { open ->
            val film = open.file
            val length = film.durationMs.takeIf { it > 0 } ?: v.durationMs
            var best: Bitmap? = null
            // A little way in, past the logos. Further when it is black there.
            for (part in listOf(0.1, 0.25, 0.5, 0.0)) {
                caller.ensureActive()
                val frame = film.frame((length * part).toLong(), POSTER_PX) ?: continue
                if (best == null) best = frame
                if (!isBlack(frame)) return@use frame
            }
            best
        }

    // ---- Frames while dragging

    private class Open(val videoId: Long, val volumeId: String, val film: DriveFiles.Held<FilmReader>)

    private val one = Mutex()
    private class Shot(val film: DriveFiles.Held<FilmReader>, val picture: Bitmap?)

    private var open: Open? = null

    /** Films that did not answer in time. */
    private val stuck = Misses(now)
    private var idle: Job? = null

    override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? = withContext(dragging) {
        // Home shows the place reached, also when the drive is out. That one picture is kept.
        val place = if (atMs > 0 && atMs == v.positionMs) stampOf(v)?.let { name("place/$it") } else null
        if (!v.available) return@withContext place?.let { saved.read(it, widthPx) }
        one.withLock {
            currentCoroutineContext().ensureActive()
            val key = "frame/${v.id}"
            if (stuck.isPaused(key)) return@withLock null
            if (key in reading) {
                stuck.add(key, v.volumeId)
                return@withLock null
            }
            idle?.cancel()
            if (open?.videoId != v.id) shut()
            val kept = open?.film
            var late = false
            val shot = withContext(NonCancellable) {
                files.readInTime(scope, v.id, limitMs, onLate = { late = true }) { noted(key) {
                    val film = kept ?: files.open(v.volumeId, v.id) { hold -> readers.open(v.uri, hold) }
                    var fine = false
                    try {
                        Shot(film, film.file.frame(atMs, widthPx)).also { fine = true }
                    } finally {
                        if (!fine) film.close()
                    }
                } }
            }
            if (late) stuck.add(key, v.volumeId) else if (shot != null) stuck.remove(key)
            // Without one the drive is going, or the film is broken. Start afresh next time.
            open = shot?.let { Open(v.id, v.volumeId, it.film) }
            val picture = shot?.picture
            closeWhenIdle()
            picture
        }?.also { if (place != null) saved.write(place, it) }
    }

    private fun closeWhenIdle() {
        idle = scope.launch(dragging) {
            delay(idleMs)
            one.withLock { shut() }
        }
    }

    private fun shut() {
        open?.film?.close()
        open = null
    }

    /** The drive is going; its files are shut already. */
    fun forget(volumeId: String) {
        none.forget(volumeId)
        stuck.forget(volumeId)
        scope.launch(dragging) { one.withLock { if (open?.volumeId == volumeId) shut() } }
    }

    private fun name(stamp: String) = MessageDigest.getInstance("SHA-1").digest(stamp.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        /** As wide as the picture at Home. Smaller ones are made from it. */
        const val POSTER_PX = 1_072
    }
}
