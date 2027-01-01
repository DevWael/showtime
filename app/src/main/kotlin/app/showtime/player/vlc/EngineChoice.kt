@file:OptIn(UnstableApi::class)

package app.showtime.player.vlc

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import app.showtime.core.model.Video
import app.showtime.core.nav.CantPlayReason
import app.showtime.player.film.problemIn
import app.showtime.player.film.sizeName

/** What plays a film. Media3 is the first choice: it uses the unit's own decoders and can do more with the sound. */
enum class Engine { MEDIA3, VLC }

/** Kinds of file Media3 has no reader for. */
private val ONLY_VLC = setOf("wmv", "asf", "rm", "rmvb", "ogv", "ogm", "m2v")

/** Camera and Blu-ray files. Some have packets of 192 bytes, which Media3 cannot read, and some are like any .ts. */
private val PERHAPS_WIDE = setOf("m2ts", "mts", "m2t")

/** What Media3 reads. A file with one of these endings, or those above, that nothing can read is damaged. */
private val MEDIA3_TOO = setOf("mp4", "m4v", "mov", "mkv", "webm", "3gp", "ts", "avi", "flv", "mpg", "mpeg", "vob")

private fun ending(fileName: String) = fileName.substringAfterLast('.', "").lowercase()

/** Whether [hasWidePackets] has to be asked before [firstEngine] can tell. */
fun needsPacketLook(fileName: String) = ending(fileName) in PERHAPS_WIDE

fun firstEngine(fileName: String, widePackets: Boolean, vlcThere: Boolean): Engine {
    val ending = ending(fileName)
    val vlc = vlcThere && (ending in ONLY_VLC || (ending in PERHAPS_WIDE && widePackets))
    return if (vlc) Engine.VLC else Engine.MEDIA3
}

/**
 * Looks at the first bytes of a file. Each packet of a transport stream has 0x47 in front; in the wide ones, four bytes
 * with the time come before it.
 */
fun hasWidePackets(start: ByteArray): Boolean {
    fun fits(step: Int, first: Int) = start.size > first + step * (PACKETS - 1) && (0 until PACKETS).all { start[first + it * step] == SYNC }
    return !fits(188, 0) && (0 until 192).any { fits(192, it) }
}

private const val SYNC: Byte = 0x47
private const val PACKETS = 8

/** Enough of a file for [hasWidePackets]. */
const val PACKET_LOOK_BYTES = 192 * (PACKETS + 1)

/** What to do when an engine has given up on a film. */
sealed interface Verdict {
    /** Open the film again, in the engine the turn names now. */
    data object OtherEngine : Verdict
    data class CantPlay(val reason: CantPlayReason) : Verdict
}

/**
 * Which engine has its turn with one film. Each gets one turn at most, so a film that neither can play never goes round
 * and round. Lives as long as the film is open, also when the app leaves the front and comes back.
 */
class EngineTurn(first: Engine, private val vlcThere: Boolean) {
    var engine = first
        private set

    /** The unit's own decoder failed on the picture, so VLC must not try that one again. */
    var software = false
        private set
    private val had = mutableSetOf(first)
    private var media3Says: CantPlayReason? = null

    /**
     * After an error that trying again does not solve. [reason] is what the app would say about it. A file the drive does
     * not give is no reason to change: the other engine would not get it either.
     */
    fun after(error: PlaybackException, reason: CantPlayReason, film: Video): Verdict {
        if (error.errorCode in 2000..2999 && error.errorCode != PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
            return Verdict.CantPlay(reason)
        }
        if (engine == Engine.MEDIA3) {
            if (error.inPicture()) software = true
            return media3Gave(reason, film)
        }
        if (error.errorCode == VlcPlayer.CANNOT_START) {
            if (had.add(Engine.MEDIA3)) {
                engine = Engine.MEDIA3
                return Verdict.OtherEngine
            }
            return Verdict.CantPlay(media3Says ?: CantPlayReason.UNKNOWN_KIND)
        }
        return Verdict.CantPlay(vlcGave(error, film))
    }

    /**
     * Media3 plays on without what it cannot decode. Null when nothing is missing, or nothing can be done about it.
     * [picked] is the sound track remembered for this film.
     */
    fun after(tracks: Tracks, picked: String?, film: Video): Verdict? {
        problemIn(tracks)?.let { return if (engine == Engine.MEDIA3) media3Gave(it, film) else Verdict.CantPlay(it) }
        if (engine == Engine.VLC || !vlcThere || Engine.VLC in had || !leavesSoundOut(tracks, picked)) return null
        return toVlc()
    }

    private fun media3Gave(reason: CantPlayReason, film: Video): Verdict {
        media3Says = reason
        val hopeless = reason == CantPlayReason.GONE || (reason == CantPlayReason.TOO_LARGE && huge(film))
        return if (!vlcThere || Engine.VLC in had || hopeless) Verdict.CantPlay(reason) else toVlc()
    }

    private fun toVlc(): Verdict {
        had += Engine.VLC
        engine = Engine.VLC
        return Verdict.OtherEngine
    }

    private fun vlcGave(error: PlaybackException, film: Video): CantPlayReason {
        // Media3 also calls a film too large when only its colours are too fine for the unit.
        if (media3Says == CantPlayReason.TOO_LARGE && (huge(film) || sizeName(film.width, film.height) == "4K")) return CantPlayReason.TOO_LARGE
        val ending = ending(film.fileName)
        return when {
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> CantPlayReason.UNKNOWN_KIND
            error.errorCode != PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> CantPlayReason.DAMAGED
            // VLC reads all of these, so a file it can make nothing of is broken.
            ending in ONLY_VLC || ending in PERHAPS_WIDE || ending in MEDIA3_TOO -> CantPlayReason.DAMAGED
            else -> CantPlayReason.UNKNOWN_KIND
        }
    }

    /** So many pixels that no head unit decodes them without help. */
    private fun huge(film: Video) = sizeName(film.width, film.height).let { it == "8K" || it == "5K" }

    private fun PlaybackException.inPicture() =
        this is ExoPlaybackException && type == ExoPlaybackException.TYPE_RENDERER && (rendererFormat?.width ?: 0) > 0
}

/**
 * True when Media3 would play this film, but not with the sound it should have: the track that was picked, or the film's
 * main one when no other is in the same language. An AAC commentary beside the film in DTS is not good enough.
 */
fun leavesSoundOut(tracks: Tracks, picked: String?): Boolean {
    val sounds = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    fun plays(g: Tracks.Group) = g.isSupported(true)
    sounds.find { picked != null && picked == "in:" + (it.mediaTrackGroup.getFormat(0).id ?: it.mediaTrackGroup.id) }?.let { return !plays(it) }
    val main = sounds.find { it.getTrackFormat(0).selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 } ?: sounds.firstOrNull() ?: return false
    if (plays(main)) return false
    val language = main.getTrackFormat(0).spoken
    // A commentary has the film's language too, and says so.
    return sounds.none { plays(it) && it.getTrackFormat(0).spoken == language && !it.isCommentary() }
}

private fun Tracks.Group.isCommentary() = getTrackFormat(0).let {
    it.roleFlags and C.ROLE_FLAG_COMMENTARY != 0 || it.label.orEmpty().contains("comment", ignoreCase = true)
}
