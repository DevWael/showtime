package app.showtime.library

import android.app.Application
import android.content.Intent
import app.showtime.core.data.RoomQueueRepository
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.ScanState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val USB = "1234-ABCD"
private const val ID = "1234-abcd"
private const val DAY = 24L * 60 * 60 * 1000

/** A scan hides what it does not find. Rows go late, and only when much speaks for it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 36])
class MissingTest {
    private val unit = TestUnit()
    private val library get() = unit.library

    @After
    fun close() {
        unit.close()
        film.delete()
    }

    private fun withFolder(vararg films: String, at: java.io.File = java.io.File("/storage/$USB")): Unit = runBlocking {
        val picker = android.content.ComponentName("com.android.documentsui", "com.android.documentsui.Picker")
        shadowOf(unit.app.packageManager).apply {
            addActivityIfNotPresent(picker)
            addIntentFilterForActivity(
                picker,
                android.content.IntentFilter(Intent.ACTION_OPEN_DOCUMENT_TREE).apply { addCategory(Intent.CATEGORY_DEFAULT) },
            )
        }
        unit.put(USB, at = at)
        unit.documents.files += films.flatMap { f -> listOfNotNull(f.substringBeforeLast('/', "").ifEmpty { null }?.let { "$USB:$it/" }, "$USB:$f") }.distinct()
        library.start()
        unit.await("the question") { library.scan.value is ScanState.NeedsFolder }
        open("")
        assertEquals(films.toSet(), unit.shown(ID))
    }

    private fun open(folder: String) = runBlocking {
        library.useFolder(ID, TestUnit.tree("$USB:$folder"))
        unit.scan()
    }

    private fun withIndex(vararg films: String, more: Int = 0) {
        for (film in films) unit.video(BUILT_IN, film)
        library.start()
        unit.await("all films") { library.scan.value == ScanState.Done && unit.shown(BUILT_IN).size == films.size + more }
    }

    /** More than any waiting time of the library, and another look. */
    private fun lookLater(times: Int = 1) = repeat(times) {
        unit.later += 60_000
        unit.scan()
    }

    /** As in a real week: the app is closed, days go by, and someone opens it again. */
    private fun nextTime(days: Int) {
        unit.today += days * DAY
        unit.restart()
        lookLater()
    }

    // ---- What was reproduced

    @Test
    fun aFolderThatListsEmptyForAWhileComesBackWhole() = runBlocking {
        withFolder("A/a.mp4", "A/b.mp4", "c.mp4")
        val a = unit.find("A/a.mp4")!!
        unit.store.savePosition(a.id, 9_000)
        val queue = RoomQueueRepository(unit.db.queue(), unit.scope)
        queue.add(a.id)
        unit.documents.broken += "$USB:A"
        lookLater(3)
        assertEquals("out of sight at once", setOf("c.mp4"), unit.shown(ID))
        unit.await("the tab counts the same") { library.volumes.value.first { it.id == ID }.videoCount == 1 }
        assertEquals(3, unit.paths(ID).size)
        unit.documents.broken.clear()
        unit.scan()
        assertEquals(3, unit.shown(ID).size)
        assertEquals(9_000, library.videos(ID).first().first { it.id == a.id }.positionMs)
        assertEquals(listOf(a.id), unit.db.queue().rows().map { it.videoId })
    }

    @Test
    fun aGrantThatIsTakenBackOnlyHides() = runBlocking {
        withFolder("A/a.mp4", "c.mp4")
        unit.media.volumes += ID
        unit.video(ID, "other.mp4")
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        unit.app.contentResolver.releasePersistableUriPermission(TestUnit.tree("$USB:"), flags)
        repeat(7) { nextTime(days = 10) }
        assertEquals(setOf("other.mp4"), unit.shown(ID))
        assertEquals("never an occasion", setOf("A/a.mp4", "c.mp4", "other.mp4"), unit.paths(ID))
        open("")
        assertEquals(3, unit.shown(ID).size)
    }

    @Test
    fun aSmallerGrantOnlyHides() = runBlocking {
        withFolder("A/a.mp4", "B/b.mp4", "c.mp4")
        unit.media.volumes += ID
        unit.video(ID, "other.mp4")
        open("A")
        repeat(7) { nextTime(days = 10) }
        assertEquals(setOf("A/a.mp4", "other.mp4"), unit.shown(ID))
        assertEquals(4, unit.paths(ID).size)
        open("")
        assertEquals(4, unit.shown(ID).size)
    }

    @Test
    fun anEmptyIndexOfTheTabletOnlyHides() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        unit.store.savePosition(unit.find("a.mp4")!!.id, 5_000)
        unit.media.rows.clear()
        unit.media.scanning = BUILT_IN
        lookLater(3)
        assertEquals("not read yet", setOf("a.mp4", "b.mp4"), unit.shown(BUILT_IN))
        unit.media.scanning = null
        repeat(7) { nextTime(days = 10) }
        assertEquals("read, and empty", emptySet<String>(), unit.shown(BUILT_IN))
        assertEquals("never an occasion", setOf("a.mp4", "b.mp4"), unit.paths(BUILT_IN))
        // Read anew, with other numbers.
        unit.video(BUILT_IN, "a.mp4")
        lookLater()
        assertEquals(setOf("a.mp4"), unit.shown(BUILT_IN))
        assertEquals(5_000, unit.find("a.mp4")!!.positionMs)
        unit.video(BUILT_IN, "b.mp4")
        unit.scan()
        assertEquals(2, unit.shown(BUILT_IN).size)
    }

    @Test
    fun deletingWhileTheIndexIsEmptyErasesNothing() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        val a = unit.find("a.mp4")!!.id
        unit.media.rows.clear()
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertEquals(2, unit.paths(BUILT_IN).size)
        assertEquals(2, unit.shown(BUILT_IN).size)

        // Made anew: the same file under another number. It is found by its place, and Android asks.
        val row = unit.video(BUILT_IN, "a.mp4")
        val asks = library.delete(a)
        assertTrue("$asks", if (TestUnit.newDelete) asks is DeleteResult.NeedsConsent else asks == DeleteResult.NeedsPermission)
        assertTrue(unit.find("a.mp4")!!.uri.endsWith("/${row.id}"))
        // No, thank you. And then the index is made anew once more.
        library.keep(a)
        unit.media.rows.clear()
        unit.video(BUILT_IN, "b.mp4")
        assertEquals("it is not there, and we did not erase it", DeleteResult.NotThere, library.delete(a))
        assertEquals(setOf("b.mp4"), unit.shown(BUILT_IN))
        assertEquals(setOf("a.mp4", "b.mp4"), unit.paths(BUILT_IN))
    }

    @Test
    fun seenInALookThatWasNotCompleteIsSeen() = runBlocking {
        withFolder("A/a.mp4", "B/b.mp4", "c.mp4")
        unit.documents.broken += "$USB:A"
        lookLater()
        repeat(3) { nextTime(days = 10) }
        assertEquals(setOf("B/b.mp4", "c.mp4"), unit.shown(ID))
        // Now it is there, and another folder cannot be read.
        unit.documents.broken.clear()
        unit.documents.refused += "$USB:B"
        unit.scan()
        assertEquals(3, unit.shown(ID).size)
        // So everything starts over.
        unit.documents.refused.clear()
        unit.documents.broken += "$USB:A"
        repeat(3) { nextTime(days = 10) }
        assertEquals(3, unit.paths(ID).size)
    }

    @Test
    fun anEmptiedFolderShowsNoFilms() = runBlocking {
        withFolder("A/a.mp4", "c.mp4")
        open("A")
        assertEquals(setOf("A/a.mp4"), unit.shown(ID))
        unit.documents.files -= "$USB:A/a.mp4"
        unit.scan()
        assertEquals("one empty look means nothing", setOf("A/a.mp4"), unit.shown(ID))
        unit.await("the second look comes by itself") { unit.shown(ID).isEmpty() }
        repeat(7) { nextTime(days = 10) }
        assertEquals("never an occasion", 2, unit.paths(ID).size)
        // When the folder itself is not there, the drive is the more likely one to be missing.
        unit.documents.files += "$USB:A/a.mp4"
        unit.scan()
        assertEquals(setOf("A/a.mp4"), unit.shown(ID))
        unit.documents.files -= listOf("$USB:A/a.mp4", "$USB:A/")
        lookLater(3)
        assertEquals(setOf("A/a.mp4"), unit.shown(ID))
    }

    @Test
    fun theLastFilmOfAStickGoesOutOfSightToo() = runBlocking {
        withFolder("a.mp4")
        unit.documents.files.clear()
        lookLater(2)
        assertEquals(emptySet<String>(), unit.shown(ID))
        assertEquals(setOf("a.mp4"), unit.paths(ID))
        unit.documents.files += "$USB:a.mp4"
        unit.scan()
        assertEquals(setOf("a.mp4"), unit.shown(ID))
    }

    @Test
    @Config(sdk = [29])
    fun anotherFileWithTheNumberOfThisFilmIsLeftAlone() = runBlocking {
        val film = java.io.File.createTempFile("film", ".mp4")
        val other = java.io.File.createTempFile("other", ".mp4")
        try {
            val before = unit.video(BUILT_IN, "a.mp4", "_data" to film.path)
            library.start()
            unit.await("the film") { unit.shown(BUILT_IN).size == 1 }
            // Android makes its index anew, and the library has not looked since.
            unit.media.rows.clear()
            unit.media.rows += FakeMediaProvider.Row(BUILT_IN, "/", "holiday.mp4", mapOf("_data" to other.path), number = before.id)
            unit.video(BUILT_IN, "a.mp4", "_data" to film.path)
            unit.allowDelete()
            assertEquals(DeleteResult.Deleted, library.delete(unit.find("a.mp4")!!.id))
            assertFalse("the film", film.exists())
            assertTrue("the other one", other.exists())
            assertEquals(listOf("holiday.mp4"), unit.media.rows.map { it.name })
        } finally {
            film.delete()
            other.delete()
        }
    }

    @Test
    @Config(sdk = [29])
    fun aNumberThatChangesHandsInTheLastMomentDeletesNothing() = runBlocking {
        val film = java.io.File.createTempFile("film", ".mp4")
        val other = java.io.File.createTempFile("other", ".mp4")
        try {
            val before = unit.video(BUILT_IN, "a.mp4", "_data" to film.path)
            library.start()
            unit.await("the film") { unit.shown(BUILT_IN).size == 1 }
            unit.allowDelete()
            unit.media.beforeDelete = {
                unit.media.rows.clear()
                unit.media.rows += FakeMediaProvider.Row(BUILT_IN, "/", "holiday.mp4", mapOf("_data" to other.path), number = before.id)
            }
            assertEquals(DeleteResult.Failed, library.delete(unit.find("a.mp4")!!.id))
            assertTrue(film.exists() && other.exists())
        } finally {
            film.delete()
            other.delete()
        }
    }

    @Test
    fun aFolderWithTheNameOfTheFilmStays() = runBlocking {
        withFolder("a.mp4", "b.mp4")
        val a = unit.find("a.mp4")!!.id
        unit.documents.files -= "$USB:a.mp4"
        unit.documents.files += listOf("$USB:a.mp4/", "$USB:a.mp4/photo.jpg")
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertTrue(unit.documents.files.containsAll(listOf("$USB:a.mp4/", "$USB:a.mp4/photo.jpg")))
        assertEquals(DeleteResult.Deleted, library.delete(unit.find("b.mp4")!!.id))
    }

    @Test
    fun withoutAWordOnWhereTheFileIsNothingIsDeleted() = runBlocking {
        unit.video(BUILT_IN, "a.mp4")
        library.start()
        unit.await("the film") { unit.shown(BUILT_IN).size == 1 }
        val a = unit.find("a.mp4")!!.id
        unit.allowDelete()
        unit.media.rows.replaceAll { FakeMediaProvider.Row(BUILT_IN, "/", "a.mp4", mapOf("relative_path" to null), number = it.id) }
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertEquals("and nobody is asked", 0, unit.media.deletes + unit.media.asked)
        assertEquals(setOf("a.mp4"), unit.paths(BUILT_IN))
    }

    @Test
    @Config(sdk = [36])
    fun anOldYesIsNotGoodForAnotherDelete() = runBlocking {
        unit.media.volumes += ID
        val row = unit.video(ID, "a.mp4")
        unit.video(ID, "b.mp4")
        unit.put(USB)
        library.start()
        unit.await("both") { unit.shown(ID).size == 2 }
        val a = unit.find("a.mp4")!!.id
        assertTrue(library.delete(a) is DeleteResult.NeedsConsent)
        // Yes, but the stick is pulled before anything happens.
        unit.pullOut(USB)
        unit.await("out") { library.volumes.value.first { it.id == ID }.mounted.not() }
        assertEquals(DeleteResult.Failed, library.delete(a))
        // Back in, and Android has not read it yet.
        unit.media.rows.clear()
        unit.plugIn(USB)
        unit.await("in") { library.volumes.value.first { it.id == ID }.mounted }
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertEquals(2, unit.paths(ID).size)
        unit.media.rows += row
        assertTrue("asked anew", library.delete(a) is DeleteResult.NeedsConsent)
    }

    @Test
    fun whatADriveOnItsWayOutShowsIsNotBelieved() = runBlocking {
        withFolder("A/a.mp4", "B/b.mp4", "c.mp4")
        unit.documents.broken += "$USB:B"
        // Android has taken it off its list, while the files of the first folder still answer.
        unit.documents.onAsk = { if (it == "$USB:B") unit.offTheList(USB) }
        unit.scan()
        assertEquals(3, unit.shown(ID).size)
    }

    @Test
    @Config(sdk = [29])
    fun aFileThatWouldNotGoIsNotDeleted() = runBlocking {
        val file = java.io.File.createTempFile("locked", ".mp4")
        unit.video(BUILT_IN, "a.mp4", "_data" to file.path)
        unit.video(BUILT_IN, "b.mp4")
        library.start()
        unit.await("both") { unit.shown(BUILT_IN).size == 2 }
        // Android 10 takes it off its list whatever became of the file.
        unit.allowDelete()
        unit.media.filesStay = true
        val a = unit.find("a.mp4")!!.id
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertEquals(2, unit.paths(BUILT_IN).size)
        file.delete()
        unit.video(BUILT_IN, "a.mp4", "_data" to file.path)
        unit.scan()
        assertEquals(DeleteResult.Deleted, library.delete(a))
    }

    // ---- The file has the last word

    private val film = java.io.File.createTempFile("film", ".mp4")

    /** Two films; the first has a real file. */
    private fun withFile(): Long {
        unit.video(BUILT_IN, "a.mp4", "_data" to film.path)
        withIndex("b.mp4", more = 1)
        return runBlocking { unit.find("a.mp4")!!.id }
    }

    private val both = setOf("a.mp4", "b.mp4")
    private fun toldToLookAgain() = film.path in org.robolectric.shadows.ShadowMediaScannerConnection.getSavedPaths()

    private fun staysShown() = runBlocking {
        assertTrue("the file is there", film.exists())
        assertEquals("at once", both, unit.shown(BUILT_IN))
        lookLater(3)
        assertEquals("and after the next looks", both, unit.shown(BUILT_IN))
        assertEquals(both, unit.paths(BUILT_IN))
    }

    @Test
    @Config(sdk = [29])
    fun without10sPermissionNothingIsTouched() = runBlocking {
        val a = withFile()
        // Even if Android would do it. It would only lose the film from its list.
        unit.media.allowDelete = true
        assertEquals(DeleteResult.NeedsPermission, library.delete(a))
        assertEquals(0, unit.media.deletes)
        library.keep(a)
        staysShown()
        unit.allowDelete()
        assertEquals(DeleteResult.Deleted, library.delete(a))
        assertFalse(film.exists())
        lookLater()
        assertEquals(setOf("b.mp4"), unit.paths(BUILT_IN))
    }

    @Test
    @Config(sdk = [29])
    fun aFilmThatAndroidOnlyDropsStaysShown() = runBlocking {
        val a = withFile()
        unit.allowDelete()
        unit.media.filesStay = true
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertTrue("dropped", unit.media.rows.none { it.name == "a.mp4" })
        unit.await("another look at the file") { toldToLookAgain() }
        staysShown()
        assertEquals("not listed, but there", DeleteResult.Failed, library.delete(a))
        staysShown()
        // Listed again. From then on Android's list counts as for any other film.
        val row = unit.video(BUILT_IN, "a.mp4", "_data" to film.path)
        lookLater()
        unit.media.rows -= row
        lookLater()
        assertEquals(setOf("b.mp4"), unit.shown(BUILT_IN))
    }

    @Test
    @Config(sdk = [29])
    fun aFilmThatIsGoneAfterAFailedDeleteIsNotHeld() = runBlocking {
        val a = withFile()
        unit.allowDelete()
        unit.media.filesStay = true
        assertEquals(DeleteResult.Failed, library.delete(a))
        film.delete()
        lookLater()
        assertEquals(setOf("b.mp4"), unit.shown(BUILT_IN))
    }

    @Test
    @Config(sdk = [29])
    fun aFileThatIsGoneIsDeletedWhateverAndroidSays() = runBlocking {
        val a = withFile()
        unit.allowDelete()
        unit.media.saysNo = true
        assertEquals(DeleteResult.Deleted, library.delete(a))
        assertFalse(film.exists())
        unit.await("it still lists it") { toldToLookAgain() }
    }

    @Test
    @Config(sdk = [29])
    fun aYesForOneFileIsCheckedToo() = runBlocking {
        val a = withFile()
        unit.allowDelete()
        unit.media.asksAlways = true
        assertTrue(library.delete(a) is DeleteResult.NeedsConsent)
        unit.media.allowDelete = true
        assertEquals(DeleteResult.Failed, library.delete(a))
        staysShown()
    }

    @Test
    @Config(sdk = [36])
    fun aYesAfterWhichTheFileIsStillThere() = runBlocking {
        val a = withFile()
        assertTrue(library.delete(a) is DeleteResult.NeedsConsent)
        unit.media.rows.removeIf { it.name == "a.mp4" }
        // The list changed, so a scan can come before the answer.
        lookLater()
        assertEquals(both, unit.shown(BUILT_IN))
        assertEquals(DeleteResult.Failed, library.delete(a))
        unit.await("another look at the file") { toldToLookAgain() }
        staysShown()
    }

    @Test
    @Config(sdk = [29])
    fun onAWriteProtectedDriveNobodyIsAsked() = runBlocking {
        unit.media.volumes += ID
        unit.video(ID, "a.mp4")
        unit.put(USB, state = android.os.Environment.MEDIA_MOUNTED_READ_ONLY)
        library.start()
        unit.await("the film") { unit.shown(ID).size == 1 }
        val a = unit.find("a.mp4")!!.id
        assertEquals(DeleteResult.Failed, library.delete(a))
        unit.allowDelete()
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertEquals(0, unit.media.deletes)
        unit.scan()
        assertEquals(setOf("a.mp4"), unit.shown(ID))
    }

    @Test
    @Config(sdk = [36])
    fun aFileOfAPickedFolderIsCheckedToo() = runBlocking {
        val stick = java.nio.file.Files.createTempDirectory("stick").toFile()
        withFolder("c.mp4", "d.mp4", at = stick)
        val file = java.io.File(stick, "c.mp4").apply { writeText("film") }
        unit.documents.deleteDoesNothing = true
        val c = unit.find("c.mp4")!!.id
        assertEquals(DeleteResult.Failed, library.delete(c))
        assertTrue(file.exists())
        assertEquals(setOf("c.mp4", "d.mp4"), unit.shown(ID))
        stick.deleteRecursively()
        Unit
    }

    @Test
    @Config(sdk = [36])
    fun aFilmThatIsNoLongerChosenIsNotHeld() = runBlocking {
        val tablet = java.nio.file.Files.createTempDirectory("tablet").toFile()
        unit.put("primary", primary = true, at = tablet)
        java.io.File(tablet, "a.mp4").writeText("film")
        withIndex("a.mp4", "b.mp4")
        val a = unit.find("a.mp4")!!.id
        unit.media.rows.removeIf { it.name == "a.mp4" }
        unit.deny()
        shadowOf(unit.app).grantPermissions(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        library.checkAccess()
        // Before a scan has noticed, and after.
        assertEquals(DeleteResult.Failed, library.delete(a))
        lookLater()
        assertEquals(setOf("b.mp4"), unit.shown(BUILT_IN))
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertEquals(setOf("b.mp4"), unit.shown(BUILT_IN))
        lookLater()
        assertEquals(setOf("b.mp4"), unit.shown(BUILT_IN))
        tablet.deleteRecursively()
        Unit
    }

    // ---- When a row goes

    @Test
    fun aFilmErasedElsewhereGoesInTheEnd() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        unit.media.rows.removeIf { it.name == "a.mp4" }
        lookLater()
        assertEquals("out of sight at the next look", setOf("b.mp4"), unit.shown(BUILT_IN))
        lookLater(6)
        unit.today += 2 * DAY
        lookLater(6)
        assertEquals("many looks, but one occasion", 2, unit.paths(BUILT_IN).size)
        repeat(4) { nextTime(days = 3) }
        assertEquals(2, unit.paths(BUILT_IN).size)
        nextTime(days = 3)
        assertEquals(setOf("b.mp4"), unit.paths(BUILT_IN))
        assertEquals(setOf("b.mp4"), unit.shown(BUILT_IN))
        assertFalse("nothing is left behind", "a.mp4" in unit.marks.readText())
    }

    @Test
    fun manyOccasionsInFewDaysAreNotEnough() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        unit.media.rows.removeIf { it.name == "a.mp4" }
        lookLater()
        repeat(8) { nextTime(days = 1) }
        assertEquals(2, unit.paths(BUILT_IN).size)
        nextTime(days = 3)
        assertEquals(2, unit.paths(BUILT_IN).size)
        nextTime(days = 3)
        assertEquals(setOf("b.mp4"), unit.paths(BUILT_IN))
    }

    @Test
    fun manyDaysAtFewOccasionsAreNotEnough() {
        // No gap is that long, so this is written by hand.
        unit.marks.parentFile!!.mkdirs()
        unit.marks.writeText("""{"v":{"a":{"last":${unit.today},"waited":${20 * DAY},"times":3,"occasion":"x","notChosen":false}}}""")
        val marks = HiddenFilms(unit.marks) { unit.today }.also { it.load() }
        assertEquals(emptySet<String>(), marks.missed("v", listOf("a"), "4"))
        assertEquals(setOf("a"), marks.missed("v", listOf("a"), "5"))
    }

    @Test
    fun aClockThatJumpsAheadDoesNotFillTheDays() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        unit.media.rows.removeIf { it.name == "a.mp4" }
        lookLater()
        repeat(6) { nextTime(days = 0) }
        nextTime(days = 4_000)
        nextTime(days = 2)
        assertEquals("5 days count", 2, unit.paths(BUILT_IN).size)
    }

    @Test
    fun everyTimeTheStickComesInIsAnOccasion() = runBlocking {
        withFolder("a.mp4", "b.mp4")
        unit.documents.files -= "$USB:a.mp4"
        lookLater()
        repeat(5) { i ->
            unit.today += 3 * DAY
            assertEquals("after $i", 2, unit.paths(ID).size)
            unit.pullOut(USB)
            unit.await("out") { library.volumes.value.first { it.id == ID }.mounted.not() }
            // Out is no occasion.
            unit.scan()
            unit.plugIn(USB)
            unit.await("in") { library.volumes.value.first { it.id == ID }.mounted }
            lookLater()
        }
        assertEquals(setOf("b.mp4"), unit.paths(ID))
    }

    @Test
    fun aClockThatIsPutBackStartsTheDaysAfresh() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        unit.media.rows.removeIf { it.name == "a.mp4" }
        // Years ahead, until the unit learns the time.
        unit.today += 900 * DAY
        lookLater()
        nextTime(days = -900)
        repeat(6) { nextTime(days = 2) }
        assertEquals("12 days by the right clock", 2, unit.paths(BUILT_IN).size)
        nextTime(days = 3)
        assertEquals(setOf("b.mp4"), unit.paths(BUILT_IN))
    }

    @Test
    fun aClockThatWasNeverSetCountsNoDays() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        unit.media.rows.removeIf { it.name == "a.mp4" }
        val right = unit.today
        unit.today = 1_000_000
        lookLater()
        repeat(6) { nextTime(days = 5) }
        unit.today = right
        nextTime(days = 0)
        assertEquals("the years since 1970 are none", 2, unit.paths(BUILT_IN).size)
    }

    @Test
    fun theMarksOutliveTheApp() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        unit.media.rows.removeIf { it.name == "a.mp4" }
        lookLater()
        // Not for a moment does it show up when the app starts again: the first list has to be right.
        val marks = HiddenFilms(unit.marks)
        val next = app.showtime.core.data.RoomVideoStore(unit.db.videos(), hidden = marks.all)
        unit.scope.launch {
            kotlinx.coroutines.delay(100)
            marks.load()
        }
        assertEquals(listOf("b.mp4"), next.observe(null).first().map { it.fileName })
    }

    @Test
    fun aDamagedFileMeansNothingIsMissing() = runBlocking {
        withIndex("a.mp4", "b.mp4")
        unit.media.rows.removeIf { it.name == "a.mp4" }
        lookLater()
        for (bad in listOf("{\"external_primary\":{\"a.mp4\":{\"fir", "", "[]", "{\"external_primary\":{\"a.mp4\":{}}}")) {
            unit.marks.writeText(bad)
            val marks = HiddenFilms(unit.marks)
            marks.load()
            assertEquals(bad, emptyMap<String, Any>(), marks.all.value)
        }
        unit.today += 30 * DAY
        nextTime(days = 0)
        assertEquals("counted from one again", 2, unit.paths(BUILT_IN).size)
        assertNotNull(HiddenFilms(unit.marks).also { it.load() }.all.value!![BUILT_IN]!!["a.mp4"])
    }

    @Test
    fun withoutPermissionNothingIsAnOccasion() = runBlocking {
        withFolder("a.mp4", "b.mp4")
        unit.documents.files -= "$USB:a.mp4"
        unit.deny()
        library.checkAccess()
        unit.scan()
        assertEquals(setOf("b.mp4"), unit.shown(ID))
        repeat(7) {
            unit.today += 10 * DAY
            unit.pullOut(USB)
            unit.await("out") { library.volumes.value.first { it.id == ID }.mounted.not() }
            unit.plugIn(USB)
            unit.await("in") { library.volumes.value.first { it.id == ID }.mounted }
            lookLater()
        }
        assertEquals(2, unit.paths(ID).size)
    }
}
