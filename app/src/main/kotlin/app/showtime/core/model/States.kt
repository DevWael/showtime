package app.showtime.core.model

import android.content.IntentSender

/** How far the search for videos has come. */
sealed interface ScanState {
    data object Idle : ScanState
    data object NeedsPermission : ScanState

    /** [fraction] is null until the total is known. [volumeId] is null when several drives are read at once. */
    data class Reading(val found: Int, val fraction: Float?, val volumeId: String? = null) : ScanState
    data object Done : ScanState

    /** The unit does not list this drive, so the viewer has to point at it once. */
    data class NeedsFolder(val volume: Volume) : ScanState
}

/** What came of pointing at a folder in the system's picker. */
enum class FolderAnswer { SAVED, CANCELLED, OTHER_DRIVE, FAILED }

sealed interface DeleteResult {
    data object Deleted : DeleteResult

    /** Android asks the viewer first. Launch [request], then call delete again. */
    data class NeedsConsent(val request: IntentSender) : DeleteResult

    /** Android 10 deletes only with WRITE_EXTERNAL_STORAGE. Ask for it, then call delete again. */
    data object NeedsPermission : DeleteResult
    data object Failed : DeleteResult

    /** It was not there any more, so nothing was erased. It is out of the library. */
    data object NotThere : DeleteResult
}

data class PlayerState(
    val videoId: Long? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val volumeId: String? = null,
)

sealed interface VoiceState {
    data object Idle : VoiceState

    /** [heard] grows while the viewer speaks. */
    data class Listening(val heard: String = "") : VoiceState
    data class Heard(val text: String) : VoiceState
    data object NothingHeard : VoiceState

    /** The app may not use the microphone. */
    data object Blocked : VoiceState
    data object Failed : VoiceState
}
