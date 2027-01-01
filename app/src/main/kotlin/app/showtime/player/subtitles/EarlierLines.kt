@file:OptIn(UnstableApi::class)

package app.showtime.player.subtitles

import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.inspector.MediaExtractorCompat
import app.showtime.player.film.FilmExtractors
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * After a jump the player reads the film from there on. With the lines shown later than the file says, the ones from just
 * before that place are still to come, so this fetches them from the film by itself.
 */
class EarlierLines(
    private val files: DataSource.Factory,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** [track] counts only the subtitle tracks inside the film. */
    suspend fun fetch(uri: String, track: Int, fromUs: Long, toUs: Long, found: (CuesWithTiming) -> Unit) = withContext(io) {
        val film = MediaExtractorCompat(FilmExtractors(), files)
        try {
            film.setDataSource(Uri.parse(uri), 0)
            val texts = (0 until film.trackCount).filter {
                film.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MimeTypes.APPLICATION_MEDIA3_CUES
            }
            film.selectTrack(texts.getOrNull(track) ?: return@withContext)
            film.seekTo(fromUs.coerceAtLeast(0), MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
            val decoder = CueDecoder()
            while (film.sampleTrackIndex >= 0 && film.sampleTime <= toUs) {
                ensureActive()
                val size = film.sampleSize
                if (size in 1..MAX_LINE) {
                    val data = ByteArray(size.toInt())
                    film.readSampleData(ByteBuffer.wrap(data), 0)
                    found(decoder.decode(film.sampleTime, data, 0, data.size))
                }
                film.advance()
            }
        } catch (_: IOException) {
            // The player itself will say what is wrong with the film.
        } finally {
            film.release()
        }
    }

    private companion object {
        const val MAX_LINE = 32L * 1024 * 1024
    }
}
