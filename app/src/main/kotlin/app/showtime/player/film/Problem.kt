@file:OptIn(UnstableApi::class)

package app.showtime.player.film

import android.media.MediaCodecList
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import app.showtime.core.model.Video
import app.showtime.core.nav.CantPlayReason

/** What to do about an error in the player. */
sealed interface Problem {
    /** The file could not be read. Perhaps its drive is out; look there first, then try once more. */
    data object Unreadable : Problem

    /** Something outside the film: another app took the decoder, or the sound output changed. Try once more. */
    data object Passing : Problem
    /**
     * The unit would not start its decoder. That may be for good, or only because a reversing camera has it. Try once more
     * a little later, and then it is [reason].
     */
    data class Taken(val reason: CantPlayReason) : Problem
    data class Hopeless(val reason: CantPlayReason) : Problem
}

/** True when [problemOf] wants to see the start of the file. */
fun PlaybackException.isAboutTheFile() = errorCode in 3000..3999

/** [head] is the start of the file, or null when it was not asked for or cannot be read. */
fun problemOf(error: PlaybackException, film: Video, head: ByteArray? = null): Problem = when (error.errorCode) {
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    -> Problem.Hopeless(
        when {
            head != null && isForeign(head) -> CantPlayReason.UNKNOWN_KIND
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> CantPlayReason.DAMAGED
            // It was recognised, and then something in it is not supported, such as the picture of an old flv.
            error.cause !is UnrecognizedInputFormatException -> CantPlayReason.UNKNOWN_KIND
            // An mp4 that names itself after something else.
            head != null && head.size >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp" -> CantPlayReason.UNKNOWN_KIND
            hasReadableEnding(film.fileName) -> CantPlayReason.DAMAGED
            else -> CantPlayReason.UNKNOWN_KIND
        },
    )
    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> Problem.Hopeless(CantPlayReason.DAMAGED)

    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> Problem.Hopeless(CantPlayReason.TOO_LARGE)
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> Problem.Hopeless(CantPlayReason.UNKNOWN_KIND)

    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    -> Problem.Taken(if (error.tooMuchForTheUnit(film)) CantPlayReason.TOO_LARGE else CantPlayReason.UNKNOWN_KIND)

    // It did start, so the unit knows the kind: either it is too much for it, or the file is broken here.
    PlaybackException.ERROR_CODE_DECODING_FAILED ->
        Problem.Hopeless(if (error.tooMuchForTheUnit(film)) CantPlayReason.TOO_LARGE else CantPlayReason.DAMAGED)

    in 2000..2999 -> Problem.Unreadable
    in 6000..6999 -> Problem.Hopeless(CantPlayReason.UNKNOWN_KIND)
    PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
    PlaybackException.ERROR_CODE_TIMEOUT,
    PlaybackException.ERROR_CODE_REMOTE_ERROR,
    -> Problem.Passing
    // A reader that trips over the file ends up here as well.
    else -> Problem.Hopeless(CantPlayReason.DAMAGED)
}

private fun PlaybackException.tooMuchForTheUnit(film: Video): Boolean {
    if (this is ExoPlaybackException && type == ExoPlaybackException.TYPE_RENDERER) {
        val format = rendererFormat
        // A sound track that fails has nothing to do with the size of the picture.
        if (format != null && format.width <= 0) return false
        if (rendererFormatSupport == C.FORMAT_EXCEEDS_CAPABILITIES) return true
        if (rendererFormatSupport == C.FORMAT_HANDLED && format != null) return sizeName(format.width, format.height) == "8K"
    }
    return sizeName(film.width, film.height) == "8K"
}

/**
 * ExoPlayer plays on without picture or sound when the unit has nothing to decode that with, and its readers leave out
 * tracks they do not know. Null when all is well, or nothing is known yet.
 */
fun problemIn(tracks: Tracks): CantPlayReason? {
    if (tracks.groups.isEmpty()) return null
    if (!tracks.containsType(C.TRACK_TYPE_VIDEO)) return CantPlayReason.UNKNOWN_KIND
    // A track that is only larger than promised is tried all the same: many units promise too little.
    val deaf = tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true)
    return if (deaf || !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)) CantPlayReason.UNKNOWN_KIND else null
}

/** "8K", "4K", or the lines of a smaller film: "1080p". Null when the size is not known. */
fun sizeName(width: Int, height: Int): String? {
    val long = maxOf(width, height)
    return when {
        long <= 0 -> null
        long >= 7_000 -> "8K"
        long >= 5_000 -> "5K"
        long >= 3_600 -> "4K"
        long >= 2_500 -> "1440p"
        long >= 1_900 -> "1080p"
        long >= 1_200 -> "720p"
        else -> "480p"
    }
}

/** The largest film of this kind, such as "video/hevc", the unit says it can show. Every kind when [mime] is null. */
fun unitLimit(mime: String?): String? = try {
    MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.asSequence()
        .filter { !it.isEncoder }
        .flatMap { codec -> codec.supportedTypes.filter { if (mime == null) it.startsWith("video/") else it.equals(mime, true) }.map { codec to it } }
        .mapNotNull { (codec, type) -> codec.getCapabilitiesForType(type).videoCapabilities }
        .maxByOrNull { it.supportedWidths.upper.toLong() }
        ?.let { sizeName(it.supportedWidths.upper, 0) }
} catch (_: RuntimeException) {
    null
}
