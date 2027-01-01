package app.showtime.search

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import app.showtime.core.data.SpokenLineIndex
import app.showtime.core.data.SubtitleIndexRow
import app.showtime.core.data.SubtitleLineRow
import app.showtime.core.data.VideoStore
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.Video
import java.io.FileInputStream
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where the words of films come from. Tests put their own in. */
internal interface SubtitleSource {
    /** Null when the film cannot be reached. */
    fun besides(film: Video): List<SubtitleFile>?

    @Throws(IOException::class)
    fun readFile(file: SubtitleFile): ByteArray

    /** Throws [IOException] when the drive stops, and what [goOn] throws when the reading has to stop. */
    @Throws(IOException::class)
    fun readFilm(film: Video, goOn: () -> Unit): InsideFilm
}

internal class DeviceSubtitles(private val context: Context) : SubtitleSource {
    private val files = SubtitleFiles(context)
    override fun besides(film: Video) = files.besides(Uri.parse(film.uri))

    override fun readFile(file: SubtitleFile): ByteArray =
        context.contentResolver.openInputStream(file.uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val piece = ByteArray(16 * 1024)
            while (out.size() < BIGGEST_FILE) {
                val read = input.read(piece)
                if (read < 0) break
                out.write(piece, 0, read)
            }
            out.toByteArray()
        } ?: throw IOException("no ${file.name}")

    override fun readFilm(film: Video, goOn: () -> Unit): InsideFilm {
        val open = context.contentResolver.openFileDescriptor(Uri.parse(film.uri), "r") ?: throw IOException("no film")
        return ParcelFileDescriptor.AutoCloseInputStream(open).use { stream: FileInputStream ->
            FilmSubtitles.read(stream.channel, goOn)
        }
    }

    private companion object {
        /** The longest film has less than 1 MB of text. The rest of a larger file is left. */
        const val BIGGEST_FILE = 5_000_000
    }
}

/**
 * Keeps the spoken lines of every film in the database. One film at a time, on one thread that gives way to
 * everything else. What is written is always the whole of one film, so being cut off at any moment does no harm:
 * that film is simply read again next time.
 */
