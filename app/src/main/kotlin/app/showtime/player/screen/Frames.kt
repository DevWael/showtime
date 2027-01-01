package app.showtime.player.screen

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pictures from the film for the places under the finger. One is made at a time and only the newest wish counts, so a slow
 * drive never piles up work. Nobody waits for it: what is not there yet is simply not shown.
 *
 * @param most how many are kept.
 * @param restMs the least time between two.
 */
class Frames(
    private val scope: CoroutineScope,
    private val most: Int,
    private val restMs: Long,
    private val load: suspend (ms: Long) -> Bitmap?,
) {
    /** By their place in the film. Compose sees every change. */
    private val ready = mutableStateMapOf<Long, Bitmap>()
    private val order = ArrayDeque<Long>()
    private val failed = HashSet<Long>()
    private val wishes = Channel<List<Long>>(Channel.CONFLATED)
    private var job: Job? = null

    operator fun get(ms: Long): Bitmap? = ready[ms]

    /** The most urgent first. Takes the place of every earlier wish. */
    fun want(places: List<Long>) {
        // No more than are kept, or the last would push out the first and it would never be done.
        wishes.trySend(places.take(most))
        if (job == null) job = scope.launch { work() }
    }

    fun stop() {
        job?.cancel()
        job = null
        do { val more = wishes.tryReceive().isSuccess } while (more)
    }

    fun clear() {
        stop()
        ready.clear()
        order.clear()
        failed.clear()
    }

    private suspend fun work() {
        var wanted = wishes.receive()
        while (true) {
            val next = wanted.firstOrNull { it !in ready && it !in failed }
            if (next == null) {
                wanted = wishes.receive()
                continue
            }
            val picture = withTimeoutOrNull(SLOWEST_MS) { load(next) }
            if (picture == null) failed += next else keep(next, picture)
            delay(restMs)
            wishes.tryReceive().getOrNull()?.let { wanted = it }
        }
    }

    private fun keep(ms: Long, picture: Bitmap) {
        ready[ms] = picture
        order += ms
        while (order.size > most) ready.remove(order.removeFirst())
    }

    private companion object {
        const val SLOWEST_MS = 3_000L
    }
}

/** The pictures along the top while dragging: every so many seconds one, about forty for a whole film. */
data class Strip(val stepMs: Long) {
    fun indexAt(ms: Long) = (ms + stepMs / 2) / stepMs
    fun placeOf(index: Long) = index * stepMs

    companion object {
        private val STEPS = longArrayOf(1, 2, 5, 10, 15, 20, 30, 60, 120, 180, 300, 600)
        fun of(durationMs: Long): Strip =
            Strip((STEPS.firstOrNull { it * 1_000 * 40 >= durationMs } ?: STEPS.last()) * 1_000)
    }
}
