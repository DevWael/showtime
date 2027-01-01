package app.showtime.library

import androidx.compose.ui.unit.dp
import app.showtime.core.model.SortOrder
import app.showtime.core.model.Video
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import app.showtime.testing.Samples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfTest {
    private fun film(id: Long, folder: String? = null, added: Long = id, title: String = "Film $id", watched: Boolean = false, ms: Long = id) =
        Samples.spring.copy(id = id, folder = folder, addedAt = added, title = title, watched = watched, durationMs = ms)

    private fun names(items: List<ShelfItem>) = items.map {
        when (it) {
            is ShelfItem.Film -> "${it.video.id}"
            is ShelfItem.Folder -> "${it.path}:${it.videos.map(Video::id)}"
            ShelfItem.ChooseMore -> "more"
        }
    }

    private val films = listOf(film(1), film(2, "A/Alps"), film(3, "A/Alps"), film(4, "B/Alps"), film(5, "B/Alps"), film(6, "Alone"), film(7))

    @Test
    fun foldersOfOneNameStayApartAndASingleFilmIsItself() {
        assertEquals(listOf("B/Alps:[5, 4]", "A/Alps:[3, 2]", "7", "6", "1"), names(shelf(films, SortOrder.NEWEST)))
        assertEquals("Alps", (shelf(films, SortOrder.NEWEST)[0] as ShelfItem.Folder).name)
        assertEquals(listOf("A/Alps:[2, 3]", "B/Alps:[4, 5]", "1", "6", "7"), names(shelf(films, SortOrder.OLDEST)))
        assertEquals("more", names(shelf(films, SortOrder.NEWEST, chooseMore = true)).last())
    }

    @Test
    fun orders() {
        val list = listOf(film(1, title = "éclair", ms = 5), film(2, title = "Zoo", watched = true, ms = 9), film(3, title = "apple", ms = 1))
        fun ids(sort: SortOrder) = list.sortedFor(sort).map { it.id }
        assertEquals(listOf(3L, 1L, 2L), ids(SortOrder.NAME))
        assertEquals(listOf(2L, 1L, 3L), ids(SortOrder.LONGEST))
        assertEquals(listOf(3L, 1L, 2L), ids(SortOrder.UNWATCHED_FIRST))
    }

    private fun drive(id: String, mounted: Boolean = true, seen: Long = 0, count: Int = 5, kind: VolumeKind = VolumeKind.USB) =
        Volume(id, kind, mounted, 0, 0, count, seen)

    private val tablet = drive("tablet", kind = VolumeKind.TABLET)

    @Test
    fun atMostOneTabForADriveThatIsOut() {
        val many = listOf(drive("a", false, 10), drive("b", false, 30), drive("c", false, 20), drive("empty", false, 99, count = 0), tablet)
        assertEquals(listOf("tablet", "b"), tabs(many, null).map { it.id })
        // The one that is open stays, also when another was seen later.
        assertEquals(listOf("tablet", "a"), tabs(many, "a").map { it.id })
        val three = listOf(drive("u"), drive("s", kind = VolumeKind.SD), tablet, drive("b", false, 30))
        assertEquals(listOf("u", "s", "tablet"), tabs(three, null).map { it.id })
        // There is room for a fourth, and the page does not jump to another drive.
        assertEquals(listOf("u", "s", "tablet", "b"), tabs(three, "b").map { it.id })
        assertEquals(listOf("u", "s", "tablet", "v"), tabs(three + drive("v"), "b").map { it.id })
    }

    @Test
    fun whichDriveOpens() {
        val list = listOf(drive("u", count = 0), tablet, drive("b", false))
        assertEquals("tablet", openingVolume(list, null)?.id)
        assertEquals("b", openingVolume(list, "b")?.id)
        assertEquals("tablet", openingVolume(list, "gone")?.id)
        assertNull(openingVolume(emptyList(), "b"))
    }

    @Test
    fun twoDrivesOfOneKindGetNumbers() {
        val list = listOf(drive("a", mounted = false), drive("b"), drive("c"), tablet)
        assertEquals(listOf(1, 1, 2, 1), list.map { numberOf(it, list) })
    }

    @Test
    fun homeGoesOnWithTheFilmPlayedLast() {
        val started = film(1).copy(positionMs = 1, lastPlayedAt = 50)
        val later = film(2).copy(positionMs = 1, lastPlayedAt = 90)
        val seen = film(3, watched = true).copy(lastPlayedAt = 99)
        val home = homeFilms(listOf(started, later, seen, film(9), film(8)))!!
        assertEquals(2, home.big.id)
        assertEquals(listOf(1L, 9L, 8L, 3L), home.cards.map { it.id })
    }

    @Test
    fun homeWithoutAFilmStarted() {
        assertEquals(8, homeFilms(listOf(film(9, watched = true), film(8), film(7)))!!.big.id)
        assertEquals("all seen", 9, homeFilms(listOf(film(9, watched = true), film(7, watched = true)))!!.big.id)
        // A newer one that cannot play now.
        assertEquals(7, homeFilms(listOf(film(8).copy(available = false), film(7)))!!.big.id)
        assertNull(homeFilms(emptyList()))
    }

    @Test
    fun filmsThatCanPlayComeFirst() {
        val out = film(1).copy(available = false, positionMs = 1, lastPlayedAt = 9)
        val home = homeFilms(listOf(out, film(2).copy(available = false, positionMs = 1, lastPlayedAt = 8), film(3)))!!
        assertEquals("the last one played stays", 1, home.big.id)
        assertEquals(listOf(3L, 2L), home.cards.map { it.id })
    }

    @Test
    fun onlyDrivesWithVideosAreOffered() {
        assertEquals(emptyList<Volume>(), otherDrives(listOf(drive("a", false), drive("b", count = 0))))
        assertEquals(listOf("c", "d"), otherDrives(listOf(drive("a", false), drive("c"), drive("d"), drive("e"))).map { it.id })
    }

    @Test
    fun titlesBreakInTheMiddle() {
        assertEquals("Cosmos\nLaundromat", twoLines("Cosmos Laundromat"))
        assertEquals("Snow forest above the\nvillage, second flight", twoLines(Samples.forest.title))
        assertEquals("Sintel", twoLines("Sintel"))
    }

    @Test
    fun theShelfAsDrawn() {
        val large = fitShelf(992.dp, 580.dp, compact = false)
        assertEquals(listOf(3, 2), listOf(large.columns, large.rows))
        assertEquals(listOf(314.dp, 177.dp, 455.dp), listOf(large.card, large.picture, large.pageColumn))
        val small = fitShelf(768.dp, 488.dp, compact = true)
        assertEquals(listOf(3, 2), listOf(small.columns, small.rows))
        // Whatever the screen, the cards stay on it.
        for (w in 700..1800 step 37) for (h in 450..1000 step 29) {
            val fit = fitShelf(w.dp, h.dp, compact = false)
            assertTrue("$w x $h", fit.cardHeight * fit.rows + fit.gap * (fit.rows - 1) <= h.dp || fit.rows == 1)
            assertTrue("$w x $h", fit.card * fit.columns + fit.gap * (fit.columns - 1) <= w.dp)
        }
    }
}
