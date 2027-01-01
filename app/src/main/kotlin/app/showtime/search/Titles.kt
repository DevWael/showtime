package app.showtime.search

import app.showtime.core.model.Video

/** A film whose title has all the words, and where they stand in it. */
data class TitleHit(val video: Video, val marks: List<IntRange>)

internal object Titles {
    /** Titles that start with the words first, then those with films that can play, then as they came. */
    fun find(query: Query, films: List<Video>): List<TitleHit> = films
        .mapNotNull { film -> query.hits(film.title, starts = true)?.let { TitleHit(film, it) } }
        .sortedWith(compareBy({ !it.video.available }, { it.marks.firstOrNull()?.first != 0 }))

    /** The film whose title, or a part of it, is spelled most like this. Null when nothing comes near. */
    fun closest(typed: String, films: List<Video>): Video? {
        val asked = plainWords(typed.take(100), parts = false).map { it.text }
        val joined = asked.joinToString(" ")
        if (joined.length < 3) return null
        val atMost = (joined.length / 3).coerceAtLeast(1)
        return films
            .mapNotNull { film -> distance(asked.size, joined, film.title).takeIf { it <= atMost }?.let { film to it } }
            .minWithOrNull(compareBy({ it.second }, { !it.first.available }))
            ?.first
    }

    private fun distance(count: Int, asked: String, title: String): Int {
        val words = plainWords(title, parts = false).map { it.text }
        // "cosmso" is near "Cosmos Laundromat", and "sun set" is near "Sunset".
        val sizes = (count - 1).coerceAtLeast(1)..count + 1
        val pieces = sizes.flatMap { size -> words.windowed(size).map { it.joinToString(" ") } } + words.joinToString(" ")
        return pieces.minOfOrNull { edits(asked, it) } ?: Int.MAX_VALUE
    }

    /** Letters to add, leave out or change, or neighbours to swap, to make one word out of the other. */
    fun edits(a: String, b: String): Int {
        var before = IntArray(b.length + 1)
        var last = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val now = IntArray(b.length + 1)
            now[0] = i
            for (j in 1..b.length) {
                val same = a[i - 1] == b[j - 1]
                now[j] = minOf(last[j] + 1, now[j - 1] + 1, last[j - 1] + if (same) 0 else 1)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    now[j] = minOf(now[j], before[j - 2] + 1)
                }
            }
            before = last
            last = now
        }
        return last[b.length]
    }
}
