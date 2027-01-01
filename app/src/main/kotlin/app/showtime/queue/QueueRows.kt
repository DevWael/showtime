package app.showtime.queue

import app.showtime.core.data.QueueRepository
import app.showtime.core.data.TakenOff
import app.showtime.core.data.VideoStore
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.Video
import app.showtime.core.model.VolumeKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** One line of the list. [removed] means it was just taken off: its place is kept for a while, for Undo. */
data class QueueRow(val entryId: Long, val video: Video, val removed: Boolean = false)

/** Puts [fresh], what is really in the list, together with the places kept for Undo. */
internal fun withKeptPlaces(shown: List<QueueRow>, fresh: List<QueueEntry>): List<QueueRow> {
    val result = fresh.mapTo(mutableListOf()) { QueueRow(it.entryId, it.video) }
    val there = fresh.mapTo(HashSet()) { it.entryId }
    shown.forEachIndexed { i, row ->
        if (!row.removed || row.entryId in there) return@forEachIndexed
        // Behind the nearest neighbour above it that is still here.
        val above = shown.subList(0, i).asReversed().firstNotNullOfOrNull { before ->
            result.indexOfFirst { it.entryId == before.entryId }.takeIf { it >= 0 }
        }
        result.add(if (above == null) 0 else above + 1, row)
    }
    return result
}

/**
 * The list on screen. Every tap shows at once; the changes go to [queue] one after another in the order of the taps.
 * While some are still on their way, what comes back from the store is old and is left until they are through.
 */
internal class QueueRows(
    private val queue: QueueRepository,
    private val videos: VideoStore,
    /** For changes: these go on when the panel closes. */
    private val appScope: CoroutineScope,
    /** As long as the list is on screen. */
    private val scope: CoroutineScope,
    private val undoMs: Long = UNDO_MS,
) {
    private val shown = MutableStateFlow(queue.entries.value.map { QueueRow(it.entryId, it.video) })
    val rows: StateFlow<List<QueueRow>> = shown.asStateFlow()

    private val waiting = MutableStateFlow(0)
    private val order = Mutex()
    private val timers = HashMap<Long, Job>()
    private var starting = false

    init {
        scope.launch {
            // Looked up afresh: a tap may have come in since this was sent.
            combine(queue.entries, waiting) { _, _ -> }.collect {
                if (waiting.value == 0) shown.update { withKeptPlaces(it, queue.entries.value) }
            }
        }
        scope.launch {
            // A film deleted meanwhile cannot come back.
            videos.observe().map { list -> list.mapTo(HashSet()) { it.id } }.distinctUntilChanged().collect { ids ->
                shown.update { list -> list.filterNot { it.removed && it.video.id !in ids } }
            }
        }
    }

    private fun here() = shown.value.filter { !it.removed }

    private fun change(f: suspend () -> Unit) {
        waiting.update { it + 1 }
        appScope.launch {
            try {
                order.withLock {
                    f()
                    // Until the store shows it, so that the list does not jump back for a moment.
                    withTimeoutOrNull(500) {
                        combine(queue.entries, waiting) { list, count ->
                            count > 1 || list.map { it.entryId } == here().map { it.entryId }
                        }.first { it }
                    }
                }
            } finally {
                waiting.update { it - 1 }
            }
        }
    }

    fun remove(entryId: Long) {
        if (here().none { it.entryId == entryId }) return
        shown.update { list -> list.map { if (it.entryId == entryId) it.copy(removed = true) else it } }
        timers.remove(entryId)?.cancel()
        timers[entryId] = scope.launch {
            delay(undoMs)
            shown.update { list -> list.filterNot { it.entryId == entryId && it.removed } }
            timers.remove(entryId)
        }
        change { queue.remove(entryId) }
    }

    fun undo(entryId: Long) {
        val row = shown.value.find { it.entryId == entryId && it.removed } ?: return
        timers.remove(entryId)?.cancel()
        shown.update { list -> list.map { if (it.entryId == entryId) it.copy(removed = false) else it } }
        // Its place among those which are here now, not among those of back then.
        val index = here().indexOfFirst { it.entryId == entryId }
        change {
            // The film itself may be gone by now.
            if (!queue.putBack(TakenOff(entryId, row.video.id, index))) {
                shown.update { list -> list.filterNot { it.entryId == entryId } }
            }
        }
    }

    fun move(entryId: Long, by: Int) {
        val list = here()
        val from = list.indexOfFirst { it.entryId == entryId }
        val to = from + by
        if (from < 0 || to !in list.indices) return
        shown.update { rows ->
            val moved = rows.toMutableList()
            val a = moved.indexOfFirst { it.entryId == entryId }
            val b = moved.indexOfFirst { it.entryId == list[to].entryId }
            val row = moved.removeAt(a)
            moved.add(b, row)
            moved
        }
        change { queue.move(entryId, to) }
    }

    /** Takes one film off and starts it. A second tap while this is going on does nothing. */
    fun play(entryId: Long, start: (Video) -> Unit) {
        val film = here().find { it.entryId == entryId }?.video ?: return
        startOnce { if (queue.remove(entryId) != null) start(film) }
    }

    /** From the first film that can play. */
    fun playAll(start: (Video) -> Unit) = startOnce { queue.takeNext()?.let { start(it.video) } }

    private fun startOnce(f: suspend () -> Unit) {
        if (starting) return
        starting = true
        appScope.launch {
            try {
                order.withLock { f() }
            } finally {
                starting = false
            }
        }
    }

    private companion object {
        const val UNDO_MS = 6_000L
    }
}

/** What the page says above the list. */
internal sealed interface QueueHeading {
    data class Films(val count: Int, val leftMs: Long) : QueueHeading

    /** Nothing in the list can play. [usb] and [sd]: on which kinds of drive the films are. */
    data class Out(val usb: Boolean, val sd: Boolean) : QueueHeading
}

internal fun heading(rows: List<QueueRow>): QueueHeading {
    val films = rows.filter { !it.removed }.map { it.video }
    val ready = films.filter { it.available }
    if (films.isNotEmpty() && ready.isEmpty()) {
        return QueueHeading.Out(
            usb = films.any { it.volumeKind != VolumeKind.SD },
            sd = films.any { it.volumeKind == VolumeKind.SD },
        )
    }
    return QueueHeading.Films(films.size, ready.sumOf { if (it.inProgress) it.durationMs - it.positionMs else it.durationMs })
}
