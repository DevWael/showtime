package app.showtime.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.updateAndGet
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Films that are left out of the library though their row is still there. A scan only ever hides. A drive that is being
 * pulled, a card with read errors or an index that starts afresh all look like films that are gone, and with a row go
 * the place reached, the watched mark and the entries in Up next.
 *
 * A film is shown again the moment it is seen anywhere. Its row may go when it was missing at [TIMES] separate
 * occasions and for [LONG_MS]: a car's clock can be years off, and a car can also stand still for a month. For
 * the same reason the time from one occasion to the next counts for no more than [GAP_MS].
 *
 * Kept in a small [file] of its own, by drive and path, as rows get new numbers.
 */
class HiddenFilms(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    /**
     * @param last the latest occasion, by the clock on the wall, and [waited] the time that counts up to then.
     * @param times at how many occasions. 0: only hidden, such as a film outside the folder we may see.
     * @param occasion the last one that counted.
     * @param notChosen Android does not show it while the viewer allows only some videos.
     */
    data class Mark(
        val last: Long = 0, val waited: Long = 0, val times: Int = 0, val occasion: String = "", val notChosen: Boolean = false,
    )

    private val marks = MutableStateFlow<Map<String, Map<String, Mark>>?>(null)
    private var written: Map<String, Map<String, Mark>>? = null

    /** By drive, then path. Null until [load] is done: then it is not known what to show. */
    val all: StateFlow<Map<String, Map<String, Mark>>?> = marks

    /** Not on the main thread. A file that cannot be read means that nothing is missing. */
    fun load() {
        val read = try {
            if (file.exists()) parse(file.readText()) else emptyMap()
        } catch (_: IOException) {
            emptyMap()
        } catch (_: JSONException) {
            emptyMap()
        }
        if (marks.compareAndSet(null, read)) synchronized(this) { written = read }
    }

    /** Not on the main thread. */
    @Synchronized
    fun save() {
        val now = marks.value ?: return
        if (now == written) return
        val half = File(file.path + ".new")
        try {
            file.parentFile?.mkdirs()
            half.writeText(text(now))
            if (half.renameTo(file)) written = now else half.delete()
        } catch (_: IOException) {
            // The unit is full. Counting starts later then.
            half.delete()
        }
    }

    fun isHidden(volumeId: String, path: String) = marks.value?.get(volumeId)?.containsKey(path) == true

    /** They are there. */
    fun seen(volumeId: String, paths: Collection<String>) = change(volumeId) { if (it.isEmpty()) it else it - paths.toSet() }

    /** Not to be shown, but nothing that speaks for their being gone. */
    fun hide(volumeId: String, paths: Collection<String>, notChosen: Boolean = false) =
        change(volumeId) { old -> old + paths.filter { it !in old }.associateWith { Mark(notChosen = notChosen) } }

    /** A complete look did not find them. Gives back the ones whose row may go now. */
    fun missed(volumeId: String, paths: Collection<String>, occasion: String): Set<String> {
        val now = clock()
        val marked = change(volumeId) { old ->
            old + paths.associateWith { path ->
                val m = old[path] ?: Mark()
                // A clock that was put back, or one that was not set yet last time, tells nothing about the time in between.
                val unclear = now < m.last || m.last < CLOCK_IS_SET
                when {
                    m.times > 0 && m.occasion == occasion -> if (unclear) m.copy(last = now, waited = 0) else m
                    else -> Mark(
                        last = now, waited = if (m.times == 0 || unclear) 0 else m.waited + (now - m.last).coerceAtMost(GAP_MS),
                        times = m.times + 1, occasion = occasion,
                    )
                }
            }
        }
        return paths.filterTo(HashSet()) { path -> marked[path]?.let { it.times >= TIMES && it.waited >= LONG_MS } == true }
    }

    /** Without the ones that have no row any more. */
    fun keepOnly(volumeId: String, paths: Set<String>) = change(volumeId) { old -> if (old.keys.all { it in paths }) old else old.filterKeys { it in paths } }

    /** Everything is allowed again. */
    fun showNotChosen() {
        marks.updateAndGet { all ->
            if (all == null || all.values.none { v -> v.values.any { it.notChosen } }) all
            else all.mapValues { (_, v) -> v.filterValues { !it.notChosen } }.filterValues { it.isNotEmpty() }
        }
    }

    private fun change(volumeId: String, by: (Map<String, Mark>) -> Map<String, Mark>): Map<String, Mark> {
        val after = marks.updateAndGet { all ->
            val old = all.orEmpty()[volumeId].orEmpty()
            val new = by(old)
            if (new == old) all else if (new.isEmpty()) all.orEmpty() - volumeId else all.orEmpty() + (volumeId to new)
        }
        return after.orEmpty()[volumeId].orEmpty()
    }

    private fun text(all: Map<String, Map<String, Mark>>) = JSONObject().apply {
        for ((volume, films) in all) put(volume, JSONObject().apply {
            for ((path, m) in films) put(path, JSONObject().apply {
                put("last", m.last).put("waited", m.waited).put("times", m.times).put("occasion", m.occasion).put("notChosen", m.notChosen)
            })
        })
    }.toString()

    private fun parse(text: String): Map<String, Map<String, Mark>> {
        val all = JSONObject(text)
        return all.keys().asSequence().associateWith { volume ->
            val films = all.getJSONObject(volume)
            films.keys().asSequence().associateWith { path ->
                films.getJSONObject(path).let {
                    Mark(it.getLong("last"), it.getLong("waited"), it.getInt("times"), it.getString("occasion"), it.getBoolean("notChosen"))
                }
            }
        }
    }

    companion object {
        const val TIMES = 5
        const val LONG_MS = 14L * 24 * 60 * 60 * 1000
        const val GAP_MS = 3L * 24 * 60 * 60 * 1000

        /** 1 January 2026. A unit that says it is earlier has not been told the time. */
        const val CLOCK_IS_SET = 1_767_225_600_000L
    }
}
