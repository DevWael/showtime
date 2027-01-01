@file:OptIn(UnstableApi::class)

package app.showtime.player.subtitles

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming

/** What is on screen between two moments, in film time. [endUs] is null when it stays until the next one. */
data class Line(val startUs: Long, val endUs: Long?, val cues: List<Cue>)

/**
 * The subtitle lines known right now, in film time. Because it keeps the lines around the place being watched, and not
 * just the one on screen, they can be shown sooner or later than the file says.
 */
class CueStore {
    private val lines = ArrayList<Line>()

    /** True when a new line always takes the place of the one before. */
    private var oneAtATime = false

    /** Goes up with every change, so whoever shows the lines knows to look again. */
    @Volatile
    var version = 0
        private set

    @Synchronized
    fun open(oneAtATime: Boolean) {
        this.oneAtATime = oneAtATime
        lines.clear()
        version++
    }

    /** The track inside the film whose lines are wanted. */
    private var track: Format? = null

    /** Lines of any other track are not taken from now on, however late they come. Null forgets everything. */
    @Synchronized
    fun follow(track: Format?) {
        if (track != null && track == this.track) return
        this.track = track
        open(track?.cueReplacementBehavior == Format.CUE_REPLACEMENT_BEHAVIOR_REPLACE)
    }

    /** From the player and from [EarlierLines], in any order. */
    @Synchronized
    fun add(cues: CuesWithTiming, from: Format) {
        if (from == track) add(cues)
    }

    fun add(cues: CuesWithTiming) {
        if (cues.startTimeUs == C.TIME_UNSET) return
        add(Line(cues.startTimeUs, cues.endTimeUs.takeIf { it != C.TIME_UNSET }, cues.cues))
    }

    /** The same line may come again after a jump. */
    @Synchronized
    fun add(line: Line) {
        var at = lines.size
        while (at > 0 && lines[at - 1].startUs > line.startUs) at--
        var i = at
        while (i > 0 && lines[i - 1].startUs == line.startUs) {
            i--
            val same = lines[i]
            if (oneAtATime || (same.endUs == line.endUs && same.cues.says(line.cues))) {
                lines[i] = line
                version++
                return
            }
        }
        lines.add(at, line)
        version++
    }

    /** Drops what is too far from [positionUs] to be shown with any timing. Pictures take a lot of memory. */
    @Synchronized
    fun keepAround(positionUs: Long) {
        val first = lines.indexOfLast { it.startUs <= positionUs - KEEP_US }
        val gone = lines.filterIndexed { i, l ->
            val end = l.endUs ?: lines.getOrNull(i + 1)?.startUs
            (i < first && end != null && end < positionUs - KEEP_US) || l.startUs > positionUs + KEEP_US
        }
        if (gone.isNotEmpty()) {
            lines.removeAll(gone.toSet())
            version++
        }
    }

    /** What to show at this moment of the film. */
    @Synchronized
    fun at(timeUs: Long): List<Cue> {
        if (oneAtATime) {
            val line = lines.lastOrNull { it.startUs <= timeUs } ?: return emptyList()
            return if (line.endUs == null || timeUs < line.endUs) line.cues else emptyList()
        }
        return lines.filterIndexed { i, l ->
            l.startUs <= timeUs && timeUs < (l.endUs ?: lines.getOrNull(i + 1)?.startUs ?: Long.MAX_VALUE)
        }.flatMap { it.cues }
    }

    private fun List<Cue>.says(other: List<Cue>) =
        size == other.size && indices.all { this[it].text?.toString() == other[it].text?.toString() }

    companion object {
        /** More than the furthest the lines can be moved, and then a long line. */
        const val KEEP_US = 30_000_000L
    }
}
