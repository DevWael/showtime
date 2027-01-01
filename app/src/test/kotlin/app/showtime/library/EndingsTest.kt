package app.showtime.library

import android.app.Application
import android.content.Intent
import android.os.Build
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.ScanState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

private const val USB = "1234-ABCD"
private const val ID = "1234-abcd"
private const val MB = 1_048_576L

/** Every kind of film file, by the way Android shows it and by the way through a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 33, 36])
class EndingsTest {
    private val unit = TestUnit()
    @After fun close() = unit.close()

    private val all = ("mp4 m4v mov qt 3gp 3g2 f4v mkv mk3d webm avi divx ts m2t m2ts mts tp trp mpg mpeg mpe m2p vob mod tod " +
        "flv wmv asf rm rmvb ogv ogm m2v").split(" ")

    /** Not videos to Android, so its index does not show them. From the tables in Android's source. */
    private val hidden = setOf("mk3d", "divx", "tp", "trp", "m2p", "vob", "mod", "tod", "rmvb", "ogm") +
        (if (Build.VERSION.SDK_INT < 30) setOf("f4v", "m2t", "m2v") else emptySet()) +
        if (Build.VERSION.SDK_INT >= 33) setOf("rm") else emptySet()

    private fun stream(step: Int, from: Int = 0) = ByteArray(2_000) { if (it >= from && (it - from) % step == 0) 0x47 else 1 }
    private val pack = byteArrayOf(0, 0, 1, 0xBA.toByte()) + ByteArray(100)
    private fun startOf(ending: String) = when (ending) {
        "ts", "tp", "trp", "tod" -> stream(188, from = 40)
        "m2t" -> stream(188)
        "mts" -> stream(192, from = 4)
        "rm" -> ".RMF".toByteArray() + ByteArray(100)
        else -> pack
    }

    /** Half of them in capitals, as cameras and Windows write them. */
    private fun fileName(i: Int, ending: String) = "film$i." + if (i % 2 == 0) ending.uppercase(Locale.ROOT) else ending
    private val names = all.mapIndexed(::fileName)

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

    private fun start() {
        unit.library.start()
        unit.await("the first scan") { unit.library.scan.value == ScanState.Done || unit.library.scan.value is ScanState.NeedsFolder }
    }

    private fun openFolder() = runBlocking {
        unit.library.useFolder(ID, TestUnit.tree("$USB:"))
        unit.scan()
    }

    private fun onTheStick(name: String, size: Long = MB, head: ByteArray? = null) {
        unit.documents.files += "$USB:$name"
        unit.documents.sizes["$USB:$name"] = size
        if (head != null) unit.heads.starts["$USB:$name"] = head
    }

    @Test
    fun theIndexGivesAllItShows() = runBlocking {
        for ((i, name) in names.withIndex()) {
            val row = unit.video(BUILT_IN, name, "_size" to MB, "duration" to null)
            unit.heads.starts["/${row.id}"] = startOf(all[i])
        }
        start()
        unit.scan()
        val expected = names.filterIndexed { i, _ -> all[i] !in hidden }.toSet()
        assertEquals(expected, unit.paths(BUILT_IN))
        if ("rm" !in hidden) {
            val rm = unit.db.videos().let { unit.find(names[all.indexOf("rm")])!! }
            assertTrue(rm.uri, "/audio/media/" in rm.uri)
            val asks = unit.library.delete(rm.id)
            assertTrue("$asks", if (TestUnit.newDelete) asks is DeleteResult.NeedsConsent else asks == DeleteResult.NeedsPermission)
        }
    }

    @Test
    fun aFolderGivesThemAll() = runBlocking {
        picker()
        unit.put(USB)
        names.forEachIndexed { i, name -> onTheStick(name, head = startOf(all[i])) }
        start()
        openFolder()
        assertEquals(names.toSet(), unit.paths(ID))
        for (name in names) assertEquals(name.substringBefore('.').replaceFirstChar { it.uppercase() }, unit.find(name)!!.title)
    }

    @Test
    fun aFolderAddsWhatTheIndexHides() = runBlocking {
        picker()
        unit.media.volumes += ID
        unit.put(USB)
        names.forEachIndexed { i, name ->
            unit.heads.starts["/${unit.video(ID, name, "_size" to MB).id}"] = startOf(all[i])
            onTheStick(name, head = startOf(all[i]))
        }
        start()
        unit.scan()
        assertEquals("no question: this drive is listed", ScanState.Done, unit.library.scan.value)
        assertEquals(names.size - hidden.size, unit.paths(ID).size)
        openFolder()
        assertEquals(names.toSet(), unit.paths(ID))
    }

    @Test
    fun whatIsNoFilmIsLeftOut() = runBlocking {
        picker()
        unit.media.volumes += ID
        unit.put(USB)
        val code = "import { Guide } from './guide'\n".repeat(60).toByteArray()
        val song = ByteArray(1_084) { 32 } + "M.K.".toByteArray() + ByteArray(2_000)
        val not = mapOf("app.ts" to code, "module.MTS" to code, "axelf.mod" to song, "notes.rm" to code, "go.tod" to code)
        for ((name, head) in not) onTheStick(name, head = head)
        // Too small to bother.
        onTheStick("index.ts", size = 2_000)
        onTheStick("VIDEO_TS.VOB", head = pack)
        onTheStick("VTS_01_0.VOB", head = pack)
        onTheStick("VTS_01_1.VOB", head = pack)
        // The index calls every .ts a video.
        unit.heads.starts["/${unit.video(ID, "listed.ts", "_size" to MB, "duration" to null).id}"] = code
        unit.video(ID, "small.ts", "_size" to 900L, "duration" to null)
        start()
        openFolder()
        assertEquals(setOf("VTS_01_1.VOB"), unit.paths(ID))
        assertFalse(unit.heads.read.any { "index.ts" in it })
        val before = unit.heads.read.size
        unit.scan()
        assertEquals("looked at once", before, unit.heads.read.size)
        assertEquals(0, unit.files.count)
    }

    @Test
    fun aReadErrorIsNoProof() = runBlocking {
        picker()
        unit.put(USB)
        onTheStick("show.ts", head = stream(188))
        start()
        openFolder()
        val film = unit.find("show.ts")!!
        unit.store.savePosition(film.id, 3_000)
        // Changed, so it has to be looked at again, and now it cannot be read.
        unit.documents.sizes["$USB:show.ts"] = MB * 2
        unit.heads.starts.clear()
        repeat(3) {
            unit.later += 60_000
            unit.scan()
        }
        assertEquals(setOf("show.ts"), unit.paths(ID))
        unit.heads.starts["$USB:show.ts"] = stream(188)
        unit.scan()
        val now = unit.find("show.ts")!!
        assertEquals(listOf(film.id, 3_000, MB * 2), listOf(now.id, now.positionMs, now.sizeBytes))
    }

    @Test
    fun anIndexThatOnlyAnswersForVideosDropsNothing() = runBlocking {
        unit.heads.starts["/${unit.video(BUILT_IN, "old.rm", "_size" to MB).id}"] = startOf("rm")
        unit.video(BUILT_IN, "a.mp4")
        start()
        val before = unit.paths(BUILT_IN)
        unit.media.filesFail = true
        repeat(2) {
            unit.later += 60_000
            unit.scan()
        }
        assertEquals(before, unit.paths(BUILT_IN))
    }

    @Test
    fun theStartOfAFile() {
        for (step in listOf(188, 192, 204)) for (from in listOf(0, 4, 187)) assertTrue("$step $from", startsLikeAFilm(stream(step, from)))
        assertTrue(startsLikeAFilm(pack))
        assertFalse(startsLikeAFilm(ByteArray(0)))
        assertFalse(startsLikeAFilm(ByteArray(2_000)))
        assertFalse("one G is not a stream", startsLikeAFilm("Guide\n".toByteArray() + ByteArray(1_500) { 32 }))
        assertFalse("words of an even length", startsLikeAFilm("import { Guide } from './guide'\n".repeat(60).toByteArray()))
        assertFalse("too short to tell", startsLikeAFilm(stream(188).copyOf(900)))
    }

    @Test
    fun theStartIsReadFromTheFile() {
        val file = File.createTempFile("head", ".ts").apply { writeBytes(stream(188)) }
        var held: java.io.Closeable? = null
        val heads = SystemFileHeads(unit.app.contentResolver)
        val head = heads.read(android.net.Uri.fromFile(file).toString(), HEAD_BYTES) { held = it }
        assertEquals(HEAD_BYTES, head.size)
        assertTrue(startsLikeAFilm(head))
        assertTrue(held != null)
        file.writeBytes(ByteArray(10))
        assertEquals(10, heads.read(android.net.Uri.fromFile(file).toString(), HEAD_BYTES) {}.size)
        file.delete()
    }
}
