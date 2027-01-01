@file:OptIn(UnstableApi::class)

package app.showtime.player.subtitles

import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.inspector.MediaExtractorCompat
import app.showtime.player.film.FilmExtractors
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * After a jump the player reads the film from there on. With the lines shown later than the file says, the ones from just
 * before that place are still to come, so this fetches them from the film by itself.
 *
 * It reads one stretch of the film and no more, one at a time, and stops in the middle when nobody waits for it.
 */
class EarlierLines(
    private val files: DataSource.Factory,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val mostBytes: Long = MOST_BYTES,
) {
    private val oneAtATime = Mutex()

    /** [track] counts only the subtitle tracks inside the film. */
    suspend fun fetch(uri: String, track: Int, fromUs: Long, toUs: Long, found: (CuesWithTiming) -> Unit) = oneAtATime.withLock {
        withContext(io) {
            val film = MediaExtractorCompat(FilmExtractors(), Limited { isActive })
            try {
                film.setDataSource(Uri.parse(uri), 0)
                read(film, track, fromUs, toUs, found)
            } catch (_: IOException) {
                // The player itself will say what is wrong with the film.
            } finally {
                film.release()
            }
        }
    }

    private fun read(film: MediaExtractorCompat, track: Int, fromUs: Long, toUs: Long, found: (CuesWithTiming) -> Unit) {
        val kinds = (0 until film.trackCount).map { film.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
        val text = kinds.indices.filter { kinds[it] == MimeTypes.APPLICATION_MEDIA3_CUES }.getOrNull(track) ?: return
        film.selectTrack(text)
        // Lines can be minutes apart. The picture tells how far the reading has come.
        kinds.indexOfFirst(MimeTypes::isVideo).takeIf { it >= 0 }?.let(film::selectTrack)
        film.seekTo(fromUs.coerceAtLeast(0), MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
        val decoder = CueDecoder()
        while (film.sampleTrackIndex >= 0 && film.sampleTime <= toUs + PICTURES_AHEAD_US) {
            val size = film.sampleSize
            if (film.sampleTrackIndex == text && film.sampleTime <= toUs && size in 1..MAX_LINE) {
                val data = ByteArray(size.toInt())
                film.readSampleData(ByteBuffer.wrap(data), 0)
                found(decoder.decode(film.sampleTime, data, 0, data.size))
            }
            film.advance()
        }
    }

    /** Ends the reading, wherever it is, when it is no longer wanted or has read enough. */
    private inner class Limited(private val wanted: () -> Boolean) : DataSource.Factory {
        private val left = AtomicLong(mostBytes)

        override fun createDataSource(): DataSource {
            val source = files.createDataSource()
            return object : DataSource by source {
                override fun open(dataSpec: DataSpec): Long {
                    check()
                    return source.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    check()
                    return source.read(buffer, offset, length).also { if (it > 0) left.addAndGet(-it.toLong()) }
                }

                override fun getResponseHeaders() = source.responseHeaders

                private fun check() {
                    if (!wanted() || left.get() <= 0) throw InterruptedIOException()
                }
            }
        }
    }

    private companion object {
        const val MAX_LINE = 32L * 1024 * 1024

        /** Half a minute of a very fine film. */
        const val MOST_BYTES = 64L * 1024 * 1024

        /** Pictures are not stored in the order in which they are shown. */
        const val PICTURES_AHEAD_US = 1_000_000L
    }
}
