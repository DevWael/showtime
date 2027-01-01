package app.showtime.core.data

import app.showtime.core.model.TrackChoice
import app.showtime.core.model.Video
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Videos as the viewer knows them. [Video.available] follows the `mounted` mark of the drive, so setting that once
 * ([VolumeDao.setMounted]) turns films, queue and search grey together.
 */
interface VideoStore {
    /** Newest first. Null means every drive, also those which are out. */
    fun observe(volumeId: String? = null): Flow<List<Video>>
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
    suspend fun remove(id: Long)

    suspend fun trackChoice(videoId: Long): TrackChoice
    suspend fun saveTrackChoice(choice: TrackChoice)
}

class RoomVideoStore(private val dao: VideoDao, private val now: () -> Long = System::currentTimeMillis) : VideoStore {
    override fun observe(volumeId: String?) = dao.observe(volumeId).map { list -> list.map(VideoView::toVideo) }
    override fun observeOne(id: Long) = dao.observeOne(id).map { it?.toVideo() }
    override suspend fun find(id: Long) = dao.find(id)?.toVideo()
    override suspend fun upsert(volumeId: String, rows: List<VideoRow>, removeMissing: Boolean) =
        dao.replaceScan(volumeId, rows, removeMissing)

    override suspend fun savePosition(id: Long, positionMs: Long) = dao.savePosition(id, positionMs, now())
    override suspend fun markWatched(id: Long, watched: Boolean) = dao.markWatched(id, watched, now())
    override suspend fun setSubtitleLanguages(id: Long, languages: List<String>) = dao.setSubtitleLanguages(id, languages)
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

fun VideoView.toVideo() = Video(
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
    available = mounted,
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
