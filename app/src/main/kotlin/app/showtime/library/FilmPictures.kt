package app.showtime.library

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.LruCache
import androidx.core.graphics.get
import app.showtime.core.data.Thumbnails
import app.showtime.core.model.Video
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Pictures on disk, the ones not looked at for longest going first when there are too many. */
class PictureFiles(private val dir: File, private val maxBytes: Long) {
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
        try {
            dir.mkdirs()
            // Under another name first, so half a picture is never read.
            val half = File.createTempFile("new", null, dir)
            half.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 86, it) }
            if (!half.renameTo(File(dir, key))) half.delete()
        } catch (_: IOException) {
            return // The unit is full. The picture is made again next time.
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
 * Posters and frames. A poster is made once per version of a file and kept on disk, so films of a drive that is out
 * still have theirs. At most two are made at a time, never on the main thread.
 *
 * @param stampOf the film's place, size and date: what makes a picture still the right one.
 */
class FilmPictures(
    private val saved: PictureFiles,
    private val files: OpenFiles,
    private val readers: FilmReaders,
    private val scope: CoroutineScope,
    private val stampOf: suspend (Video) -> String?,
    memoryBytes: Int = (Runtime.getRuntime().maxMemory() / 10).coerceAtMost(48L shl 20).toInt(),
    private val idleMs: Long = 4_000,
    private val work: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(2),
    /** Frames under a dragging finger do not wait behind posters. */
    private val dragging: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) : Thumbnails {
    private val memory = object : LruCache<String, Bitmap>(memoryBytes) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val making = Array(16) { Mutex() }
    private val none = ConcurrentHashMap.newKeySet<String>()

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

    private suspend fun make(v: Video, key: String): Bitmap? {
        if (!v.available || key in none) return null
        currentCoroutineContext().ensureActive()
        val picture = try {
            files.open(v.volumeId, v.id) { readers.open(v.uri) }.use { open ->
                val film = open.file
                val length = film.durationMs.takeIf { it > 0 } ?: v.durationMs
                var best: Bitmap? = null
                // A little way in, past the logos. Further when it is black there.
                for (part in listOf(0.1, 0.25, 0.5, 0.0)) {
                    currentCoroutineContext().ensureActive()
                    val frame = film.frame((length * part).toLong(), POSTER_PX) ?: continue
                    if (best == null) best = frame
                    if (!isBlack(frame)) {
                        best = frame
                        break
                    }
                }
                best
            }
        } catch (_: IOException) {
            null
        } catch (e: RuntimeException) {
            currentCoroutineContext().ensureActive()
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        }
        currentCoroutineContext().ensureActive()
        if (picture != null) saved.write(key, picture) else if (!files.isLeaving(v.volumeId)) none += key
        return picture
    }

    // ---- Frames while dragging

    private class Open(val videoId: Long, val volumeId: String, val film: OpenFiles.Held<FilmReader>)

    private val one = Mutex()
    private var open: Open? = null
    private var idle: Job? = null

    override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? = withContext(dragging) {
        // Home shows the place reached, also when the drive is out. That one picture is kept.
        val place = if (atMs > 0 && atMs == v.positionMs) stampOf(v)?.let { name("place/$it") } else null
        if (!v.available) return@withContext place?.let { saved.read(it, widthPx) }
        one.withLock {
            currentCoroutineContext().ensureActive()
            idle?.cancel()
            try {
                val now = open?.takeIf { it.videoId == v.id } ?: run {
                    open?.film?.close()
                    open = null
                    Open(v.id, v.volumeId, files.open(v.volumeId, v.id) { readers.open(v.uri) }).also { open = it }
                }
                now.film.file.frame(atMs, widthPx)
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                // Shut because the drive is going, or a broken film. Start afresh next time.
                open?.film?.close()
                open = null
                null
            } finally {
                closeWhenIdle()
            }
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
        scope.launch(dragging) { one.withLock { if (open?.volumeId == volumeId) shut() } }
    }

    private fun name(stamp: String) = MessageDigest.getInstance("SHA-1").digest(stamp.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private companion object {
        /** As wide as the picture at Home. Smaller ones are made from it. */
        const val POSTER_PX = 1_072
    }
}
