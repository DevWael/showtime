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
import app.showtime.player.film.hasReadableEnding
import app.showtime.player.film.isForeign
import app.showtime.player.film.problemIn
import app.showtime.player.film.sizeName

/** What plays a film. Media3 is the first choice: it uses the unit's own decoders and can do more with the sound. */
enum class Engine { MEDIA3, VLC }

/** VLC reads these besides everything with a readable ending. As there, it only chooses the words for a file nobody knows. */
private val VLC_TOO = setOf("wmv", "asf", "rm", "rmvb", "ogv", "ogm", "m2v")

/** [head] is the start of the file. What it is called does not matter. */
fun firstEngine(head: ByteArray, vlcThere: Boolean): Engine =
    if (vlcThere && looksForeign(head) && !isOrdinaryTs(head)) Engine.VLC else Engine.MEDIA3

/** [isForeign] takes for granted that there is enough to look at. */
private fun looksForeign(head: ByteArray) = head.size >= 12 && isForeign(head)

/** To [isForeign] this is foreign as well, because it is only asked after Media3 has failed on it. */
private fun isOrdinaryTs(head: ByteArray) = (0 until 5).all { head.getOrNull(it * 188) == 0x47.toByte() }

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
class EngineTurn(head: ByteArray, private val vlcThere: Boolean) {
    private val foreign = looksForeign(head)
    var engine = firstEngine(head, vlcThere)
        private set

    /** The unit's own decoder failed on the picture, so VLC must not try that one again. */
    var software = false
        private set
    private val had = mutableSetOf(engine)
    private var media3Says: CantPlayReason? = null

    /**
     * After an error that trying again does not solve. A decoder that was taken is such an error only the second time. [reason] is what the app would say about it. A file the drive does
     * not give is no reason to change: the other engine would not get it either.
     */
    fun after(error: PlaybackException, reason: CantPlayReason, film: Video): Verdict {
        if (error.errorCode in 2000..2999 && error.errorCode != PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) {
            return Verdict.CantPlay(reason)
        }
        if (engine == Engine.MEDIA3) {
            if (error.inPicture()) software = true
            return after(reason, film)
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

    /** When an engine has found nothing to play, without an error. */
    fun after(reason: CantPlayReason, film: Video): Verdict {
        if (engine == Engine.VLC) return Verdict.CantPlay(reason)
        media3Says = reason
        val hopeless = reason == CantPlayReason.GONE || (reason == CantPlayReason.TOO_LARGE && huge(film))
        return if (!vlcThere || Engine.VLC in had || hopeless) Verdict.CantPlay(reason) else toVlc()
    }

    /**
     * Media3 plays on without what it cannot decode. Null when nothing is missing, or nothing can be done about it.
     * [picked] is the sound track remembered for this film.
     */
    fun after(tracks: Tracks, picked: String?, film: Video): Verdict? {
        problemIn(tracks)?.let { return after(it, film) }
        if (engine == Engine.VLC || !vlcThere || Engine.VLC in had || !leavesSoundOut(tracks, picked)) return null
        return toVlc()
    }

    private fun toVlc(): Verdict {
        had += Engine.VLC
        engine = Engine.VLC
        return Verdict.OtherEngine
    }

    private fun vlcGave(error: PlaybackException, film: Video): CantPlayReason {
        // Media3 also calls a film too large when only its colours are too fine for the unit.
        if (media3Says == CantPlayReason.TOO_LARGE && (huge(film) || sizeName(film.width, film.height) == "4K")) return CantPlayReason.TOO_LARGE
        return when {
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> CantPlayReason.UNKNOWN_KIND
            error.errorCode != PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> CantPlayReason.DAMAGED
            // VLC reads all of these, so a file it can make nothing of is broken.
            foreign || hasReadableEnding(film.fileName) || film.fileName.substringAfterLast('.', "").lowercase() in VLC_TOO -> CantPlayReason.DAMAGED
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
