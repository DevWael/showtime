package app.showtime.library

import android.content.ContentResolver
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import app.showtime.core.device.closeQuietly
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException

/** Looks inside a film: its length, its size, a frame. */
interface FilmReader : Closeable {
    val durationMs: Long

    /** As it is seen, so a film held upright is taller than wide. */
    val width: Int
    val height: Int

    /** The nearest full frame, no wider than [widthPx]. */
    fun frame(atMs: Long, widthPx: Int): Bitmap?
}

/** Opens a film, or throws when it cannot be read. */
fun interface FilmReaders {
    /** @param hold gets the file before anything is read from it, so that it can be shut while that hangs. */
    fun open(uri: String, hold: (Closeable) -> Unit): FilmReader
}

class SystemFilmReaders(private val resolver: ContentResolver) : FilmReaders {
    override fun open(uri: String, hold: (Closeable) -> Unit): FilmReader {
        val file = try {
            resolver.openFileDescriptor(uri.toUri(), "r")
        } catch (e: RuntimeException) {
            throw IOException(e)
        } ?: throw IOException("Nothing at $uri")
        hold(file)
        return try {
            SystemFilmReader(file)
        } catch (e: RuntimeException) {
            file.closeQuietly()
            throw IOException("Cannot be read", e)
        }
    }
}

private class SystemFilmReader(private val file: ParcelFileDescriptor) : FilmReader {
    private val film = MediaMetadataRetriever()

    init {
        try {
            film.setDataSource(file.fileDescriptor)
        } catch (e: RuntimeException) {
            film.release()
            throw e
        }
    }

    private fun number(key: Int) = film.extractMetadata(key)?.toLongOrNull() ?: 0L
    private val turned = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
    private val wide = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
    private val high = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
    override val durationMs = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
    override val width = if (turned) high else wide
    override val height = if (turned) wide else high

    override fun frame(atMs: Long, widthPx: Int): Bitmap? {
        val us = atMs * 1000
        val near = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        return if (width > widthPx && height > 0) {
            film.getScaledFrameAtTime(us, near, widthPx, (widthPx.toLong() * height / width).toInt().coerceAtLeast(1))
        } else {
            film.getFrameAtTime(us, near)
        }
    }

    override fun close() {
        try {
            film.release()
        } finally {
            file.close()
        }
    }
}

/** Reads how a file starts, for the ones whose name does not say what they are. */
fun interface FileHeads {
    /** The first [bytes] of it, or less when it is shorter. Throws when it cannot be read. */
    fun read(uri: String, bytes: Int, hold: (Closeable) -> Unit): ByteArray
}

class SystemFileHeads(private val resolver: ContentResolver) : FileHeads {
    override fun read(uri: String, bytes: Int, hold: (Closeable) -> Unit): ByteArray {
        val file = try {
            resolver.openFileDescriptor(uri.toUri(), "r")
        } catch (e: RuntimeException) {
            throw IOException(e)
        } ?: throw IOException("Nothing at $uri")
        hold(file)
        val head = ByteArray(bytes)
        var have = 0
        FileInputStream(file.fileDescriptor).use { input ->
            while (have < bytes) have += input.read(head, have, bytes - have).takeIf { it > 0 } ?: break
        }
        return head.copyOf(have)
    }
}
