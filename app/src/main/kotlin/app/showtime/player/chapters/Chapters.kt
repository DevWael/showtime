@file:OptIn(UnstableApi::class)

package app.showtime.player.chapters

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.Chapter as MediaChapter

/** [title] is null when the file gives no name worth showing. */
data class Chapter(val startMs: Long, val title: String?)

/** The chapters of one film, in order, the first one at 0. Empty when the film has none. */
data class Chapters(val list: List<Chapter>, val durationMs: Long) {
    val size get() = list.size
    val isEmpty get() = list.isEmpty()

    /** Which chapter plays at [ms], counted from 0, or -1 without chapters. */
    fun indexAt(ms: Long): Int = list.indexOfLast { it.startMs <= ms }.coerceAtLeast(if (isEmpty) -1 else 0)

    fun startOf(index: Int): Long = list[index].startMs
    fun endOf(index: Int): Long = list.getOrNull(index + 1)?.startMs ?: durationMs

    companion object {
        val None = Chapters(emptyList(), 0)
        private const val MOST = 400
        private const val SHORTEST_MS = 1_000L
        private const val LONGEST_TITLE = 120

        /** "Chapter 4", "04" and "00:05:38.000" say no more than the number in front of them. */
        private val NO_NAME = Regex(
            "(chapter|chapitre|kapitel|cap[ií]tulo|capitolo|ch\\.?)?\\s*[#№]?\\s*\\d{1,3}|\\d+:\\d+(:\\d+)?([.,]\\d+)?",
            RegexOption.IGNORE_CASE,
        )

        /** Puts what a file says in order. A list that makes no sense gives no chapters rather than wrong ones. */
        fun of(found: List<Chapter>, durationMs: Long): Chapters {
            if (durationMs <= 0) return None
            val inside = found
                .filter { it.startMs in 0 until durationMs }
                .sortedBy { it.startMs }
                .take(MOST)
            val kept = ArrayList<Chapter>()
            for (c in inside) {
                // Two marks within a second are one mark, and a last chapter of a moment is no chapter.
                val tooNear = kept.isNotEmpty() && c.startMs - kept.last().startMs < SHORTEST_MS
                if (tooNear || (kept.isNotEmpty() && durationMs - c.startMs < SHORTEST_MS)) continue
                kept += Chapter(c.startMs, name(c.title))
            }
            if (kept.isEmpty()) return None
            if (kept.first().startMs < SHORTEST_MS) {
                kept[0] = kept[0].copy(startMs = 0)
            } else {
                kept.add(0, Chapter(0, null))
            }
            return if (kept.size < 2) None else Chapters(kept, durationMs)
        }

        private fun name(title: String?): String? {
            // A name in an encoding the reader did not expect comes out as these.
            if (title == null || title.any { it == '\uFFFD' || it == '\u0000' }) return null
            val tidy = title.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(LONGEST_TITLE)
            return tidy.takeIf { it.isNotEmpty() && !NO_NAME.matches(it) }
        }
    }
}

/** The chapters Media3 found itself: Nero `chpl` and QuickTime chapter tracks in mp4 and mov. */
fun chaptersIn(formats: List<Format>): List<Chapter> {
    for (format in formats) {
        val metadata = format.metadata ?: continue
        val found = (0 until metadata.length()).mapNotNull { metadata.get(it) as? MediaChapter }
            .filter { !it.isHidden && it.startTimeMs != C.TIME_UNSET }
            .map { Chapter(it.startTimeMs, it.title?.value) }
        if (found.isNotEmpty()) return found
    }
    return emptyList()
}
