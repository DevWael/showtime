package app.showtime.core.data

import app.showtime.core.device.NothingGoing
import app.showtime.core.model.QueueEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn

/** An entry that left the list, with its old place, so Undo can put it back. */
data class TakenOff(val entryId: Long, val videoId: Long, val index: Int)

/** The new entry and its place, counted from 0. "Plays third" is index 2. */
data class AddedToQueue(val entryId: Long, val index: Int) {
    /** The film was removed in the meantime, so nothing was added. */
    val gone: Boolean get() = this == GONE

    companion object {
        val GONE = AddedToQueue(0, -1)
    }
}

/**
 * Up next. It outlives the app. A film may be in it twice.
 *
 * Entries of hidden films ([HiddenFilmPaths]) stay stored and are in none of what is given back here: places count the
 * entries that are shown. They come back where they were. [clear] and [replaceAll] take them off too, since someone who
 * empties the list does not expect films in it later.
 */
interface QueueRepository {
    val entries: StateFlow<List<QueueEntry>>

    /** [AddedToQueue.GONE] when the film is no longer there. */
    suspend fun add(videoId: Long): AddedToQueue
    suspend fun addAt(videoId: Long, index: Int): AddedToQueue

    /** Undo an add with this too. Null when it was not there. */
    suspend fun remove(entryId: Long): TakenOff?

    /** Undo for [remove]: the same entry, in its old place. False when the film itself is gone by now. */
    suspend fun putBack(taken: TakenOff): Boolean

    /** [toIndex] is the place it should have afterwards. */
    suspend fun move(entryId: Long, toIndex: Int)

    /** Films that are no longer there are left out. */
    suspend fun replaceAll(videoIds: List<Long>)
    suspend fun clear()

    /**
     * Plays several films one after another and loses nothing: gives back the first of [videoIds] to play now, puts the
     * others at the front in that order, and keeps what was in the list behind them. A film that was in the list already
     * moves, so it is in there once, and the one to play now is not in there. Films that are gone or on a missing drive
     * are left out. Null when there is none to play.
     */
    suspend fun playAll(videoIds: List<Long>): Long?

    /** Takes the next film that can play off the list. Films on a missing drive are passed over and stay. */
    suspend fun takeNext(): QueueEntry?
}

/** The film [QueueRepository.takeNext] would give. */
val List<QueueEntry>.nextPlayable: QueueEntry? get() = firstOrNull { it.video.available }

