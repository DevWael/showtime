package app.showtime.library

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Environment
import app.showtime.core.data.RoomQueueRepository
import app.showtime.core.device.DriveFiles
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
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
import org.robolectric.shadows.ShadowMediaScannerConnection
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

private const val USB = "1234-ABCD"
private const val ID = "1234-abcd"

/** On Android 10 the library goes through the files itself, and adds what Android's index drops. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29])
class OwnWalkTest {
    private var unit = TestUnit()
    private val library get() = unit.library
    private val stick = java.nio.file.Files.createTempDirectory("stick").toFile()
    private val tablet = java.nio.file.Files.createTempDirectory("tablet").toFile()

    @After
    fun close() {
        unit.own.onList = {}
        unit.close()
        stick.deleteRecursively()
        tablet.deleteRecursively()
    }

    private val pack = byteArrayOf(0, 0, 1, 0xBA.toByte()) + ByteArray(100)

    /** A file on a drive. Android's index knows those of [listed]. */
    private fun put(path: String, root: File = stick, bytes: Int = 2_000, listed: Boolean = false): File {
        val file = File(root, path)
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteArray(bytes))
        file.setLastModified(200_500)
        if (listed) list(path, root)
        return file
    }

    private fun list(path: String, root: File = stick) =
        unit.video(if (root == stick) ID else BUILT_IN, path, "_data" to File(root, path).path, "_size" to File(root, path).length())

    private fun picker() {
        val picker = android.content.ComponentName("com.android.documentsui", "com.android.documentsui.Picker")
        shadowOf(unit.app.packageManager).apply {
            addActivityIfNotPresent(picker)
            addIntentFilterForActivity(
                picker,
                android.content.IntentFilter(Intent.ACTION_OPEN_DOCUMENT_TREE).apply { addCategory(Intent.CATEGORY_DEFAULT) },
            )
        }
    }

    private fun start(state: String = Environment.MEDIA_MOUNTED, readable: Boolean = true) {
        picker()
        unit.media.volumes += ID
        if (readable) unit.own.roots[ID] = stick
        unit.own.roots[BUILT_IN] = tablet
        unit.put(USB, state = state)
        library.start()
        unit.await("the first scan") { library.scan.value in TestUnit.finished || library.scan.value is ScanState.NeedsFolder }
        // The look that follows once a new drive can be trusted.
        unit.later += 60_000
        unit.scan()
    }

    /** Android's index changes, as it does all the time, and the scan for that is over. */
    private fun indexChanges() {
        val before = unit.media.queries
        unit.app.contentResolver.notifyChange(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null)
        unit.await("a scan") { unit.media.queries > before }
        Thread.sleep(150)
    }

    private fun inFront() {
        library.onForeground()
        unit.scan()
        Thread.sleep(150)
        unit.own.listed.clear()
    }

    /** Folders gone through since then. The first one is looked at in every scan, and that is no walk. */
    private fun walked() = unit.own.listed.filter { it != stick.path && it != tablet.path }
    private fun uri(path: String, root: File = stick) = Uri.fromFile(File(root, path)).toString()
    private suspend fun uriOf(path: String) = unit.find(path)!!.uri

    // ---- What it finds

    private fun aDriveWithEverything() {
        put("Films/Sintel.mp4", listed = true)
        for (name in listOf("Films/Old film #1 (50%).avi", "B/C/d.WMV", "x.divx", "y.mkv")) put(name)
        for (name in listOf("disc.vob", "show.ts", "code.ts")) {
            put(name, bytes = 70_000)
            unit.heads.starts["/$name"] = if (name == "code.ts") "import { Guide } from './guide'\n".repeat(60).toByteArray() else pack
        }
        put("small.ts")
        put("notes.txt")
        put("empty.avi", bytes = 0)
        put("Android/data/app.avi")
        put(".trash/b.avi")
        put("LOST.DIR/c.avi")
        put("Private/.nomedia", bytes = 0)
        put("Private/d.avi")
        put("Private/E/e.avi")
        File(stick, "Folder.avi").mkdirs()
    }

    private val everything =
        setOf("Films/Sintel.mp4", "Films/Old film #1 (50%).avi", "B/C/d.WMV", "x.divx", "y.mkv", "disc.vob", "show.ts")

    @Test
    fun theWalkAddsWhatTheIndexDrops() = runBlocking {
        aDriveWithEverything()
        put("Movies/t.avi", tablet)
        unit.readers.films = mapOf("d.WMV" to 90_000L)
        start()
        assertEquals(everything, unit.shown(ID))
        assertEquals(setOf("Movies/t.avi"), unit.shown(BUILT_IN))
        assertTrue(uriOf("Films/Sintel.mp4"), uriOf("Films/Sintel.mp4").startsWith("content://media/$ID/video/"))
        for (path in everything - "Films/Sintel.mp4") assertEquals(uri(path), uriOf(path))
        val film = unit.find("B/C/d.WMV")!!
        assertEquals(listOf("D", "B/C", 2_000L, 200_000L, 90_000L), listOf(film.title, film.folder, film.sizeBytes, film.modifiedAt, film.durationMs))
        assertEquals(ScanState.Done, library.scan.value)
        unit.await("the count in Storage") { library.volumes.value.first { it.id == ID }.videoCount == everything.size }
        assertEquals(0, unit.files.count)
        assertTrue(library.canSee(ID))
    }

    @Test
    @Config(sdk = [30, 36])
    fun from11OnNoFolderIsListed() = runBlocking {
        aDriveWithEverything()
        start()
        assertEquals(setOf("Films/Sintel.mp4"), unit.shown(ID))
        assertEquals(emptyList<String>(), unit.own.listed)
        assertNotNull("more through a folder", library.folderRequest(ID))
    }

    @Test
    fun withoutPermissionNoFolderIsListed() = runBlocking {
        put("a.avi")
        unit.deny()
        start()
        assertEquals(emptySet<String>(), unit.paths(ID))
        assertEquals(emptyList<String>(), unit.own.listed)
    }

    @Test
    fun aFilmStaysTheSameWhereverItIsFound() = runBlocking {
        put("Films/a.mkv")
        put("b.mp4", listed = true)
        start()
        val a = unit.find("Films/a.mkv")!!.id
        unit.store.savePosition(a, 9_000)
        RoomQueueRepository(unit.db.queue(), unit.scope).add(a)
        suspend fun same() {
            val now = unit.find("Films/a.mkv")!!
            assertEquals(listOf(a, 9_000L), listOf(now.id, now.positionMs))
            assertEquals(listOf(a), unit.db.queue().rows().map { it.videoId })
            assertEquals(setOf("Films/a.mkv", "b.mp4"), unit.shown(ID))
        }
        inFront()
        val row = list("Films/a.mkv")
        indexChanges()
        assertTrue(uriOf("Films/a.mkv").startsWith("content://media/"))
        same()
        unit.media.rows -= row
        indexChanges()
        assertEquals(uri("Films/a.mkv"), uriOf("Films/a.mkv"))
        same()
        assertEquals("all from the last walk", emptyList<String>(), walked())
    }

    // ---- When it walks

    @Test
    fun itWalksOnlyWhenThereIsAReason() = runBlocking {
        put("A/a.avi")
        start()
        inFront()
        put("A/b.avi")
        repeat(3) { indexChanges() }
        assertEquals("a change in the index is none", emptyList<String>(), walked())
        assertEquals(setOf("A/a.avi"), unit.shown(ID))

        unit.tell(Intent.ACTION_MEDIA_SCANNER_FINISHED, USB)
        unit.await("Android has read the drive") { "A/b.avi" in unit.shown(ID) }
        put("A/c.avi")
        library.onForeground()
        unit.await("back in the app") { "A/c.avi" in unit.shown(ID) }
        put("A/d.avi")
        unit.scan()
        assertEquals("someone asked", 4, unit.shown(ID).size)

        unit.pullOut(USB)
        unit.await("out") { library.volumes.value.first { it.id == ID }.mounted.not() }
        put("A/e.avi")
        unit.plugIn(USB)
        unit.await("the drive comes in") { "A/e.avi" in unit.shown(ID) }
        library.onBackground()
    }

    @Test
    fun whatLeavesTheIndexIsLookedForOnce() = runBlocking {
        put("keep.avi")
        val deleted = put("A/a.mp4", listed = true)
        start()
        inFront()
        // By some other app. The last walk still has it.
        deleted.delete()
        unit.media.rows.clear()
        indexChanges()
        assertEquals(setOf("keep.avi"), unit.shown(ID))
        assertEquals("no row goes", 2, unit.paths(ID).size)
        // Copied after the walk, listed, and then dropped with its file still there.
        put("A/new.mp4", listed = true)
        indexChanges()
        assertEquals(emptyList<String>(), walked())
        unit.media.rows.clear()
        indexChanges()
        assertEquals(setOf("keep.avi", "A/new.mp4"), unit.shown(ID))
        assertEquals(uri("A/new.mp4"), uriOf("A/new.mp4"))
        unit.own.listed.clear()
        repeat(3) { indexChanges() }
        assertEquals("one walk was enough", emptyList<String>(), walked())
        library.onBackground()
    }

    @Test
    fun itCountsWhileItWalks() = runBlocking {
        for (i in 1..3) put("F$i/a.avi")
        val found = CopyOnWriteArrayList<Int>()
        val counting = unit.scope.launch { library.scan.collect { s -> if (s is ScanState.Reading && s.volumeId == ID) found += s.found } }
        // Slow enough for every number to be seen.
        unit.own.onList = { Thread.sleep(100) }
        start()
        counting.cancel()
        assertTrue("$found", found.containsAll(listOf(0, 1, 2, 3)))
    }

    @Test
    fun theWalkStopsWhenItsDriveLeaves() = runBlocking {
        for (i in 1..50) put("F$i/a.avi")
        val inside = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        unit.own.onList = {
            if (it.startsWith("${stick.path}/")) {
                inside.countDown()
                goOn.await()
            }
        }
        unit.media.volumes += ID
        unit.own.roots[ID] = stick
        unit.put(USB)
        library.start()
        unit.await("the walk") { inside.count == 0L }
        unit.pullOut(USB)
        unit.await("out") { library.volumes.value.first { it.id == ID }.mounted.not() }
        Thread.sleep(100)
        goOn.countDown()
        unit.await("the end of it") { library.scan.value == ScanState.Done }
        assertTrue("${unit.own.listed}", unit.own.listed.count { it.startsWith("${stick.path}/") } <= 1)
        unit.plugIn(USB)
        unit.await("all of it") { unit.shown(ID).size == 50 }
    }

    // ---- What is gone

    /** More than any waiting time of the library, and another look. */
    private fun lookLater(times: Int = 1) = repeat(times) {
        unit.later += 60_000
        unit.scan()
    }

    @Test
    fun onlyAWholeWalkHidesAFilm() = runBlocking {
        put("A/a.avi")
        put("B/b.avi")
        val c = put("c.avi")
        put("i.mp4", listed = true)
        val all = setOf("A/a.avi", "B/b.avi", "c.avi", "i.mp4")
        start()
        assertEquals(all, unit.shown(ID))

        unit.own.refused += "/A"
        unit.own.leftOut += "b.avi"
        c.delete()
        lookLater(2)
        assertEquals("a folder that cannot be read, and one that can", all - "c.avi", unit.shown(ID))

        unit.own.refused.clear()
        put("c.avi")
        lookLater()
        assertEquals(all, unit.shown(ID))
        c.delete()
        // A name this long is an error, as from a drive that cannot be read there.
        unit.own.added += "x".repeat(300) + ".avi"
        lookLater(2)
        assertEquals("a file that cannot be read", all, unit.shown(ID))

        unit.own.added.clear()
        lookLater()
        assertEquals("listed in part: b is there all the same", all - "c.avi", unit.shown(ID))
        assertEquals("no row goes", all, unit.paths(ID))

        // Left out on purpose.
        put("A/.nomedia", bytes = 0)
        lookLater()
        assertEquals(setOf("B/b.avi", "i.mp4"), unit.shown(ID))
        File(stick, "A/.nomedia").delete()
        put("c.avi")
        lookLater()
        assertEquals(all, unit.shown(ID))
    }

    @Test
    fun aDriveOnItsWayOutHidesNothing() = runBlocking {
        put("A/a.avi")
        put("b.avi")
        put("i.mp4", listed = true)
        start()
        inFront()
        // Its files are gone, and nobody has said so yet.
        val away = File(stick.path + "-away")
        assertTrue(stick.renameTo(away))
        stick.mkdirs()
        val rows = unit.media.rows.toList()
        unit.media.rows.removeIf { it.name == "i.mp4" }
        unit.video(ID, "other.mp4")
        indexChanges()
        assertEquals(4, unit.shown(ID).size)
        unit.media.rows.clear()
        unit.media.rows += rows
        stick.delete()
        lookLater(2)
        assertEquals("nor when its folder is gone as well", setOf("A/a.avi", "b.avi", "i.mp4"), unit.shown(ID) - "other.mp4")
        assertTrue("and no folder is asked for", library.scan.value == ScanState.Done && library.folderRequest(ID) == null)
        away.renameTo(stick)
        library.onBackground()
    }

    // ---- Names

    @Test
    fun otherCapitalsAreTheSameFilm() = runBlocking {
        put("Films/film.avi")
        put("Films/disc.vob", bytes = 70_000)
        unit.heads.starts["/Films/disc.vob"] = pack
        put("i.mp4", listed = true)
        start()
        val before = listOf("Films/film.avi", "Films/disc.vob", "i.mp4").map { unit.find(it)!!.id }
        before.forEach { unit.store.savePosition(it, 7_000) }
        // On a computer. A drive in a car still finds the file by its old name.
        fun renamed(from: String, to: String) {
            File(stick, from).renameTo(File(stick, to))
            java.nio.file.Files.createSymbolicLink(File(stick, from).toPath(), File(stick, to).toPath())
        }
        renamed("Films/film.avi", "Films/Film.avi")
        renamed("Films/disc.vob", "Films/DISC.vob")
        // And Android's index still has the old one of this.
        renamed("i.mp4", "I.mp4")
        lookLater()
        assertEquals(setOf("Films/Film.avi", "Films/DISC.vob", "i.mp4"), unit.paths(ID))
        unit.media.rows.clear()
        list("I.mp4")
        lookLater()
        val now = listOf("Films/Film.avi", "Films/DISC.vob", "I.mp4")
        assertEquals(now.toSet(), unit.paths(ID))
        assertEquals(before, now.map { unit.find(it)!!.id })
        assertEquals(List(3) { 7_000L }, now.map { unit.find(it)!!.positionMs })
        assertEquals("Film.avi", unit.find("Films/Film.avi")!!.fileName)
    }

    @Test
    fun aSecondCardFromBeforeGoes() = runBlocking {
        put("Film.avi")
        put("film.avi")
        start()
        assertEquals("really two", 2, unit.shown(ID).size)
        File(stick, "film.avi").delete()
        java.nio.file.Files.createSymbolicLink(File(stick, "film.avi").toPath(), File(stick, "Film.avi").toPath())
        lookLater()
        assertEquals(setOf("Film.avi"), unit.shown(ID))
    }

    // ---- Drives that do not answer

    @Test
    fun aDriveThatHangsHoldsUpNobody() = runBlocking {
        put("A/a.avi", tablet)
        put("t.mp4", tablet, listed = true)
        put("s.mp4", listed = true)
        put("B/b.avi")
        val goOn = CountDownLatch(1)
        unit.own.onList = { if (it == "${tablet.path}/A") goOn.await() }
        unit.media.volumes += ID
        unit.own.roots[ID] = stick
        unit.own.roots[BUILT_IN] = tablet
        unit.put(USB)
        library.start()
        unit.await("it hangs") { "${tablet.path}/A" in unit.own.listed }
        assertEquals("what the index has is there", setOf("t.mp4", "s.mp4"), unit.shown())
        unit.await("the other drive") { "B/b.avi" in unit.shown(ID) }
        // Nobody waits for it again, and no second look starts beside it.
        val from = System.nanoTime()
        repeat(3) { unit.scan() }
        assertTrue((System.nanoTime() - from) / 1_000_000 < 900)
        assertEquals(1, unit.own.listed.count { it.startsWith(tablet.path + "/") })
        goOn.countDown()
        Thread.sleep(50)
        unit.scan()
        assertEquals(setOf("A/a.avi", "t.mp4"), unit.shown(BUILT_IN))
    }

    @Test
    fun aWalkCanBeStoppedFromOutside() = runBlocking {
        put("A/a.avi")
        val goOn = CountDownLatch(1)
        unit.own.onList = { if (it.endsWith("/A")) goOn.await() }
        var result: Walk? = null
        unit.scope.launch { result = unit.own.walk(ID, stick) {} }
        unit.await("the walk") { unit.own.listed.any { it.endsWith("/A") } }
        val from = System.nanoTime()
        unit.own.stop(ID)
        unit.await("its end") { result != null }
        assertTrue("sooner than it gives up by itself", (System.nanoTime() - from) / 1_000_000 < 700)
        assertFalse(result!!.complete)
        goOn.countDown()
    }

    @Test
    fun aPartThatCannotBeReadIsNoClosedDrive() = runBlocking {
        put("A/a.avi")
        put("notes.txt")
        unit.own.refused += "/A"
        start()
        assertEquals(emptySet<String>(), unit.shown(ID))
        assertTrue("look again is of use", library.canSee(ID))
        assertNull(library.filesSeen(ID))
    }

    @Test
    fun whatCouldNotBeReadIsTriedOnceMore() = runBlocking {
        put("A/a.avi")
        put("b.avi")
        unit.own.refused += "/A"
        start()
        unit.own.refused.clear()
        unit.await("by itself") { "A/a.avi" in unit.shown(ID) }
        unit.own.refused += "/A"
        inFront()
        Thread.sleep(700)
        repeat(3) { indexChanges() }
        assertEquals("and not for ever", 1, walked().size)
        library.onBackground()
    }

    @Test
    fun aDriveThatLookedEmptyIsLookedAtAgain() = runBlocking {
        start()
        inFront()
        put("a.avi")
        indexChanges()
        unit.await("the film") { "a.avi" in unit.shown(ID) }
        unit.own.listed.clear()
        repeat(3) { indexChanges() }
        assertEquals("not even its first folder is listed each time", emptyList<String>(), unit.own.listed.filter { it == stick.path })
        library.onBackground()
    }

    // ---- The folder nobody has to pick

    @Test
    fun aDriveTheAppCanReadAsksForNoFolder() = runBlocking {
        put("notes.txt")
        unit.media.volumes -= ID
        start()
        unit.media.volumes -= ID
        lookLater()
        assertEquals("not even one without films", ScanState.Done, library.scan.value)
        assertNull("nor does Storage offer it", library.folderRequest(ID))
        assertEquals(1, library.filesSeen(ID))
        assertTrue(library.canSee(ID))
    }

    @Test
    fun aDriveThatOpensAMomentAfterThePermissionAsksForNoFolder() = runBlocking {
        // Android has long read the drive, so nothing else makes the library wait.
        unit.close()
        unit = TestUnit(TestUnit.quick.copy(graceMs = 0, openingMs = 600))
        put("a.avi")
        unit.own.refused += stick.name
        var first = 0L
        unit.own.onList = {
            if (first == 0L) first = System.nanoTime()
            if (System.nanoTime() - first > 500_000_000) unit.own.refused.clear()
        }
        picker()
        unit.own.roots[ID] = stick
        unit.put(USB)
        val states = CopyOnWriteArrayList<ScanState>()
        val watching = unit.scope.launch { library.scan.collect { states += it } }
        library.start()
        unit.await("the film") { "a.avi" in unit.shown(ID) }
        unit.await("the end") { library.scan.value == ScanState.Done }
        watching.cancel()
        assertTrue("$states", states.none { it is ScanState.NeedsFolder })
        assertNull(library.folderRequest(ID))
    }

    @Test
    fun aDriveTheAppCannotReadAsksAsBefore() = runBlocking {
        unit.documents.files += "$USB:a.avi"
        start(readable = false)
        unit.await("the question") { library.scan.value is ScanState.NeedsFolder }
        assertNotNull(library.folderRequest(ID))
        assertEquals(FolderAnswer.SAVED, library.useFolder(ID, TestUnit.tree("$USB:")))
        unit.scan()
        assertEquals(setOf("a.avi"), unit.shown(ID))
        assertTrue(uriOf("a.avi").startsWith("content://$DRIVES_AUTHORITY/"))
    }

    @Test
    fun aFolderPickedEarlierGivesNoFilmTwice() = runBlocking {
        put("A/a.avi")
        put("b.avi")
        unit.documents.files += listOf("$USB:A/", "$USB:A/a.avi", "$USB:b.avi")
        start(readable = false)
        library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.scan()
        val before = unit.find("A/a.avi")!!
        unit.own.roots[ID] = stick
        lookLater()
        assertEquals(setOf("A/a.avi", "b.avi"), unit.shown(ID))
        assertEquals(listOf(before.id, uri("A/a.avi")), unit.find("A/a.avi")!!.let { listOf(it.id, it.uri) })
        assertEquals("still ours", setOf(ID), library.folders.value)
        // With a folder that is not the whole drive, the walk still is.
        library.useFolder(ID, TestUnit.tree("$USB:A"))
        File(stick, "b.avi").delete()
        lookLater()
        assertEquals(setOf("A/a.avi"), unit.shown(ID))
    }

    // ---- Delete

    private fun toldToLookAgain(file: File) = file.path in ShadowMediaScannerConnection.getSavedPaths()

    @Test
    fun onTheTabletTheFileIsDeleted() = runBlocking {
        val a = put("Movies/a.avi", tablet)
        put("b.avi", tablet)
        start()
        val id = unit.find("Movies/a.avi")!!.id
        assertEquals(DeleteResult.NeedsPermission, library.delete(id))
        assertTrue(a.exists())
        unit.allowDelete()
        assertEquals(DeleteResult.Deleted, library.delete(id))
        assertFalse(a.exists())
        assertEquals("Android is not needed", emptyList<String>(), unit.media.inserted)
        unit.await("a row of it that nobody sees") { toldToLookAgain(a) }
        // Not from the last walk either.
        unit.tell(Intent.ACTION_MEDIA_SCANNER_FINISHED, "9999-0000")
        Thread.sleep(300)
        assertEquals(setOf("b.avi"), unit.paths(BUILT_IN))
    }

    @Test
    fun onADriveAndroidDeletesIt() = runBlocking {
        val avi = put("Films/a.avi")
        val vob = put("Films/b.vob", bytes = 70_000)
        unit.heads.starts["/Films/b.vob"] = pack
        put("c.avi")
        // Android keeps a row of it that it shows nobody.
        unit.media.rows += FakeMediaProvider.Row(ID, "Films/", "b.vob", mapOf("_data" to vob.path))
        start()
        assertEquals(3, unit.shown(ID).size)
        unit.allowDelete()
        for (file in listOf(avi, vob)) {
            assertEquals(file.name, DeleteResult.Deleted, library.delete(unit.find("Films/${file.name}")!!.id))
            assertFalse(file.name, file.exists())
            unit.await("another look at the old row") { toldToLookAgain(file) }
        }
        assertEquals(listOf(avi.path, vob.path, "${stick.path}/Films/./b.vob"), unit.media.inserted)
        assertEquals("no row of ours", listOf("b.vob" to FakeMediaProvider.NONE), unit.media.rows.map { it.name to it.kind })
        lookLater()
        assertEquals(setOf("c.avi"), unit.paths(ID))
    }

    @Test
    fun nothingMoreIsOpenedOnADriveThatGoes() = runBlocking {
        for (folder in listOf("A", "B", "C")) put("$folder/a.avi")
        val files = DriveFiles()
        val walk = FakeFiles(files)
        // The sign comes while the first folder after the root is read.
        walk.onList = { if (walk.listed.size == 2) files.cut(setOf(ID)) }
        val found = ArrayList<String>()
        val seen = walk.walk(ID, stick) { videos -> found += videos.map { it.path } }
        assertFalse("not all of it", seen.complete)
        assertEquals("the root and one folder", 2, walk.listed.size)
        assertEquals(0, files.count)
        assertEquals(emptyList<String>(), found)
        assertNull("not even the root", walk.list(ID, stick))
        // Back in, all of it is read again.
        files.back(ID)
        walk.onList = {}
        assertTrue(walk.walk(ID, stick) { videos -> found += videos.map { it.path } }.complete)
        assertEquals(setOf("A/a.avi", "B/a.avi", "C/a.avi"), found.toSet())
    }

    @Test
    fun aFolderBeingReadIsLetGoWhenItsDriveGoes() {
        // Enough to still be at it when the sign comes.
        repeat(3_000) { java.io.File(stick, "f$it.txt").createNewFile() }
        val files = DriveFiles()
        val walk = FileWalk(files)
        repeat(20) {
            var names: Array<String>? = emptyArray()
            val reader = kotlin.concurrent.thread { names = walk.list(ID, stick) }
            while (files.count == 0 && reader.isAlive) Thread.onSpinWait()
            val caught = files.count == 1
            files.cut(setOf(ID))
            assertEquals("nothing is held", 0, files.count)
            reader.join()
            if (caught && names == null) return
            files.back(ID)
        }
        throw AssertionError("the folder was never seen open")
    }

    @Test
    fun aFolderWithTheNameOfTheFilmStays() = runBlocking {
        val film = put("a.avi")
        put("c.avi")
        start()
        unit.allowDelete()
        val a = unit.find("a.avi")!!.id
        film.delete()
        film.mkdir()
        assertEquals(DeleteResult.Failed, library.delete(a))
        assertTrue(film.isDirectory)
        assertEquals(emptyList<String>(), unit.media.inserted)
    }

    @Test
    fun aFilmAndroidListsAsSomethingIsDeletedToo() = runBlocking {
        val divx = put("Films/b.divx")
        val row = FakeMediaProvider.Row(ID, "Films/", "b.divx", mapOf("_data" to divx.path), seen = true)
        unit.media.rows += row
        put("c.avi")
        start()
        assertTrue("known from the index", "/file/" in unit.find("Films/b.divx")!!.uri)
        unit.allowDelete()
        assertEquals(DeleteResult.Deleted, library.delete(unit.find("Films/b.divx")!!.id))
        assertFalse(divx.exists())
        assertEquals("no row of ours", listOf(row), unit.media.rows.toList())
        unit.await("another look at the old row, or the film is back at the next start") { toldToLookAgain(divx) }
        lookLater()
        assertEquals(setOf("c.avi"), unit.paths(ID))
    }

    @Test
    fun aDeleteThatFailsLeavesNothingBehind() = runBlocking {
        val a = put("a.avi")
        put("b.avi")
        start()
        unit.allowDelete()
        val id = unit.find("a.avi")!!.id
        // Android has the row out and leaves the file.
        unit.media.filesStay = true
        assertEquals(DeleteResult.Failed, library.delete(id))
        // And it does nothing at all, at first.
        unit.media.failures = 1
        assertEquals(DeleteResult.Failed, library.delete(id))
        assertTrue(a.exists())
        assertEquals("no row of ours", 0, unit.media.rows.size)
        lookLater(2)
        assertEquals(setOf("a.avi", "b.avi"), unit.shown(ID))
        assertEquals(uri("a.avi"), uriOf("a.avi"))
        unit.media.filesStay = false
        assertEquals(DeleteResult.Deleted, library.delete(id))
        assertFalse(a.exists())
    }

    @Test
    fun onAWriteProtectedDriveNothingIsTried() = runBlocking {
        put("a.avi")
        start(Environment.MEDIA_MOUNTED_READ_ONLY)
        val id = unit.find("a.avi")!!.id
        assertEquals("nobody is asked", DeleteResult.Failed, library.delete(id))
        unit.allowDelete()
        assertEquals(DeleteResult.Failed, library.delete(id))
        assertEquals(emptyList<String>(), unit.media.inserted)
        lookLater()
        assertEquals(setOf("a.avi"), unit.shown(ID))
    }

    @Test
    fun aFileThatIsGoneAlreadyIsNotThere() = runBlocking {
        val a = put("a.avi")
        put("b.avi")
        start()
        unit.allowDelete()
        a.delete()
        inFront()
        // The walk of that look has hidden it. Back, and gone again with nobody looking.
        put("a.avi")
        unit.scan()
        a.delete()
        assertEquals(DeleteResult.NotThere, library.delete(unit.find("a.avi")!!.id))
        indexChanges()
        assertEquals("the last walk does not bring it back", setOf("b.avi"), unit.shown(ID))
        assertEquals("and its row stays", 2, unit.paths(ID).size)
        library.onBackground()
    }

    @Test
    fun aFilmDeletedDuringAWalkStaysAway() = runBlocking {
        put("a.avi")
        for (i in 1..3) put("F$i/b.avi")
        start()
        unit.allowDelete()
        library.onForeground()
        unit.scan()
        val inside = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        unit.own.onList = {
            if (it.startsWith("${stick.path}/")) {
                inside.countDown()
                goOn.await()
            }
        }
        val id = unit.find("a.avi")!!.id
        unit.scope.launch { library.rescan() }
        unit.await("the walk is past it") { inside.count == 0L }
        assertEquals(DeleteResult.Deleted, library.delete(id))
        goOn.countDown()
        Thread.sleep(300)
        indexChanges()
        assertEquals(setOf("F1/b.avi", "F2/b.avi", "F3/b.avi"), unit.paths(ID))
        library.onBackground()
    }
}
