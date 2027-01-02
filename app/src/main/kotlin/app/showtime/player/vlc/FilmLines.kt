@file:OptIn(UnstableApi::class)

package app.showtime.player.vlc

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.text.CueDecoder
import androidx.media3.inspector.MediaExtractorCompat
import androidx.media3.inspector.MetadataRetriever
import app.showtime.player.film.FilmExtractors
import app.showtime.player.subtitles.CueStore
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.concurrent.ExecutionException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** The tracks Media3 sees in a film it cannot play, in the order of the file. */
data class SeenTracks(val sounds: List<Format> = emptyList(), val subtitles: List<Format> = emptyList())

/**
 * The subtitles inside a film VLC plays. VLC draws them itself and does not give the words away. But Media3 can often
 * read a film it cannot play, an mkv with DTS for instance. Then the lines come from there, as in every other film.
 * From a file Media3 cannot read there are none.
 */
interface FilmLines {
    suspend fun tracks(uri: Uri): SeenTracks

    /**
     * Keeps [into] filled around [placeMs], until it is cancelled. [track] counts [SeenTracks.subtitles], and [format] is
     * that track, by which the store knows whose lines these are.
     */
    suspend fun follow(uri: Uri, track: Int, format: Format, into: CueStore, placeMs: () -> Long)
}

class Media3Lines(
    private val context: Context,
    private val files: DataSource.Factory,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : FilmLines {
    override suspend fun tracks(uri: Uri): SeenTracks = try {
        runInterruptible(io) {
            MetadataRetriever.Builder(context, MediaItem.fromUri(uri))
                .setMediaSourceFactory(DefaultMediaSourceFactory(files, FilmExtractors()))
                .build().use { film ->
                    val groups = film.retrieveTrackGroups().get()
                    val all = (0 until groups.length).map { groups[it].getFormat(0) }
                    SeenTracks(
                        all.filter { MimeTypes.isAudio(it.sampleMimeType) },
                        all.filter { it.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES },
                    )
                }
        }
    } catch (_: ExecutionException) {
        SeenTracks()
    } catch (e: CancellationException) {
        throw e
    } catch (_: RuntimeException) {
        // A reader that trips over a broken file. VLC may well play it.
        SeenTracks()
    }

    override suspend fun follow(uri: Uri, track: Int, format: Format, into: CueStore, placeMs: () -> Long) = withContext(io) {
        while (true) {
            ensureActive()
            val from = placeMs() * 1_000
            var until = from
            var since = from - BEFORE_US
            // Once the film is somewhere else, what is being read is no longer wanted.
            fun wanted() = isActive && placeMs() * 1_000 in since..until + FAR_US
            val film = MediaExtractorCompat(FilmExtractors()) { Gentle(files.createDataSource(), ::wanted) }
            try {
                film.setDataSource(uri, 0)
                val texts = (0 until film.trackCount).filter {
                    film.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MimeTypes.APPLICATION_MEDIA3_CUES
                }
                film.selectTrack(texts.getOrNull(track) ?: return@withContext)
                film.seekTo((from - BEFORE_US).coerceAtLeast(0), MediaExtractorCompat.SEEK_TO_PREVIOUS_SYNC)
                val decoder = CueDecoder()
                while (wanted()) {
                    val place = placeMs() * 1_000
                    // The store forgets what is further back than this.
                    since = maxOf(since, place - CueStore.KEEP_US + BEFORE_US)
                    val at = if (film.sampleTrackIndex < 0) null else film.sampleTime
                    if (at == null || at > place + AHEAD_US) {
                        until = maxOf(until, if (at == null) END else at - AHEAD_US)
                        into.keepAround(place)
                        // Not delay(): the film stays with one thread.
                        runInterruptible { Thread.sleep(REST_MS) }
                        continue
                    }
                    val size = film.sampleSize
                    if (size in 1..MAX_LINE) {
                        val data = ByteArray(size.toInt())
                        film.readSampleData(ByteBuffer.wrap(data), 0)
                        into.add(decoder.decode(at, data, 0, data.size), format)
                    }
                    until = maxOf(until, at)
                    film.advance()
                }
            } catch (_: IOException) {
                // VLC itself will say what is wrong with the film.
                if (wanted()) return@withContext
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                // Media3 trips over this file, and would again.
                return@withContext
            } finally {
                film.release()
            }
        }
    }

    private companion object {
        /** The lines can be shown ten seconds sooner. See [app.showtime.player.subtitles.CueRenderer]. */
        const val AHEAD_US = 20_000_000L

        /** A line that was already on screen here. */
        const val BEFORE_US = 10_000_000L

        /** Further ahead it is quicker to jump than to read on. */
        const val FAR_US = 30_000_000L
        const val END = Long.MAX_VALUE / 2
        const val REST_MS = 250L
        const val MAX_LINE = 32L * 1024 * 1024
    }
}

/**
 * Looking for the next line can mean reading minutes of film. VLC reads the same drive at the same moment and goes
 * first, so this takes its time, and gives up as soon as nobody wants the lines any more.
 */
private class Gentle(private val source: DataSource, private val wanted: () -> Boolean) : DataSource by source {
    private val began = SystemClock.elapsedRealtime()
    private var bytes = 0L

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        while (bytes > AT_ONCE + (SystemClock.elapsedRealtime() - began) * BYTES_PER_MS) {
            if (!wanted()) break
            Thread.sleep(20)
        }
        if (!wanted()) throw InterruptedIOException()
        return source.read(buffer, offset, length).also { if (it > 0) bytes += it }
    }

    override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders

    private companion object {
        const val AT_ONCE = 48L * 1024 * 1024

        /** About eight megabytes a second. The largest films take five. */
        const val BYTES_PER_MS = 8_000L
    }
}

internal val Format.spoken get() = language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
