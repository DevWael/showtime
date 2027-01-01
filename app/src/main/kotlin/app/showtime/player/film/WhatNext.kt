package app.showtime.player.film

import app.showtime.core.data.nextPlayable
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.RepeatMode
import app.showtime.core.model.Video

/** What happens when a film is over. */
sealed interface WhatNext {
    /** The same film from the start. */
    data object Again : WhatNext

    /** [byItself] false means it waits for a tap. */
    data class Film(val video: Video, val byItself: Boolean) : WhatNext
    data object Nothing : WhatNext
}

/** With "repeat all" a film goes to the end of the list when it is done, so the list goes round. */
fun whatNext(repeat: RepeatMode, oneAfterAnother: Boolean, waiting: List<QueueEntry>, ended: Video): WhatNext {
    if (repeat == RepeatMode.ONE) return WhatNext.Again
    val next = waiting.nextPlayable?.video ?: ended.takeIf { repeat == RepeatMode.ALL && it.available }
    return if (next == null) WhatNext.Nothing else WhatNext.Film(next, oneAfterAnother)
}

object Places {
    /** So near the end, nobody wants to carry on from there. */
    const val END_MS = 10_000L

    fun nearEnd(positionMs: Long, durationMs: Long) = durationMs > 0 && positionMs >= durationMs - minOf(END_MS, durationMs / 10)

    /** Where a film starts. [asked] comes from a search or from "start over". */
    fun start(asked: Long?, video: Video): Long = when {
        asked != null -> if (video.durationMs > 0) asked.coerceIn(0, (video.durationMs - 1_000).coerceAtLeast(0)) else asked.coerceAtLeast(0)
        video.watched || nearEnd(video.positionMs, video.durationMs) -> 0
        else -> video.positionMs.coerceAtLeast(0)
    }
}