internal class SubtitleIndexer(
    private val database: ShowtimeDatabase,
    private val videos: VideoStore,
    private val source: SubtitleSource,
    private val work: CoroutineDispatcher = lowPriority,
    private val now: () -> Long = System::currentTimeMillis,
) : SpokenLineIndex {
    private val oneAtATime = Mutex()

    /** Drives being ejected: no file on them may be open. */
    private val kept = MutableStateFlow<Set<String>>(emptySet())
    private val reading = MutableStateFlow<Pair<String, Job>?>(null)

    enum class Outcome { DONE, UNCHANGED, NOT_REACHED }

    override suspend fun index(v: Video) {
        read(v)
    }

    suspend fun read(film: Video): Outcome = try {
        readAlone(film)
    } catch (_: CancellationException) {
        // Either we were told to stop, or only this film was: its drive is being ejected.
        currentCoroutineContext().ensureActive()
        Outcome.NOT_REACHED
    }

    private suspend fun readAlone(film: Video): Outcome = withContext(work) {
        oneAtATime.withLock {
            val job = currentCoroutineContext()[Job]!!
            reading.value = film.volumeId to job
            try {
                if (film.volumeId in kept.value) Outcome.NOT_REACHED else readNow(film) { job.ensureActive() }
            } catch (_: IOException) {
                Outcome.NOT_REACHED
            } catch (_: SecurityException) {
                Outcome.NOT_REACHED
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalArgumentException) {
                // MediaStore says this for a drive it no longer knows.
                Outcome.NOT_REACHED
            } catch (_: android.database.sqlite.SQLiteConstraintException) {
                // The film was deleted meanwhile.
                Outcome.NOT_REACHED
            } finally {
                reading.value = null
            }
        }
    }

    private suspend fun readNow(film: Video, goOn: () -> Unit): Outcome {
        val files = source.besides(film) ?: return Outcome.NOT_REACHED
        val stamp = stamp(film, files)
        if (database.subtitles().index(film.id)?.stamp == stamp) return Outcome.UNCHANGED

        val languages = LinkedHashSet<String>()
        val rows = ArrayList<SubtitleLineRow>()
        fun add(language: String?, lines: List<TimedLine>) = lines.forEach {
            if (rows.size < MOST_ROWS) {
                rows += SubtitleLineRow(
                    videoId = film.id, language = language, startMs = it.startMs, endMs = it.endMs, text = storedText(it.text),
                )
            }
        }
        for (file in files.take(MOST_FILES)) {
            goOn()
            val lines = SubtitleText.read(source.readFile(file), file.extension, file.language)
            if (lines.isEmpty()) continue
            languages += file.language ?: FilmSubtitles.UNKNOWN
            add(file.language, lines)
        }
        val inside = source.readFilm(film, goOn)
        languages += inside.languages
        inside.tracks.forEach { add(it.language, it.lines) }

        // A drive that went while we read looks like a film without subtitles. Then nothing is written.
        val after = source.besides(film) ?: return Outcome.NOT_REACHED
        if (stamp(film, after) != stamp || videos.find(film.id)?.available != true) return Outcome.NOT_REACHED
        goOn()
        database.subtitles().replace(SubtitleIndexRow(film.id, stamp, rows.size, now()), rows)
        // "Unknown" only when nothing better is known.
        val named = languages - FilmSubtitles.UNKNOWN
        videos.setSubtitleLanguages(film.id, named.ifEmpty { languages }.toList())
        return Outcome.DONE
    }

    private suspend fun stamp(film: Video, files: List<SubtitleFile>): String = buildString {
        append(VERSION).append(' ').append(film.sizeBytes).append(' ')
        append(database.videos().find(film.id)?.modifiedAt ?: 0)
        for (f in files) append('\n').append(f.name).append(' ').append(f.sizeBytes).append(' ').append(f.modifiedAt)
    }

    /** Closes what is open on this drive and stays away from it until [allow]. Returns once the files are closed. */
    suspend fun keepOff(volumeId: String) {
        kept.update { it + volumeId }
        reading.value?.let { (volume, job) ->
            if (volume == volumeId) {
                job.cancel()
                job.join()
            }
        }
    }

    fun allow(volumeId: String) = kept.update { it - volumeId }

    /** Reads everything that is new or changed, again and again, whenever [allowed]. Runs until it is cancelled. */
    suspend fun keepUp(allowed: Flow<Boolean>, restMs: Long = 2_000) {
        // What was looked at while the app is open: the film's place and size, and the drive has not been out since.
        val seen = HashMap<Long, String>()
        val films = videos.observe().map { list -> list.filter { it.available } }
            .distinctUntilChanged { a, b -> a.map(::key) == b.map(::key) }
        combine(films, kept) { list, off -> list.filter { it.volumeId !in off } }.let { reachable ->
            allowed.distinctUntilChanged().collectLatest { yes ->
                if (!yes) return@collectLatest
                // Subtitle files may have been added since the app was last in front.
                seen.clear()
                delay(restMs)
                while (true) {
                    val list = reachable.first()
                    seen.keys.retainAll(list.mapTo(HashSet()) { it.id })
                    val next = list.firstOrNull { seen[it.id] != key(it) }
                    if (next == null) {
                        reachable.first { now -> now.any { seen[it.id] != key(it) } || seen.keys.any { id -> now.none { it.id == id } } }
                        continue
                    }
                    read(next)
                    // Also when it could not be read: another try comes with the drive, or with the app.
                    seen[next.id] = key(next)
                }
            }
        }
    }

    private fun key(film: Video) = "${film.id} ${film.uri} ${film.sizeBytes}"

    override suspend fun find(q: String): List<SpokenLine> {
        val query = Query.of(q) ?: return emptyList()
        val rows = database.subtitles().find(query.match(), MOST_FOUND)
        val lines = ArrayList<SpokenLine>()
        for (row in rows) {
            val text = shownText(row.text)
            if (query.hits(text) == null) continue
            // The same words in a second subtitle of the film are not a second place in it.
            if (lines.asReversed().takeWhile { it.videoId == row.videoId && row.startMs - it.startMs < SAME_MS }.any()) continue
            lines += SpokenLine(row.videoId, row.startMs, text)
            if (lines.size == Searcher.MOST_LINES) break
        }
        return lines
    }

    companion object {
        /** Raise it when reading changes, and every film is read again. */
        private const val VERSION = "1"
        private const val MOST_FILES = 30
        private const val MOST_ROWS = 100_000
        const val MOST_FOUND = Searcher.MOST_LINES + 50
        private const val SAME_MS = 1_500L

        private val lowPriority by lazy {
            Executors.newSingleThreadExecutor { run ->
                Thread({
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    run.run()
                }, "subtitles").apply { isDaemon = true }
            }.asCoroutineDispatcher()
        }
    }
}
