package app.showtime.core.data

import app.showtime.core.model.QueueEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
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

/** Up next. It outlives the app. A film may be in it twice. */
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

class RoomQueueRepository(private val dao: QueueDao, scope: CoroutineScope) : QueueRepository {
    override val entries: StateFlow<List<QueueEntry>> = dao.observe()
        .map { rows -> rows.map { QueueEntry(it.entryId, it.video.toVideo()) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override suspend fun add(videoId: Long) = addAt(videoId, Int.MAX_VALUE)

    override suspend fun addAt(videoId: Long, index: Int): AddedToQueue {
        var added = AddedToQueue.GONE
        dao.edit { rows ->
            if (!dao.hasVideo(videoId)) return@edit
            val at = index.coerceIn(0, rows.size)
            val id = dao.insert(QueueRow(videoId = videoId, position = at))
            rows.add(at, QueueRow(id, videoId, at))
            added = AddedToQueue(id, at)
        }
        return added
    }

    override suspend fun remove(entryId: Long): TakenOff? {
        var taken: TakenOff? = null
        dao.edit { rows ->
            val at = rows.indexOfFirst { it.entryId == entryId }
            if (at >= 0) taken = rows.removeAt(at).let { TakenOff(it.entryId, it.videoId, at) }
        }
        return taken
    }

    override suspend fun putBack(taken: TakenOff): Boolean {
        var there = false
        dao.edit { rows ->
            there = dao.hasVideo(taken.videoId)
            if (there && rows.none { it.entryId == taken.entryId }) {
                val at = taken.index.coerceIn(0, rows.size)
                rows.add(at, QueueRow(taken.entryId, taken.videoId, at))
            }
        }
        return there
    }

    override suspend fun move(entryId: Long, toIndex: Int) = dao.edit { rows ->
        val from = rows.indexOfFirst { it.entryId == entryId }
        if (from >= 0) {
            val row = rows.removeAt(from)
            rows.add(toIndex.coerceIn(0, rows.size), row)
        }
    }

    override suspend fun replaceAll(videoIds: List<Long>) = dao.edit { rows ->
        rows.clear()
        videoIds.filter { dao.hasVideo(it) }.forEachIndexed { i, id -> rows.add(QueueRow(dao.insert(QueueRow(videoId = id, position = i)), id, i)) }
    }

    override suspend fun playAll(videoIds: List<Long>): Long? {
        var first: Long? = null
        dao.edit { rows ->
            val films = videoIds.distinct().filter { dao.canPlay(it) }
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
        dao.edit { rows ->
            val view = dao.views().firstOrNull { it.video.mounted } ?: return@edit
            rows.removeAll { it.entryId == view.entryId }
            next = QueueEntry(view.entryId, view.video.toVideo())
        }
        return next
    }
}
