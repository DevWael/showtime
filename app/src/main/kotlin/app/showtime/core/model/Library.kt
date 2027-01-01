package app.showtime.core.model

import kotlinx.serialization.Serializable

/** Where a video is kept. */
enum class VolumeKind { USB, SD, TABLET }

data class Volume(
    val id: String,
    val kind: VolumeKind,
    val mounted: Boolean,
    val totalBytes: Long,
    val usedBytes: Long,
    val videoCount: Int,
    /** When it was last plugged in. Of several drives that are out, the one seen last is the one to show. */
    val lastSeenAt: Long = 0,
)

/** Which videos Android lets the app read. */
enum class VideoAccess { NONE, SELECTED, ALL }

data class Video(
    val id: Long,
    val volumeId: String,
    val volumeKind: VolumeKind,
    val uri: String,
    val title: String,
    val fileName: String,
    val folder: String?,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val addedAt: Long,
    val positionMs: Long,
    val watched: Boolean,
    val lastPlayedAt: Long?,
    val subtitleLanguages: List<String>,
    /** False when its drive is out. */
    val available: Boolean,
    /** Named by a camera, such as VID_20260812_103200.mp4, so the title is its date. */
    val fromCamera: Boolean = false,
) {
    /** How much has been seen, 0 to 1. */
    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** Started, and there is something left to see. */
    val inProgress: Boolean get() = positionMs > 0 && !watched
}

data class QueueEntry(val entryId: Long, val video: Video)

data class SpokenLine(val videoId: Long, val startMs: Long, val text: String)

/** What the viewer chose for one film. Tracks are named by the player; see [TrackChoice.subtitleTrack]. */
@Serializable
data class TrackChoice(
    val videoId: Long,
    /** The track's own id, or null when nothing was chosen and the settings decide. */
    val subtitleTrack: String? = null,
    /** True when the viewer picked "Off" for this film. */
    val subtitlesOff: Boolean = false,
    val audioTrack: String? = null,
    /** Above zero shows the lines later. */
    val subtitleOffsetMs: Long = 0,
)
