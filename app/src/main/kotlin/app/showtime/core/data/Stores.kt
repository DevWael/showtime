package app.showtime.core.data

import app.showtime.core.device.NothingGoing
import app.showtime.core.model.TrackChoice
import app.showtime.core.model.Video
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

/**
 * Films that are not to be shown though their rows stay, by drive and then path: the library could not find them, or
 * Android does not let us see them. Null until that is known. The stores below leave them out, so no page has to.
 */
typealias HiddenFilmPaths = StateFlow<Map<String, Map<String, Any>>?>

val NothingHidden: HiddenFilmPaths = MutableStateFlow(emptyMap())

internal fun Map<String, Map<String, Any>>.hides(film: VideoView) = this[film.volumeId]?.containsKey(film.path) == true

/**
 * Videos as the viewer knows them. [Video.available] follows the `mounted` mark of the drive, so setting that once
 * ([VolumeDao.setMounted]) turns films, queue and search grey together. A drive that is going is out at once, before
 * anyone has written that down.
 */
interface VideoStore {
    /** Newest first. Null means every drive, also those which are out. Hidden films are left out. */
    fun observe(volumeId: String? = null): Flow<List<Video>>

    // By its number a film is found also while it is hidden: one that plays goes on.
    fun observeOne(id: Long): Flow<Video?>
    suspend fun find(id: Long): Video?

    /**
     * Stores what a scan found on a drive. Place reached, watched marks and subtitle
     * languages stay. With [removeMissing], films which are
     * no longer in [rows] go; leave it off while a scan is still running.
     */
    suspend fun upsert(volumeId: String, rows: List<VideoRow>, removeMissing: Boolean)

    /** Also clears the watched mark: whoever starts again is watching again. */
    suspend fun savePosition(id: Long, positionMs: Long)
    suspend fun markWatched(id: Long, watched: Boolean = true)
    suspend fun setSubtitleLanguages(id: Long, languages: List<String>)

    /**
     * How long the player says it is, for a film whose length is not known. One that is known stays, unless it is
     * [instead]: what the same player said before. True when it was stored.
     */
    suspend fun saveLength(id: Long, ms: Long, instead: Long = 0): Boolean
    suspend fun remove(id: Long)

    suspend fun trackChoice(videoId: Long): TrackChoice
    suspend fun saveTrackChoice(choice: TrackChoice)
}

class RoomVideoStore(
    private val dao: VideoDao,
    private val hidden: HiddenFilmPaths = NothingHidden,
    /** Drives on their way out, as [app.showtime.core.device.DriveFiles] has them. */
    private val going: StateFlow<Set<String>> = NothingGoing,
    private val now: () -> Long = System::currentTimeMillis,
) : VideoStore {
    override fun observe(volumeId: String?) = combine(dao.observe(volumeId), hidden.filterNotNull(), going) { list, away, out ->
        list.filterNot(away::hides).map { it.toVideo(out) }
    }.distinctUntilChanged()

    override fun observeOne(id: Long) = combine(dao.observeOne(id), going) { film, out -> film?.toVideo(out) }.distinctUntilChanged()
    override suspend fun find(id: Long) = dao.find(id)?.toVideo(going.value)
    override suspend fun upsert(volumeId: String, rows: List<VideoRow>, removeMissing: Boolean) =
        dao.replaceScan(volumeId, rows, removeMissing)

    override suspend fun savePosition(id: Long, positionMs: Long) = dao.savePosition(id, positionMs, now())
    override suspend fun markWatched(id: Long, watched: Boolean) = dao.markWatched(id, watched, now())
    override suspend fun setSubtitleLanguages(id: Long, languages: List<String>) = dao.setSubtitleLanguages(id, languages)
    override suspend fun saveLength(id: Long, ms: Long, instead: Long) = ms > 0 && dao.saveLength(id, ms, instead) > 0

    override suspend fun remove(id: Long) = dao.remove(id)

    override suspend fun trackChoice(videoId: Long): TrackChoice = dao.trackChoice(videoId)
        ?.let { TrackChoice(it.videoId, it.subtitleTrack, it.subtitlesOff, it.audioTrack, it.subtitleOffsetMs) }
        ?: TrackChoice(videoId)

    override suspend fun saveTrackChoice(choice: TrackChoice) = dao.saveTrackChoice(
        TrackChoiceRow(
            choice.videoId, choice.subtitleTrack, choice.subtitlesOff, choice.audioTrack, choice.subtitleOffsetMs,
        ),
    )
}

/** [going]: drives on their way out. */
fun VideoView.canPlay(going: Set<String>) = mounted && volumeId !in going

fun VideoView.toVideo(going: Set<String> = emptySet()) = Video(
    id = id,
    volumeId = volumeId,
    volumeKind = volumeKind,
    uri = uri,
    title = title,
    fileName = fileName,
    folder = folder,
    durationMs = durationMs,
    width = width,
    height = height,
    sizeBytes = sizeBytes,
    addedAt = addedAt,
    positionMs = positionMs,
    watched = watched,
    lastPlayedAt = lastPlayedAt,
    subtitleLanguages = subtitleLanguages,
    available = canPlay(going),
    fromCamera = fromCamera,
)

/** What someone looked for before, newest first. */
interface RecentSearches {
    val recent: Flow<List<String>>
    suspend fun add(words: String)
    suspend fun clear()
}

class RoomRecentSearches(private val dao: RecentSearchDao, private val now: () -> Long = System::currentTimeMillis) :
    RecentSearches {
    override val recent = dao.observe(limit = 8)
    override suspend fun add(words: String) {
        val tidy = words.trim().lowercase()
        if (tidy.isNotEmpty()) dao.save(RecentSearchRow(tidy, now()))
    }

    override suspend fun clear() = dao.clear()
}
