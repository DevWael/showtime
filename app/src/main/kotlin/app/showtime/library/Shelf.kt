package app.showtime.library

import app.showtime.core.model.SortOrder
import app.showtime.core.model.Video
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import java.text.Collator

/** What stands on a shelf of the library. */
sealed interface ShelfItem {
    data class Film(val video: Video) : ShelfItem

    /** [path] is the whole way there, so two folders of one name stay apart. */
    data class Folder(val path: String, val videos: List<Video>) : ShelfItem {
        val name get() = folderName(path)
    }

    /** "Choose more videos", when Android only lets us see some. */
    data object ChooseMore : ShelfItem
}

fun List<Video>.sortedFor(sort: SortOrder): List<Video> {
    val names = Collator.getInstance()
    val byName = Comparator<Video> { a, b -> names.compare(a.title, b.title) }
    val order: Comparator<Video> = when (sort) {
        SortOrder.NEWEST -> compareByDescending { it.addedAt }
        SortOrder.OLDEST -> compareBy { it.addedAt }
        SortOrder.NAME -> byName
        SortOrder.LONGEST -> compareByDescending { it.durationMs }
        SortOrder.UNWATCHED_FIRST -> compareBy<Video> { it.watched }.thenByDescending { it.addedAt }
    }
    return sortedWith(order.then(byName).thenBy { it.id })
}

/** Folders first, then films. A folder with one video is that video. */
fun shelf(videos: List<Video>, sort: SortOrder, chooseMore: Boolean = false): List<ShelfItem> {
    val sorted = videos.sortedFor(sort)
    val (groups, single) = sorted.groupBy { it.folder }.entries.partition { it.key != null && it.value.size > 1 }
    val loose = single.flatMapTo(HashSet()) { it.value }
    val folders = groups.map { ShelfItem.Folder(it.key!!, it.value) }.let { list ->
        when (sort) {
            // The first film of each is the newest, oldest or longest one, so they stand in that order already.
            SortOrder.NEWEST, SortOrder.OLDEST, SortOrder.LONGEST -> list
            SortOrder.UNWATCHED_FIRST -> list.sortedBy { f -> f.videos.all { it.watched } }
            SortOrder.NAME -> list.sortedWith(compareBy(Collator.getInstance()) { it.name })
        }
    }
    return folders + sorted.filter { it in loose }.map { ShelfItem.Film(it) } +
        if (chooseMore) listOf(ShelfItem.ChooseMore) else emptyList()
}

/**
 * The drives with a tab: all that are in, then at most one that is out, the one [chosen] or seen last. Three tabs fit.
 * Four are drawn smaller: only for four drives that are in, or to keep the chosen one that is out.
 */
fun tabs(volumes: List<Volume>, chosen: String?): List<Volume> {
    val inNow = volumes.filter { it.mounted }.take(4)
    if (inNow.size >= 4) return inNow
    val out = volumes.filter { !it.mounted && it.videoCount > 0 }
    val one = out.find { it.id == chosen } ?: if (inNow.size == 3) null else out.maxByOrNull { it.lastSeenAt }
    return inNow + listOfNotNull(one)
}

/** The drive to open when none was asked for: the last one looked at, or the first with something on it. */
fun openingVolume(tabs: List<Volume>, chosen: String?): Volume? =
    tabs.find { it.id == chosen } ?: tabs.find { it.mounted && it.videoCount > 0 } ?: tabs.find { it.mounted } ?: tabs.firstOrNull()

/** 2 for the second USB drive that is in, 1 for the first or only one. */
fun numberOf(volume: Volume, volumes: List<Volume>): Int =
    if (!volume.mounted) 1 else volumes.filter { it.mounted && it.kind == volume.kind }.indexOfFirst { it.id == volume.id } + 1

/** What Home shows. */
data class HomeFilms(val big: Video, val cards: List<Video>)

/** The film to go on with, or else the newest one not seen yet, and the films to put below it. Null without films. */
fun homeFilms(films: List<Video>): HomeFilms? {
    val started = films.filter { it.inProgress && it.lastPlayedAt != null }.sortedByDescending { it.lastPlayedAt }
    val newest = films.sortedFor(SortOrder.NEWEST)
    val big = started.firstOrNull()
        ?: newest.find { it.available && !it.watched }
        ?: newest.find { it.available }
        ?: newest.find { !it.watched }
        ?: newest.firstOrNull()
        ?: return null
    // What can play now comes first.
    val (inNow, out) = (started + newest).distinctBy { it.id }.filter { it.id != big.id }.partition { it.available }
    fun List<Video>.unwatchedFirst() = sortedBy { it.watched }
    return HomeFilms(big, inNow.unwatchedFirst() + out.unwatchedFirst())
}

/** Drives to go on with while the big film's own is out. */
fun otherDrives(volumes: List<Volume>): List<Volume> = volumes.filter { it.mounted && it.videoCount > 0 }.take(2)

/** "Cosmos Laundromat" over two lines, broken where they come out most even. */
fun twoLines(title: String): String {
    val gaps = title.indices.filter { title[it] == ' ' }
    val at = gaps.minByOrNull { maxOf(it, title.length - it - 1) } ?: return title
    return title.substring(0, at) + "\n" + title.substring(at + 1)
}