class RoomQueueRepository(
    private val dao: QueueDao,
    scope: CoroutineScope,
    private val hidden: HiddenFilmPaths = NothingHidden,
    private val going: StateFlow<Set<String>> = NothingGoing,
) : QueueRepository {
    override val entries: StateFlow<List<QueueEntry>> = combine(dao.observe(), hidden.filterNotNull(), going) { rows, away, out ->
        rows.filterNot { away.hides(it.video) }.map { QueueEntry(it.entryId, it.video.toVideo(out)) }
    }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** What stood before an entry that was taken off, hidden or not. Only as long as an undo can take. */
    private val stoodAfter = object : LinkedHashMap<Long, Long?>() {
        override fun removeEldestEntry(eldest: Map.Entry<Long, Long?>) = size > 30
    }

    /** The whole list for a change, and with it which entries are shown. */
    private suspend fun edit(change: suspend (rows: MutableList<QueueRow>, isShown: (QueueRow) -> Boolean) -> Unit) {
        val away = hidden.filterNotNull().first()
        dao.edit { rows ->
            val out = if (away.isEmpty()) emptySet() else dao.views().filter { away.hides(it.video) }.mapTo(HashSet()) { it.entryId }
            change(rows) { it.entryId !in out }
        }
    }

    /** Where in the whole list an entry goes that is to be number [index] of the shown ones: right after the one before it. */
    private fun MutableList<QueueRow>.placeFor(index: Int, isShown: (QueueRow) -> Boolean): Int {
        val shown = indices.filter { isShown(this[it]) }
        return if (index >= shown.size) size else if (index <= 0) 0 else shown[index - 1] + 1
    }

    override suspend fun add(videoId: Long) = addAt(videoId, Int.MAX_VALUE)

    override suspend fun addAt(videoId: Long, index: Int): AddedToQueue {
        var added = AddedToQueue.GONE
        edit { rows, isShown ->
            if (!dao.hasVideo(videoId)) return@edit
            val at = index.coerceIn(0, rows.count(isShown))
            val id = dao.insert(QueueRow(videoId = videoId, position = 0))
            rows.add(rows.placeFor(at, isShown), QueueRow(id, videoId, 0))
            added = AddedToQueue(id, at)
        }
        return added
    }

    override suspend fun remove(entryId: Long): TakenOff? {
        var taken: TakenOff? = null
        edit { rows, isShown ->
            val at = rows.indexOfFirst { it.entryId == entryId }
            if (at < 0) return@edit
            val index = rows.take(at).count(isShown)
            synchronized(stoodAfter) { stoodAfter[entryId] = rows.getOrNull(at - 1)?.entryId }
            taken = rows.removeAt(at).let { TakenOff(it.entryId, it.videoId, index) }
        }
        return taken
    }

    override suspend fun putBack(taken: TakenOff): Boolean {
        var there = false
        edit { rows, isShown ->
            there = dao.hasVideo(taken.videoId)
            if (there && rows.none { it.entryId == taken.entryId }) {
                // Among hidden ones there is more than one place with this number. The old one, if it is one of them.
                val before = synchronized(stoodAfter) { stoodAfter.remove(taken.entryId) }
                val old = rows.indexOfFirst { it.entryId == before } + 1
                val at = if (old > 0 && rows.take(old).count(isShown) == taken.index) old else rows.placeFor(taken.index, isShown)
                rows.add(at, QueueRow(taken.entryId, taken.videoId, 0))
            }
        }
        return there
    }

    override suspend fun move(entryId: Long, toIndex: Int) = edit { rows, isShown ->
        val from = rows.indexOfFirst { it.entryId == entryId }
        // Where it is already: then nothing moves, and no hidden one either.
        if (from >= 0 && rows.take(from).count(isShown) != toIndex) {
            val row = rows.removeAt(from)
            rows.add(rows.placeFor(toIndex, isShown), row)
        }
    }

    override suspend fun replaceAll(videoIds: List<Long>) = dao.edit { rows ->
        rows.clear()
        videoIds.filter { dao.hasVideo(it) }.forEachIndexed { i, id -> rows.add(QueueRow(dao.insert(QueueRow(videoId = id, position = i)), id, i)) }
    }

    override suspend fun playAll(videoIds: List<Long>): Long? {
        var first: Long? = null
        val away = hidden.filterNotNull().first()
        dao.edit { rows ->
            val films = videoIds.distinct().filter { id -> dao.film(id)?.let { it.canPlay(going.value) && !away.hides(it) } == true }
            first = films.firstOrNull() ?: return@edit
            val before = rows.associateBy { it.videoId }
            rows.removeAll { it.videoId in films }
            rows.addAll(0, films.drop(1).map { id -> before[id] ?: QueueRow(dao.insert(QueueRow(videoId = id, position = 0)), id, 0) })
        }
        return first
    }

    override suspend fun clear() = dao.clear()

    override suspend fun takeNext(): QueueEntry? {
        var next: QueueEntry? = null
        val away = hidden.filterNotNull().first()
        dao.edit { rows ->
            val view = dao.views().firstOrNull { it.video.canPlay(going.value) && !away.hides(it.video) } ?: return@edit
            rows.removeAll { it.entryId == view.entryId }
            next = QueueEntry(view.entryId, view.video.toVideo(going.value))
        }
        return next
    }
}
