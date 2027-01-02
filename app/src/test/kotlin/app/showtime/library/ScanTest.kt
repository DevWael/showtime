package app.showtime.library

import android.app.Application
import android.content.Intent
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.VolumeKind
import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

    private fun withPicker() = shadowPicker(unit)

    private fun shadowPicker(unit: TestUnit) {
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
        assertEquals(2, unit.shown(ID).size)
        unit.media.scanning = null
        unit.scan()
        assertEquals(setOf("b.mp4"), unit.shown(ID))

        // All gone at once: perhaps an index that starts afresh.
        unit.media.rows.clear()
        unit.media.scanning = ID
        unit.scan()
        assertEquals(setOf("b.mp4"), unit.shown(ID))
        unit.media.scanning = null
        unit.tell(Intent.ACTION_MEDIA_SCANNER_FINISHED, USB)
        unit.scan()
        assertEquals("the last one is gone as well", emptySet<String>(), unit.shown(ID))
        assertEquals("and no row goes", 2, unit.paths(ID).size)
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

    /** The film is played just while the scan reads it, and the scan saves what it knew before. */
    @Test
    fun aLengthThePlayerFoundOutOutlivesTheScan() = runBlocking {
        unit.video(BUILT_IN, "old.mkv", "duration" to null, "width" to null, "height" to null)
        unit.readers.films = mapOf("/${unit.media.rows[0].id}" to 0L)
        unit.readers.onOpen = { runBlocking { unit.store.saveLength(unit.find("old.mkv")!!.id, 888_000) } }
        start()
        val old = unit.find("old.mkv")!!
        assertEquals("it was read, and its length is still there", listOf(640L, 888_000L), listOf(old.width.toLong(), old.durationMs))
        unit.readers.onOpen = {}
        unit.scan()
        assertEquals(888_000, unit.find("old.mkv")!!.durationMs)
        unit.restart()
        unit.scan()
        assertEquals(888_000, unit.find("old.mkv")!!.durationMs)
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
        unit.await("one film less") { unit.shown(ID) == setOf("Films/Sintel_4K.webm") }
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
        unit.documents.refused += "$USB:A"
        repeat(2) {
            unit.scan()
            unit.later += 60_000
        }
        assertEquals(2, unit.paths(ID).size)
        unit.documents.refused.clear()
        // Android's own way: empty, and no error.
        unit.documents.broken += "$USB:A"
        unit.scan()
        assertEquals(2, unit.paths(ID).size)
        assertEquals("not shown for now", setOf("b.mp4"), unit.shown(ID))
        unit.documents.broken.clear()
        unit.scan()
        assertEquals(2, unit.shown(ID).size)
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
        unit.documents.files += "$USB:A/notes.txt"
        unit.scan()
        // b is outside the folder that is open now. It was not missed, only put out of sight.
        assertEquals(emptySet<String>(), unit.shown(ID))
        assertEquals(setOf("A/a.mp4", "b.mp4"), unit.paths(ID))
        library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.scan()
        assertEquals(setOf("b.mp4"), unit.shown(ID))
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
    fun aFolderAddsTheKindsAndroidHides() = runBlocking {
        withPicker()
        unit.media.volumes += ID
        unit.video(ID, "Spring.mp4")
        unit.put(USB)
        unit.documents.files += listOf("$USB:Spring.mp4", "$USB:Old.divx", "$USB:Disc.vob")
        unit.documents.sizes["$USB:Disc.vob"] = 1_000_000
        unit.heads.starts["$USB:Disc.vob"] = byteArrayOf(0, 0, 1, 0xBA.toByte())
        assertNull("not known yet", library.folders.value)
        start()
        unit.scan()
        assertEquals("nobody was asked", ScanState.Done, library.scan.value)
        assertEquals(setOf("Spring.mp4"), unit.shown(ID))
        assertEquals(emptySet<String>(), library.folders.value)
        assertEquals(FolderAnswer.OTHER_DRIVE, library.useFolder(ID, TestUnit.tree("9999-0000:")))
        assertEquals(emptySet<String>(), library.folders.value)
        assertEquals(FolderAnswer.SAVED, library.useFolder(ID, TestUnit.tree("$USB:")))
        assertEquals(setOf(ID), library.folders.value)
        unit.scan()
        assertEquals(setOf("Spring.mp4", "Old.divx", "Disc.vob"), unit.shown(ID))
        assertEquals("still kept", setOf(ID), library.folders.value)
        unit.app.contentResolver.releasePersistableUriPermission(TestUnit.tree("$USB:"), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        unit.scan()
        assertEquals("taken back", emptySet<String>(), library.folders.value)
    }

    @Test
    fun aFinalNoIsForgottenOnceTheVideosMayBeSeen() {
        unit.app.libraryNotes.noteFinalNo(true)
        unit.deny()
        library.checkAccess()
        assertTrue(AskingAgain(unit.app.libraryNotes).isFinal(mayExplain = false))
        unit.allow()
        library.checkAccess()
        assertFalse(AskingAgain(unit.app.libraryNotes).isFinal(mayExplain = false))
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
        assertTrue("$first", if (TestUnit.newDelete) first is DeleteResult.NeedsConsent else first == DeleteResult.NeedsPermission)
        assertEquals("nothing happened yet", 2, unit.paths(BUILT_IN).size)
        if (TestUnit.newDelete) {
            assertEquals(1, unit.media.asked)
            // Android deletes it while its question is open.
            unit.media.rows.removeIf { it.name == "a.mp4" }
        } else {
            assertEquals("Android was not told yet", 0, unit.media.deletes)
            unit.allowDelete()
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

    /** The database is busy, as during a scan. Neither the files nor the pages wait for it. */
    @Test
    fun aDriveIsOutBeforeTheDatabaseHearsOfIt(): Unit = runBlocking {
        unit.media.volumes += ID
        unit.video(ID, "a.mp4")
        unit.put(USB)
        start()
        unit.await("found") { unit.find("a.mp4") != null && library.volumes.value.find { it.id == ID }?.mounted == true }
        val film = unit.find("a.mp4")!!.id
        val queue = app.showtime.core.data.RoomQueueRepository(unit.db.queue(), unit.scope, going = unit.files.going)
        queue.add(film)
        val seen = java.util.concurrent.atomic.AtomicReference<Boolean?>()
        val watching = unit.scope.launch { unit.store.observeOne(film).collect { seen.set(it?.available) } }
        unit.await("watched") { seen.get() == true && queue.entries.value.singleOrNull()?.video?.available == true }
        val shut = java.util.concurrent.CountDownLatch(1)
        unit.files.open(ID, film) { java.io.Closeable { shut.countDown() } }
        val held = kotlinx.coroutines.CompletableDeferred<Unit>()
        val goOn = kotlinx.coroutines.CompletableDeferred<Unit>()
        val busy = unit.scope.launch { unit.db.withTransaction { held.complete(Unit); goOn.await() } }
        held.await()
        try {
            unit.pullOut(USB)
            assertTrue(shut.await(3, java.util.concurrent.TimeUnit.SECONDS))
            unit.await("everybody says so") {
                seen.get() == false && queue.entries.value.single().video.available == false &&
                    library.volumes.value.find { it.id == ID }?.mounted == false
            }
            assertEquals("the database is still held", true, busy.isActive)
        } finally {
            goOn.complete(Unit)
        }
        busy.join()
        assertEquals(false, unit.store.find(film)!!.available)
        assertEquals(null, queue.takeNext())
        assertEquals(null, queue.playAll(listOf(film)))
        watching.cancel()
    }

    // ---- Films that are gone, and films that only seem to be

    /** A stick with a folder opened on it, and [films] found. */
    private fun withFolder(vararg films: String): Unit = runBlocking {
        withPicker()
        unit.put(USB)
        unit.documents.files += films.flatMap { f -> listOfNotNull(f.substringBeforeLast('/', "").ifEmpty { null }?.let { "$USB:$it/" }, "$USB:$f") }.distinct()
        start()
        library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.await("all films") { unit.paths(ID).size == films.size }
        unit.scan()
    }

    /** Scans again and again, with more than any waiting time in between. */
    private fun lookOften() = repeat(3) {
        unit.later += 60_000
        unit.scan()
    }

    @Test
    fun aStickPulledWhileItsFolderIsReadLosesNothing() = runBlocking {
        withFolder("A/a.mp4", "B/b.mp4", "c.mp4")
        val a = unit.find("A/a.mp4")!!
        unit.store.savePosition(a.id, 9_000)
        // The first folder is read, then the stick goes. Nobody has said so yet.
        unit.documents.onAsk = { if (it == "$USB:A") unit.documents.gone += USB }
        unit.later += 60_000
        unit.scan()
        assertEquals(3, unit.paths(ID).size)
        assertEquals("none is out of sight either", 3, unit.shown(ID).size)
        // And still nobody does.
        lookOften()
        assertEquals(setOf("A/a.mp4", "B/b.mp4", "c.mp4"), unit.paths(ID))
        unit.pullOut(USB)
        unit.await("out") { unit.store.find(a.id)?.available == false }
        unit.documents.onAsk = {}
        unit.plugIn(USB)
        unit.await("back") { unit.store.find(a.id)?.available == true }
        lookOften()
        assertEquals(3, unit.paths(ID).size)
        assertEquals(9_000, unit.store.find(a.id)!!.positionMs)
    }

    @Test
    fun anEmptyDriveWithAFolderLosesNothing() = runBlocking {
        withFolder("a.mp4", "b.mp4")
        unit.documents.broken += "$USB:"
        unit.scan()
        assertEquals("one empty look means nothing", 2, unit.shown(ID).size)
        lookOften()
        assertEquals(2, unit.paths(ID).size)
    }

    @Test
    fun oneFileInTheIndexDoesNotThrowOutTheFolder() = runBlocking {
        withFolder("A/a.mp4", "A/b.mp4", "c.mp4")
        unit.store.savePosition(unit.find("A/b.mp4")!!.id, 4_000)
        unit.media.volumes += ID
        unit.video(ID, "c.mp4", "duration" to 77_000L)
        unit.video(ID, "onlyIndex.mp4")
        lookOften()
        assertEquals(setOf("A/a.mp4", "A/b.mp4", "c.mp4", "onlyIndex.mp4"), unit.paths(ID))
        assertEquals(4_000, unit.find("A/b.mp4")!!.positionMs)
        val c = unit.find("c.mp4")!!
        assertEquals("the index knows more about it", 77_000, c.durationMs)
        assertTrue(c.uri, c.uri.startsWith("content://media/"))

        // Gone from one of them: still there. Gone from both: gone.
        unit.media.rows.removeIf { it.name == "c.mp4" }
        unit.documents.files -= "$USB:A/a.mp4"
        unit.video(ID, "A/a.mp4")
        lookOften()
        assertEquals(setOf("A/a.mp4", "A/b.mp4", "c.mp4"), unit.shown(ID) - "onlyIndex.mp4")
        unit.media.rows.removeIf { it.name == "a.mp4" }
        lookOften()
        assertEquals(setOf("A/b.mp4", "c.mp4"), unit.shown(ID) - "onlyIndex.mp4")
    }

    @Test
    fun theIndexIsNotBelievedInTheFirstHalfMinute() = runBlocking {
        unit.close()
        // The real waiting time, on a clock the test moves.
        val unit = TestUnit(TestUnit.quick.copy(trustMs = Patience().trustMs))
        try {
            unit.media.volumes += ID
            val a = unit.video(ID, "a.mp4")
            unit.video(ID, "b.mp4")
            unit.put(USB)
            unit.library.start()
            unit.await("both") { unit.paths(ID).size == 2 }
            unit.scan()
            unit.media.rows -= a
            unit.later += 25_000
            unit.scan()
            assertEquals("Android may still be at it", 2, unit.shown(ID).size)
            unit.later += 6_000
            unit.scan()
            assertEquals(setOf("b.mp4"), unit.shown(ID))
        } finally {
            unit.close()
        }
    }

    // ---- Things that hang

    private fun hanging(patience: Patience, test: suspend (TestUnit) -> Unit) = runBlocking {
        unit.close()
        val unit = TestUnit(patience)
        try {
            test(unit)
        } finally {
            unit.close()
        }
    }

    @Test
    fun aFilmThatHangsHoldsUpNobody() = hanging(TestUnit.quick.copy(readFilmMs = 300)) { unit ->
        for (name in listOf("hangs.mkv", "good.mkv")) unit.video(BUILT_IN, name, "duration" to null)
        unit.readers.hangs += "/${unit.media.rows[0].id}"
        unit.readers.films = mapOf("/${unit.media.rows[1].id}" to 90_000L)
        unit.library.start()
        unit.await("the other one", seconds = 4) { unit.find("good.mkv")?.durationMs == 90_000L }
        unit.await("the end of it") { unit.library.scan.value == ScanState.Done }
        unit.await("its file is shut") { unit.files.count == 0 }
    }

    @Test
    fun aScanEndsWhenItsDriveLeaves() = hanging(TestUnit.quick.copy(readFilmMs = 60_000)) { unit ->
        unit.media.volumes += ID
        unit.video(ID, "hangs.mkv", "duration" to null)
        unit.readers.hangs += "/${unit.media.rows[0].id}"
        unit.put(USB)
        unit.library.start()
        unit.await("reading it") { unit.readers.opened.isNotEmpty() }
        assertTrue(unit.library.scan.value is ScanState.Reading)
        unit.pullOut(USB)
        unit.await("no more reading", seconds = 4) { unit.library.scan.value == ScanState.Done }
        assertEquals(0, unit.files.count)
    }

    @Test
    fun aDriveAndroidNeverFinishesIsGivenUpAfterTwoMinutes() = hanging(TestUnit.quick.copy(limitMs = Patience().limitMs)) { unit ->
        shadowPicker(unit)
        unit.media.volumes += ID
        unit.media.scanning = ID
        unit.put(USB)
        unit.library.start()
        unit.await("reading") { (unit.library.scan.value as? ScanState.Reading)?.volumeId == ID }
        Thread.sleep(300)
        unit.later += 110_000
        Thread.sleep(300)
        assertTrue("not yet", unit.library.scan.value is ScanState.Reading)
        unit.later += 11_000
        unit.await("given up", seconds = 4) { unit.library.scan.value == ScanState.Done }
        assertFalse("and not called empty", unit.library.canSee(ID))
    }

    @Test
    fun everyDriveIsListedBeforeTheSlowPart() = hanging(TestUnit.quick.copy(readFilmMs = 60_000)) { unit ->
        unit.video(BUILT_IN, "hangs.mkv", "duration" to null)
        unit.readers.hangs += "/${unit.media.rows[0].id}"
        unit.media.volumes += ID
        unit.video(ID, "other.mp4")
        unit.put(USB)
        unit.library.start()
        unit.await("the film on the other drive", seconds = 4) { unit.paths(ID) == setOf("other.mp4") }
    }

    @Test
    fun theSlowPartMakesWayForANewScan() = hanging(TestUnit.quick.copy(readFilmMs = 400)) { unit ->
        repeat(30) { unit.video(BUILT_IN, "slow$it.mkv", "duration" to null) }
        unit.readers.hangs += unit.media.rows.map { "/${it.id}" }
        unit.library.start()
        unit.await("the slow part") { unit.readers.opened.size >= 2 }
        unit.video(BUILT_IN, "new.mp4")
        unit.library.onForeground()
        unit.await("the new film", seconds = 4) { "new.mp4" in unit.paths(BUILT_IN) }
        assertTrue("${unit.readers.opened.size} of 30", unit.readers.opened.size < 15)
        unit.library.onBackground()
    }

    // ---- A drive nobody has looked at

    @Test
    fun aDriveThatIsNotListedIsNotCalledEmpty() = runBlocking {
        withPicker()
        unit.media.volumes += ID
        unit.put(USB)
        start()
        unit.await("the question") { library.scan.value is ScanState.NeedsFolder }
        assertFalse(library.canSee(ID))
        library.useFolder(ID, null)
        unit.scan()
        assertFalse("after Not now", library.canSee(ID))
        assertTrue(library.canSee(BUILT_IN))

        // Only a folder on it: that says nothing of the rest.
        unit.documents.files += listOf("$USB:A/", "$USB:A/x.txt")
        library.useFolder(ID, TestUnit.tree("$USB:A"))
        unit.scan()
        assertFalse(library.canSee(ID))
        assertNull(library.filesSeen(ID))
        library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.scan()
        assertTrue(library.canSee(ID))
        assertEquals(1, library.filesSeen(ID))
    }

    @Test
    fun aDriveAndroidHasReadIsReallyEmpty() {
        start()
        unit.media.volumes += ID
        unit.plugIn(USB)
        unit.tell(Intent.ACTION_MEDIA_SCANNER_FINISHED, USB)
        unit.await("the drive") { library.volumes.value.any { it.id == ID } }
        unit.scan()
        assertTrue(library.canSee(ID))
    }

    // ---- Chosen videos only

    private fun chooseOnly() {
        unit.deny()
        shadowOf(unit.app).grantPermissions(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        library.checkAccess()
    }

    private suspend fun seen(of: app.showtime.core.data.VideoStore = unit.store) = of.observe(null).first().map { it.fileName }.toSet()
    private fun count(volume: String = BUILT_IN) = library.volumes.value.first { it.id == volume }.videoCount

    @Test
    @Config(sdk = [36])
    fun filmsThatAreNoLongerChosenAreLeftOutAndComeBack() = runBlocking {
        val a = unit.video(BUILT_IN, "a.mp4")
        unit.video(BUILT_IN, "b.mp4")
        start()
        val id = unit.find("a.mp4")!!.id
        unit.store.savePosition(id, 5_000)
        unit.media.rows -= a
        chooseOnly()
        unit.await("only the chosen one") { seen() == setOf("b.mp4") && count() == 1 }
        assertEquals("its row stays", setOf("a.mp4", "b.mp4"), unit.paths(BUILT_IN))

        unit.scan()
        // The app starts afresh: not for one moment are they all there.
        val marks = HiddenFilms(unit.marks)
        val next = app.showtime.core.data.RoomVideoStore(unit.db.videos(), hidden = marks.all)
        unit.scope.launch { marks.load() }
        assertEquals(setOf("b.mp4"), seen(next))

        unit.media.rows += a
        unit.scan()
        assertEquals(setOf("a.mp4", "b.mp4"), seen())
        assertEquals(5_000, unit.find("a.mp4")!!.positionMs)

        unit.media.rows -= a
        unit.scan()
        assertEquals(setOf("b.mp4"), seen())
        unit.media.rows += a
        shadowOf(unit.app).grantPermissions(android.Manifest.permission.READ_MEDIA_VIDEO)
        library.checkAccess()
        assertEquals("at once", setOf("a.mp4", "b.mp4"), seen())
        unit.await("the count") { count() == 2 }
    }

    @Test
    @Config(sdk = [36])
    fun aHalfReadIndexHidesNothing() = runBlocking {
        val a = unit.video(BUILT_IN, "a.mp4")
        unit.video(BUILT_IN, "b.mp4")
        start()
        unit.media.rows -= a
        unit.media.scanning = BUILT_IN
        chooseOnly()
        unit.scan()
        assertEquals(setOf("a.mp4", "b.mp4"), seen())
    }

    @Test
    @Config(sdk = [36])
    fun deletingAChosenFilmWithConsent() = runBlocking {
        unit.video(BUILT_IN, "a.mp4")
        unit.video(BUILT_IN, "b.mp4")
        start()
        chooseOnly()
        unit.scan()
        val (a, b) = listOf("a.mp4", "b.mp4").map { unit.find(it)!!.id }
        // Not to be seen, and nobody agreed to anything: that is not a delete.
        val rowB = unit.media.rows.first { it.name == "b.mp4" }
        unit.media.rows -= rowB
        assertEquals(DeleteResult.Failed, library.delete(b))
        assertTrue(library.delete(a) is DeleteResult.NeedsConsent)
        unit.media.rows.removeIf { it.name == "a.mp4" }
        assertEquals(DeleteResult.Deleted, library.delete(a))
        assertEquals(setOf("b.mp4"), unit.paths(BUILT_IN))
    }

    // ---- Delete and the drive

    @Test
    fun aMissingFileIsOnlyDeletedWhenItsDriveIsIn() = runBlocking {
        withFolder("a.mp4", "b.mp4")
        val (a, b) = listOf("a.mp4", "b.mp4").map { unit.find(it)!!.id }
        // Someone else erased it.
        unit.documents.files -= "$USB:a.mp4"
        assertEquals("gone, and not by us", DeleteResult.NotThere, library.delete(a))
        assertEquals(setOf("b.mp4"), unit.shown(ID))
        // The look after a delete has to be over.
        unit.scan()
        Thread.sleep(200)
        // The stick is out, and no broadcast has come yet.
        unit.vanish(USB)
        assertEquals(DeleteResult.Failed, library.delete(b))
        assertEquals(setOf("b.mp4"), unit.shown(ID))
        assertEquals(2, unit.paths(ID).size)
    }
}
