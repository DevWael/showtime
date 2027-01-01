package app.showtime.library

import android.app.Application
import android.content.Intent
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.VolumeKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val USB = "1234-ABCD"
private const val ID = "1234-abcd"

/** The real library on a unit whose storage, index and folder picker are played by the test. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 33, 36])
class ScanTest {
    private val unit = TestUnit()
    private val library = unit.library

    @After fun close() = unit.close()

    private fun start() {
        library.start()
        unit.await("the first scan") { library.scan.value in TestUnit.finished || library.scan.value is ScanState.NeedsFolder }
    }

    private fun withPicker() {
        val picker = android.content.ComponentName("com.android.documentsui", "com.android.documentsui.Picker")
        shadowOf(unit.app.packageManager).apply {
            addActivityIfNotPresent(picker)
            addIntentFilterForActivity(
                picker,
                android.content.IntentFilter(Intent.ACTION_OPEN_DOCUMENT_TREE).apply { addCategory(Intent.CATEGORY_DEFAULT) },
            )
        }
    }

    @Test
    fun aDriveComesAndGoes() = runBlocking {
        unit.video(BUILT_IN, "DCIM/VID_20260812_103200.mp4")
        start()
        assertEquals(setOf("DCIM/VID_20260812_103200.mp4"), unit.paths(BUILT_IN))
        assertTrue(unit.find("DCIM/VID_20260812_103200.mp4")!!.fromCamera)

        unit.media.volumes += ID
        unit.video(ID, "Films/Sintel_4K.webm")
        unit.video(ID, "Spring.mp4")
        unit.video(ID, "Films/.hidden/no.mp4")
        unit.plugIn(USB)
        unit.await("its films") { unit.paths(ID).size == 2 }
        val sintel = unit.find("Films/Sintel_4K.webm")!!
        assertEquals(listOf("Sintel", "Films", "Sintel_4K.webm"), listOf(sintel.title, sintel.folder, sintel.fileName))
        assertNull(unit.find("Spring.mp4")!!.folder)
        unit.await("the tab") { library.volumes.value.find { it.id == ID }?.videoCount == 2 }
        assertEquals(VolumeKind.USB, library.volumes.value.first { it.id == ID }.kind)
        unit.store.savePosition(sintel.id, 5_000)

        unit.pullOut(USB)
        unit.await("grey") { unit.store.find(sintel.id)?.available == false }
        unit.scan()
        assertEquals("films of a drive that is out stay", 2, unit.paths(ID).size)
        assertFalse(library.volumes.value.first { it.id == ID }.mounted)

        unit.plugIn(USB)
        unit.await("back") { unit.store.find(sintel.id)?.available == true }
        unit.scan()
        assertEquals(5_000, unit.store.find(sintel.id)!!.positionMs)
    }

    @Test
    fun aFilmThatIsGoneGoesOnlyWhenAndroidHasReadTheDrive() = runBlocking {
        unit.media.volumes += ID
        val a = unit.video(ID, "a.mp4")
        unit.video(ID, "b.mp4")
        unit.put(USB)
        start()
        assertEquals(2, unit.paths(ID).size)

        unit.media.rows -= a
        unit.media.scanning = ID
        Thread.sleep(300)
        unit.scan()
        assertEquals("Android is still reading", 2, unit.paths(ID).size)
        unit.media.scanning = null
        unit.scan()
        assertEquals(setOf("b.mp4"), unit.paths(ID))

        // All gone at once: more likely an index that starts afresh.
        unit.media.rows.clear()
        unit.scan()
        assertEquals(setOf("b.mp4"), unit.paths(ID))
        unit.tell(Intent.ACTION_MEDIA_SCANNER_FINISHED, USB)
        unit.await("gone for real") { unit.paths(ID).isEmpty() }
    }

    @Test
    fun whileInFrontItFollowsEveryChange() = runBlocking {
        start()
        library.onForeground()
        unit.scan()
        unit.video(BUILT_IN, "copied.mp4")
        fun change() = unit.app.contentResolver.notifyChange(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null)
        change()
        unit.await("the copied film") { "copied.mp4" in unit.paths(BUILT_IN) }

        // Not behind other apps.
        library.onBackground()
        // The look that follows once a new drive can be trusted has to be over.
        Thread.sleep(500)
        unit.scan()
        val before = unit.media.queries
        change()
        Thread.sleep(300)
        assertEquals(before, unit.media.queries)
    }

    @Test
    fun aFailingIndexRemovesNothing() = runBlocking {
        unit.media.volumes += ID
        unit.video(ID, "a.mp4")
        unit.put(USB)
        start()
        unit.media.volumes -= ID
        Thread.sleep(300)
        unit.scan()
        assertEquals(setOf("a.mp4"), unit.paths(ID))
    }

    @Test
    fun losingThePermissionWipesNothing() = runBlocking {
        unit.video(BUILT_IN, "a.mp4")
        start()
        unit.deny()
        unit.media.rows.clear()
        library.checkAccess()
        unit.await("the question") { library.scan.value == ScanState.NeedsPermission }
        assertEquals(VideoAccess.NONE, library.access.value)
        assertEquals(setOf("a.mp4"), unit.paths(BUILT_IN))

        unit.allow()
        unit.video(BUILT_IN, "b.mp4")
        library.onForeground()
        unit.await("the new one") { "b.mp4" in unit.paths(BUILT_IN) }
        library.onBackground()
    }

    @Test
    @Config(sdk = [36])
    fun chosenVideosOnlyAddsAndNeverRemoves() = runBlocking {
        unit.video(BUILT_IN, "a.mp4")
        unit.media.volumes += ID
        unit.put(USB)
        start()
        unit.deny()
        shadowOf(unit.app).grantPermissions(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        unit.media.rows.clear()
        unit.video(BUILT_IN, "b.mp4")
        Thread.sleep(300)
        unit.scan()
        assertEquals(VideoAccess.SELECTED, library.access.value)
        assertEquals(setOf("a.mp4", "b.mp4"), unit.paths(BUILT_IN))
        assertEquals("no question about a folder", ScanState.Done, library.scan.value)
    }

    @Test
    fun whatTheIndexDoesNotKnowIsReadFromTheFile() = runBlocking {
        unit.video(BUILT_IN, "long.mkv", "duration" to null, "width" to null, "height" to null)
        unit.video(BUILT_IN, "broken.mkv", "duration" to null)
        unit.video(BUILT_IN, "good.mp4")
        unit.readers.films = mapOf("/${unit.media.rows[0].id}" to 90_000L)
        start()
        val long = unit.find("long.mkv")!!
        assertEquals(listOf(90_000L, 640L, 360L), listOf(long.durationMs, long.width.toLong(), long.height.toLong()))
        assertEquals("a broken one is still there", 0, unit.find("broken.mkv")!!.durationMs)
        assertEquals(3, unit.paths(BUILT_IN).size)
        val before = unit.readers.opened.size
        unit.scan()
        assertEquals("neither is read twice", before, unit.readers.opened.size)
        assertEquals(90_000, unit.find("long.mkv")!!.durationMs)
        assertEquals(0, unit.files.count)
    }

    @Test
    fun aDriveAndroidIsStillReadingIsWaitedFor() = runBlocking {
        withPicker()
        unit.media.volumes += ID
        unit.media.scanning = ID
        unit.put(USB)
        library.start()
        unit.await("reading") { (library.scan.value as? ScanState.Reading)?.volumeId == ID }
        Thread.sleep(500)
        assertTrue("no question while Android reads", library.scan.value is ScanState.Reading)
        unit.video(ID, "late.mp4")
        unit.await("the film") { unit.paths(ID).size == 1 }
        unit.media.scanning = null
        unit.await("done") { library.scan.value == ScanState.Done }
    }

    @Test
    fun anEmptyDriveThatWasReadIsJustEmpty() {
        withPicker()
        start()
        unit.media.volumes += ID
        unit.plugIn(USB)
        unit.tell(Intent.ACTION_MEDIA_SCANNER_FINISHED, USB)
        unit.await("the drive") { library.volumes.value.any { it.id == ID } }
        unit.scan()
        assertEquals(ScanState.Done, library.scan.value)
    }

    @Test
    fun aDriveTheUnitDoesNotListIsReadThroughAFolder() = runBlocking {
        withPicker()
        unit.put(USB)
        start()
        unit.await("the question") { library.scan.value is ScanState.NeedsFolder }
        assertEquals(ID, (library.scan.value as ScanState.NeedsFolder).volume.id)
        assertNotNull(library.folderRequest(ID))

        unit.documents.files += listOf(
            "$USB:Films/", "$USB:Films/Sintel_4K.webm", "$USB:Films/notes.txt", "$USB:Spring.mp4",
            "$USB:Android/", "$USB:Android/x.mp4", "$USB:.thumbs/", "$USB:.thumbs/y.mp4",
            "$USB:Private/", "$USB:Private/.nomedia", "$USB:Private/z.mp4",
        )
        unit.readers.films = mapOf("Sintel_4K.webm" to 888_000L, "Spring.mp4" to 464_000L)
        assertEquals(FolderAnswer.OTHER_DRIVE, library.useFolder(ID, TestUnit.tree("9999-0000:")))
        assertTrue(library.scan.value is ScanState.NeedsFolder)
        assertEquals(FolderAnswer.SAVED, library.useFolder(ID, TestUnit.tree("$USB:")))
        unit.await("its films") { unit.find("Films/Sintel_4K.webm")?.durationMs == 888_000L }
        assertEquals("the same places as the index gives", setOf("Films/Sintel_4K.webm", "Spring.mp4"), unit.paths(ID))
        unit.scan()
        assertEquals(ScanState.Done, library.scan.value)
        assertEquals(3, library.filesSeen(ID))

        // Next time nobody is asked.
        val sintel = unit.find("Films/Sintel_4K.webm")!!
        unit.store.savePosition(sintel.id, 7_000)
        unit.pullOut(USB)
        unit.await("out") { unit.store.find(sintel.id)?.available == false }
        unit.documents.files -= "$USB:Spring.mp4"
        unit.plugIn(USB)
        unit.await("one film less") { unit.paths(ID) == setOf("Films/Sintel_4K.webm") }
        unit.scan()
        assertEquals(ScanState.Done, library.scan.value)

        // And should the unit start listing the drive after all, it is the same film.
        unit.media.volumes += ID
        unit.video(ID, "Films/Sintel_4K.webm", "duration" to null)
        unit.scan()
        val now = unit.find("Films/Sintel_4K.webm")!!
        assertEquals(listOf(sintel.id, 7_000, 888_000), listOf(now.id, now.positionMs, now.durationMs))
        assertTrue(now.uri, now.uri.startsWith("content://media/"))
    }

    @Test
    fun aFolderThatCannotBeReadRemovesNothing() = runBlocking {
        withPicker()
        unit.put(USB)
        unit.documents.files += listOf("$USB:A/", "$USB:A/a.mp4", "$USB:b.mp4")
        start()
        library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.await("both") { unit.paths(ID).size == 2 }
        unit.documents.broken += "$USB:A"
        unit.scan()
        assertEquals(2, unit.paths(ID).size)
    }

    @Test
    fun aFolderInsideTheDriveOnlySpeaksForItself() = runBlocking {
        withPicker()
        unit.put(USB)
        unit.documents.files += listOf("$USB:A/", "$USB:A/a.mp4", "$USB:b.mp4")
        start()
        library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.await("both") { unit.paths(ID).size == 2 }
        library.useFolder(ID, TestUnit.tree("$USB:A"))
        unit.documents.files -= "$USB:A/a.mp4"
        unit.scan()
        assertEquals(setOf("b.mp4"), unit.paths(ID))
    }

    @Test
    fun theFolderIsAskedForOnce() = runBlocking {
        withPicker()
        unit.put(USB)
        start()
        unit.await("the question") { library.scan.value is ScanState.NeedsFolder }
        assertEquals(FolderAnswer.CANCELLED, library.useFolder(ID, null))
        unit.scan()
        assertEquals(ScanState.Done, library.scan.value)
        // Until a folder that was given is taken back.
        library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.scan()
        unit.app.contentResolver.releasePersistableUriPermission(TestUnit.tree("$USB:"), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        unit.scan()
        assertTrue("${library.scan.value}", library.scan.value is ScanState.NeedsFolder)
        assertEquals(0, unit.db.volumes().grants().size)
    }

    @Test
    fun withoutAPickerNobodyIsAsked() {
        unit.put(USB)
        start()
        unit.scan()
        assertEquals(ScanState.Done, library.scan.value)
        assertNull(library.folderRequest(ID))
    }

    @Test
    fun deleting() = runBlocking {
        unit.video(BUILT_IN, "a.mp4")
        unit.video(BUILT_IN, "b.mp4")
        start()
        val a = unit.find("a.mp4")!!.id
        val first = library.delete(a)
        assertTrue("$first", first is DeleteResult.NeedsConsent)
        assertEquals("nothing happened yet", 2, unit.paths(BUILT_IN).size)
        if (TestUnit.newDelete) {
            assertEquals(1, unit.media.asked)
            // Android deletes it while its question is open.
            unit.media.rows.removeIf { it.name == "a.mp4" }
        } else {
            unit.media.allowDelete = true
        }
        assertEquals(DeleteResult.Deleted, library.delete(a))
        assertEquals(setOf("b.mp4"), unit.paths(BUILT_IN))
        assertTrue(unit.media.rows.none { it.name == "a.mp4" })

        unit.deny()
        library.checkAccess()
        assertEquals(DeleteResult.Failed, library.delete(unit.find("b.mp4")!!.id))
        assertEquals(1, unit.paths(BUILT_IN).size)
    }

    @Test
    fun deletingFromAPickedFolderAndFromADriveThatIsOut() = runBlocking {
        withPicker()
        unit.put(USB)
        unit.documents.files += listOf("$USB:a.mp4", "$USB:b.mp4")
        start()
        library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.await("both") { unit.paths(ID).size == 2 }
        assertEquals(DeleteResult.Deleted, library.delete(unit.find("a.mp4")!!.id))
        assertEquals(listOf("$USB:b.mp4"), unit.documents.files.toList())
        val b = unit.find("b.mp4")!!.id
        unit.pullOut(USB)
        unit.await("out") { unit.store.find(b)?.available == false }
        assertEquals(DeleteResult.Failed, library.delete(b))
        assertEquals(setOf("b.mp4"), unit.paths(ID))
    }

    @Test
    fun pullingADriveShutsItsFilesAtOnce() {
        unit.media.volumes += ID
        unit.put(USB)
        start()
        var shut = 0
        unit.files.open(ID, 1) { java.io.Closeable { shut++ } }
        val other = unit.files.open(BUILT_IN, 2) { java.io.Closeable { shut += 100 } }
        unit.pullOut(USB)
        unit.await("shut") { shut == 1 }
        try {
            unit.files.open(ID, 1) { java.io.Closeable { } }
            throw AssertionError("It opened a file on a drive that is going")
        } catch (_: java.io.IOException) {
        }
        other.close()
        assertEquals(101, shut)
        unit.plugIn(USB)
        unit.await("usable again") {
            try { unit.files.open(ID, 1) { java.io.Closeable { } }.close(); true } catch (_: java.io.IOException) { false }
        }
    }
}
