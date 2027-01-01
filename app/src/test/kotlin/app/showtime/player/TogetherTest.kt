@file:OptIn(UnstableApi::class)

package app.showtime.player

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.ShadowMediaCodecConfig
import app.showtime.core.model.ScanState
import app.showtime.core.model.Video
import app.showtime.core.model.WhenCarStarts
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.core.nav.RealAppGraph
import app.showtime.core.nav.ShowtimeRoot
import app.showtime.library.TestUnit
import app.showtime.player.film.FilmSession
import java.io.File
import java.io.FileNotFoundException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

private const val LENGTH = 40_000L
private const val STICK = "1234-ABCD"
private const val TABLET = "external_primary"

/** What Android knows of the files on the drives. The files are real. */
private object Disk {
    lateinit var root: File
    val ids = ConcurrentHashMap<String, Long>()
    private var next = 1L

    /** Drives Android can open files on. It gets there a while after it says that a drive is in. */
    val attached = CopyOnWriteArrayList<String>()

    /** Android lets the app see films only through a folder. */
    @Volatile var onlyFolders = false

    fun clear(folder: File) {
        root = folder
        ids.clear()
        attached.clear()
        attached += TABLET
        onlyFolders = false
    }

    fun put(volume: String, path: String, data: ByteArray) {
        File(root, "${volume.lowercase()}/$path").apply { parentFile!!.mkdirs(); writeBytes(data) }
        ids["${volume.lowercase()}/$path"] = next++
    }

    /** Android reads a drive afresh, and every file gets another number. */
    fun renumber() = ids.keys.forEach { ids[it] = next++ }
    fun file(key: String, volume: String): ParcelFileDescriptor {
        if (volume.lowercase() !in attached) throw FileNotFoundException("$volume is not there")
        return ParcelFileDescriptor.open(File(root, key), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    /** Files of films this process really holds open. */
    fun open(volume: String) = File("/proc/self/fd").listFiles().orEmpty()
        .mapNotNull { runCatching { it.canonicalPath }.getOrNull() }.filter { it.startsWith(File(root, volume.lowercase()).canonicalPath) }
}

abstract class Files : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "video/x-matroska"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

class MediaFiles : Files() {
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
        val answer = MatrixCursor(columns)
        val parts = uri.pathSegments
        if (parts.last() == "media_scanner" || Disk.onlyFolders) return answer
        if (parts[0] !in Disk.attached) throw IllegalArgumentException("Volume ${parts[0]} not found")
        val id = parts.last().toLongOrNull()
        for ((key, number) in Disk.ids) {
            val path = key.substringAfter('/')
            val name = path.substringAfterLast('/')
            val film = !name.endsWith(".srt")
            val folder = path.substringBeforeLast('/', "") + "/"
            if (key.substringBefore('/') != parts[0] || id != null && id != number) continue
            if (parts[1] == "video" && !film || parts[1] == "audio" || where?.contains("media_type") == true) continue
            // Android 10 tells nobody about them.
            if (!film && Build.VERSION.SDK_INT == 29) continue
            if (where?.startsWith("relative_path") == true && args!![0] != folder) continue
            val all = mapOf(
                "_id" to number, "_display_name" to name, "relative_path" to folder, "_size" to File(Disk.root, key).length(),
                "duration" to LENGTH, "width" to 1920, "height" to 804, "date_added" to 100L, "date_modified" to 200L,
                "volume_name" to parts[0], "_data" to File(Disk.root, key).path,
            )
            answer.addRow(columns!!.map { all[it] })
        }
        return answer
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val key = Disk.ids.entries.find { it.value == uri.lastPathSegment!!.toLong() }?.key ?: throw FileNotFoundException("$uri")
        if (key.substringBefore('/') !in Disk.attached) throw IllegalArgumentException("Volume ${key.substringBefore('/')} not found")
        return Disk.file(key, key.substringBefore('/'))
    }
}

class FolderFiles : Files() {
    private fun file(id: String) = File(Disk.root, id.substringBefore(':').lowercase() + "/" + id.substringAfter(':'))
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
        val answer = MatrixCursor(columns)
        val id = DocumentsContract.getDocumentId(uri)
        if (id.substringBefore(':').lowercase() !in Disk.attached) return answer
        val here = file(id)
        val found = if (uri.lastPathSegment == "children") here.listFiles().orEmpty().toList() else listOfNotNull(here.takeIf { it.exists() })
        for (f in found) {
            val path = f.path.removePrefix(file(id.substringBefore(':') + ":").path).trim('/')
            val all = mapOf(
                "document_id" to id.substringBefore(':') + ":" + path, "_display_name" to f.name,
                "mime_type" to if (f.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream",
                "_size" to f.length(), "last_modified" to 200_000L,
            )
            answer.addRow(columns!!.map { all[it] })
        }
        return answer
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = DocumentsContract.getDocumentId(uri)
        return Disk.file(id.substringBefore(':').lowercase() + "/" + id.substringAfter(':'), id.substringBefore(':'))
    }
}

/** Android's reader of single pictures. It has one for every moment. */
@Implements(MediaMetadataRetriever::class)
class PicturesOfFilms {
    @Implementation fun setDataSource(@Suppress("unused") file: java.io.FileDescriptor) = Unit
    @Implementation fun extractMetadata(key: Int): String? = when (key) {
        MediaMetadataRetriever.METADATA_KEY_DURATION -> LENGTH.toString()
        MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH -> "1920"
        MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT -> "804"
        else -> null
    }

    @Implementation fun getFrameAtTime(us: Long, @Suppress("unused") option: Int): Bitmap = picture(us, 1920, 804)
    @Implementation fun getScaledFrameAtTime(us: Long, @Suppress("unused") option: Int, width: Int, height: Int): Bitmap = picture(us, width, height)
    @Implementation fun release() = Unit
    private fun picture(us: Long, width: Int, height: Int): Bitmap {
        asked += us / 1_000
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }
    }

    companion object {
        val asked = CopyOnWriteArrayList<Long>()
    }
}

/**
 * The app as it is, with the real library, list, settings, database, pictures and player. Only Android's side of it is
 * pretend: its drives, its index, its folder picker and its decoders.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w1280dp-h720dp-land-mdpi", shadows = [PicturesOfFilms::class])
class TogetherTest {
    @get:Rule(order = 0)
    val decoders: ShadowMediaCodecConfig = ShadowMediaCodecConfig.withAllDefaultSupportedCodecs()

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var unit: TestUnit
    private lateinit var graph: RealAppGraph
    private val session get() = graph.player as FilmSession
    private val film get() = session.film.value
    private val here get() = graph.navigator.stack.value.last().destination
    private val place get() = session.player.value?.currentPosition ?: -1
    private val data = TestMedia.mkv(
        LENGTH, TestMedia.chapters(listOf(TestMedia.Mark(0, "Start"), TestMedia.Mark(20_000, "Middle"))), videoCodec = "V_VP9",
    )

    @Before
    fun begin() {
        // Robolectric's own code looks up its classes the first time it needs them, and brings the whole run down when
        // that is on a thread of a player or a database. So here, before there is any.
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(java.nio.ByteBuffer.allocate(4))
        unit = TestUnit()
        Disk.clear(File(unit.app.cacheDir, "drives").apply { mkdirs() })
        // In place of the ones without files.
        Robolectric.buildContentProvider(MediaFiles::class.java).create(MediaStore.AUTHORITY)
        Robolectric.buildContentProvider(FolderFiles::class.java).create("com.android.externalstorage.documents")
        PicturesOfFilms.asked.clear()
    }

    @After
    fun end() {
        graph.modules.all.forEach { it.onBackground() }
        graph.scope.cancel()
        run(100)
        graph.database.close()
        unit.close()
    }

    private fun start(stick: Boolean = true) {
        if (stick) {
            Disk.attached += STICK.lowercase()
            unit.put(STICK)
        }
        graph = RealAppGraph(unit.app)
        runBlocking { graph.settings.update { it.copy(welcomed = true) } }
        graph.modules.all.forEach { it.onAppStart() }
        graph.modules.all.forEach { it.onForeground() }
        compose.setContent { ShowtimeRoot(graph) }
        until("the start picture is gone") { compose.onAllNodes(hasContentDescription("Showtime")).fetchSemanticsNodes().isEmpty() }
    }

    private fun run(ms: Long) = repeat((ms / 20).toInt()) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
        Thread.sleep(pace)
    }

    /** How long 20 ms take. With 20 the clocks of the library and of the player go alike. */
    private var pace = 1L

    /** Much here waits for real threads, so the limit is real time. */
    private fun until(what: String, seconds: Int = 40, done: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!done()) {
            if (System.nanoTime() > end) {
                error("Waited in vain until $what. Page $here, place $place, playing ${film.playing}, film ${film.video}, scan ${graph.library.scan.value}, error ${session.player.value?.playerError}, state ${session.player.value?.run { "$playbackState ready $playWhenReady playing $isPlaying loading $isLoading buffered $totalBufferedDuration why $playbackSuppressionReason visible ${film.visible} tracks ${currentTracks.groups.map { it.type to it.isSelected }}" }}")
            }
            run(40)
            // Gives the real delays of the library time without letting hours pass here.
            Thread.sleep(2)
            // What the pages wait for only goes on in here.
            compose.waitForIdle()
        }
        compose.waitForIdle()
    }

    private fun all(): List<Video> = runBlocking { graph.videos.observe().first() }
    private fun find(name: String): Video = all().single { it.fileName == name }
    private fun stored(id: Long) = runBlocking { graph.videos.find(id) }!!.positionMs
    private fun near(expected: Long, actual: Long, by: Long = 1_500) = assertTrue("$actual is not near $expected", actual in expected - by..expected + by)

    private fun known(name: String): Video {
        until("$name is in the library") { all().any { it.fileName == name && it.durationMs > 0 } }
        return find(name)
    }

    private fun tap(words: String) {
        run(600)
        compose.onAllNodesWithText(words).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun tapLabel(words: String) {
        run(600)
        compose.onNodeWithContentDescription(words).performClick()
        compose.waitForIdle()
    }

    private fun back() {
        run(600)
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun hide(volume: String, path: String) = graph.modules.library.hidden.hide(volume, listOf(path))
    private fun on(f: () -> Unit) = compose.runOnUiThread(f).also { compose.waitForIdle() }
    private fun plays(id: Long, from: Long = 0) = until("film $id plays from $from") {
        film.video?.id == id && session.player.value?.isPlaying == true && place in from..from + 4_000
    }

    private fun play(id: Long, at: Long? = null) {
        on { graph.navigator.go(Destination.Player(id, at)) }
        plays(id, at ?: 0)
    }

    private fun pullOut() {
        Disk.attached -= STICK.lowercase()
        unit.pullOut(STICK)
    }

    private fun plugIn(readAfterMs: Long = 0, otherNumbers: Boolean = false) {
        if (otherNumbers) Disk.renumber()
        unit.plugIn(STICK)
        repeat((readAfterMs / 200).toInt()) {
            run(200)
            compose.waitForIdle()
        }
        Disk.attached += STICK.lowercase()
        unit.tell(Intent.ACTION_MEDIA_SCANNER_FINISHED, STICK)
    }

    // ---- In and out

    @Test
    fun `from Home into the film, back, on from there, and from the start`() {
        Disk.put(STICK, "Films/Lake.mkv", data)
        start()
        val lake = known("Lake.mkv")
        until("Home shows it") { compose.onAllNodesWithText("Play").fetchSemanticsNodes().isNotEmpty() }
        tap("Play")
        plays(lake.id)
        on { session.seekTo(15_000) }
        until("it plays there") { place > 16_000 }
        back()
        until("the place is kept") { stored(lake.id) > 15_500 }
        assertEquals(Destination.Home, here)
        assertNull(session.player.value)
        tap("Resume")
        plays(lake.id, 15_500)
        tapLabel("Back")
        until("Home is back") { here == Destination.Home }
        tap("Start over")
        plays(lake.id)
        back()
        // The page of the film.
        on { session.seekTo(0); graph.navigator.go(Destination.Film(lake.id)) }
        runBlocking { graph.videos.savePosition(lake.id, 22_000) }
        until("its page knows") { compose.onAllNodesWithText("Resume").fetchSemanticsNodes().isNotEmpty() }
        tap("Resume")
        plays(lake.id, 21_500)
        back()
        assertEquals(Destination.Film(lake.id), here)
        tap("Start over")
        plays(lake.id)
    }

    // ---- A drive that goes

    @Test
    fun `a drive pulled out while its film plays, and put back`() {
        Disk.put(STICK, "Films/Lake.mkv", data)
        start()
        val lake = known("Lake.mkv")
        play(lake.id, 12_000)
        pullOut()
        until("it says so") { here is Destination.Unplugged }
        near(12_000, (here as Destination.Unplugged).positionMs, 4_000)
        until("every file is closed") { Disk.open(STICK).isEmpty() }
        val at = (here as Destination.Unplugged).positionMs
        run(2_000)
        plugIn()
        until("it goes on") { place >= at - 200 && session.player.value?.isPlaying == true }
        assertEquals(Destination.Player(lake.id, at), here)
    }

    private fun playLong(): Video {
        // Too long to be read in one go.
        Disk.put(STICK, "Films/Lake.mp4", FilmKinds.mp4(900_000, "isom"))
        start()
        val lake = known("Lake.mp4")
        on { graph.navigator.go(Destination.Player(lake.id, 5_000)) }
        until("the player is there") { session.player.value != null && view()?.surfaceTextureListener != null }
        // A film that is not read to its end waits for somewhere to be drawn.
        view()!!.surfaceTextureListener!!.onSurfaceTextureAvailable(SurfaceTexture(0), 1280, 533)
        plays(lake.id, 5_000)
        return lake
    }

    @Test
    fun `pulled out with a finger on the bar every file is shut, before the main thread has had a turn`() {
        val lake = playLong()
        PicturesOfFilms.asked.clear()
        run(600)
        compose.onRoot().performTouchInput { down(Offset(700f, 684f)) }
        run(400)
        compose.onRoot().performTouchInput { moveTo(Offset(876f, 684f)) }
        until("pictures of the place under the finger") { PicturesOfFilms.asked.isNotEmpty() }
        assertTrue("the film, and the one who makes the pictures: ${Disk.open(STICK)}", Disk.open(STICK).size >= 2)
        val at = place
        unit.offTheList(STICK)
        unit.app.sendBroadcast(Intent(Intent.ACTION_MEDIA_EJECT, Uri.parse("file:///storage/$STICK")))
        // This is the main thread. It does nothing but wait.
        val end = System.nanoTime() + 3_000_000_000
        while (Disk.open(STICK).isNotEmpty() && System.nanoTime() < end) Thread.sleep(2)
        assertEquals(emptyList<String>(), Disk.open(STICK))
        until("it says so") { here is Destination.Unplugged }
        near(at, (here as Destination.Unplugged).positionMs, 300)
        until("the place is kept") { stored(lake.id) == (here as Destination.Unplugged).positionMs }
        compose.onRoot().performTouchInput { up() }
        run(1_000)
        assertTrue("and it stays so: $here", here is Destination.Unplugged)
        assertEquals(emptyList<String>(), Disk.open(STICK))
    }

    @Test
    fun `a drive that stays after all plays again`() {
        playLong()
        // The sign, and nothing after it.
        unit.tell(Intent.ACTION_MEDIA_EJECT, STICK)
        until("it says so") { here is Destination.Unplugged }
        val at = (here as Destination.Unplugged).positionMs
        pace = 20
        until("it goes on") {
            assertFalse("It said: $here", here is Destination.CantPlay)
            session.player.value?.isPlaying == true && place >= at - 200
        }
        assertTrue(Disk.open(STICK).isNotEmpty())
    }

    @Test
    fun `Android takes a while to read the drive, and then knows the film under another number`() {
        Disk.put(STICK, "Films/Lake.mkv", data)
        start()
        val lake = known("Lake.mkv")
        play(lake.id, 12_000)
        pullOut()
        until("it says so") { here is Destination.Unplugged }
        pace = 20
        run(1_000)
        plugIn(readAfterMs = 12_000, otherNumbers = true)
        until("it goes on") {
            assertFalse("It said: $here", here is Destination.CantPlay)
            place > 11_500 && session.player.value?.isPlaying == true
        }
        assertEquals("The same film", lake.id, find("Lake.mkv").id)
    }

    @Test
    fun `a paused film comes back paused`() {
        Disk.put(STICK, "Films/Lake.mkv", data)
        start()
        val lake = known("Lake.mkv")
        // Not even then: it was the viewer who paused it.
        runBlocking { graph.settings.update { it.copy(whenCarStarts = WhenCarStarts.START_PLAYING) } }
        play(lake.id, 12_000)
        on { session.pause() }
        pullOut()
        until("it says so") { here is Destination.Unplugged }
        plugIn()
        until("it is back") { session.player.value?.playbackState == androidx.media3.common.Player.STATE_READY }
        run(1_000)
        assertFalse(session.player.value!!.isPlaying)
        assertFalse(film.playing)
        near(12_500, place)
    }

    @Test
    fun `after the car was off the drive comes later, and the film still waits for the viewer`() {
        Disk.put(STICK, "Films/Lake.mkv", data)
        start()
        val lake = known("Lake.mkv")
        play(lake.id, 12_000)
        on { graph.modules.all.forEach { it.onBackground() } }
        pullOut()
        run(500)
        on { graph.modules.all.forEach { it.onForeground() } }
        until("it says so") { here is Destination.Unplugged }
        plugIn()
        until("it is back") { session.player.value?.playbackState == androidx.media3.common.Player.STATE_READY }
        run(1_000)
        assertFalse("Stay paused is the setting", session.player.value!!.isPlaying)
        runBlocking { graph.settings.update { it.copy(whenCarStarts = WhenCarStarts.START_PLAYING) } }
        on { session.play() }
        on { graph.modules.all.forEach { it.onBackground() } }
        pullOut()
        run(500)
        on { graph.modules.all.forEach { it.onForeground() } }
        until("it says so") { here is Destination.Unplugged }
        plugIn()
        until("it plays") { session.player.value?.isPlaying == true }
    }

    @Test
    fun `the drive of the finished film goes, and the next one plays from the tablet`() {
        Disk.put(STICK, "Films/Lake.mkv", data)
        Disk.put(TABLET, "Movies/Sea.mkv", data)
        start()
        val lake = known("Lake.mkv")
        val sea = known("Sea.mkv")
        runBlocking { graph.queue.add(sea.id) }
        play(lake.id, LENGTH - 2_000)
        until("it is over") { film.ending != null }
        pullOut()
        run(1_000)
        assertTrue("$here", here is Destination.Player)
        plays(sea.id)
        until("the files of the drive are closed") { Disk.open(STICK).isEmpty() }
    }

    @Test
    fun `the drive of the next film goes while the end page waits`() {
        Disk.put(STICK, "Films/Lake.mkv", data)
        Disk.put(TABLET, "Movies/Sea.mkv", data)
        start()
        val lake = known("Lake.mkv")
        val sea = known("Sea.mkv")
        runBlocking { graph.queue.add(lake.id) }
        play(sea.id, LENGTH - 2_000)
        until("it is over") { film.ending != null }
        pullOut()
        until("nothing is promised any more") { here == Destination.QueueEnd(sea.id) }
        assertEquals("It waits in the list for its drive", 1, graph.queue.entries.value.size)
    }

    @Test
    fun `Eject finds every file closed`() {
        // Too long to be read in one go.
        Disk.put(STICK, "Films/Lake.mp4", FilmKinds.mp4(900_000, "isom"))
        start()
        val lake = known("Lake.mp4")
        on { graph.navigator.go(Destination.Player(lake.id, 5_000)) }
        until("the player is there") { session.player.value != null && view()?.surfaceTextureListener != null }
        // A film that is not read to its end waits for somewhere to be drawn.
        view()!!.surfaceTextureListener!!.onSurfaceTextureAvailable(SurfaceTexture(0), 1280, 533)
        plays(lake.id, 5_000)
        var open: List<String>? = null
        assertTrue("It is being read", Disk.open(STICK).isNotEmpty())
        on {
            graph.player.releaseVolume(STICK.lowercase())
            open = Disk.open(STICK)
        }
        assertEquals("Open when it says it is done", emptyList<String>(), open)
        assertFalse("$here", here is Destination.Player)
        assertNull(session.player.value)
        near(5_500, stored(lake.id), 4_000)
    }

    // ---- A film that goes

    @Test
    fun `a film the library removes while it plays goes on, and everything in the player still works`() {
        Disk.put(TABLET, "Movies/Lake.mkv", data)
        Disk.put(TABLET, "Movies/Lake.en.srt", "1\n00:00:01,000 --> 00:00:39,000\nHello\n".toByteArray())
        Disk.put(TABLET, "Movies/Sea.mkv", data)
        start()
        val lake = known("Lake.mkv")
        val sea = known("Sea.mkv")
        runBlocking { graph.queue.add(sea.id) }
        play(lake.id, 5_000)
        until("its subtitles are there") { film.subtitles.isNotEmpty() }
        runBlocking { graph.videos.remove(lake.id) }
        run(500)
        on { session.pickSubtitle(film.subtitles.first()) }
        until("the line is there") { session.lines.value.isNotEmpty() }
        on { session.moveSubtitles(500) }
        on { session.pickSubtitle(null) }
        on { session.pause() }
        on { session.seekTo(LENGTH - 2_000) }
        on { session.play() }
        plays(sea.id)
    }

    @Test
    fun `a next film that is hidden or removed is not promised`() {
        for (name in listOf("Lake", "Sea", "Hill", "Wood")) Disk.put(TABLET, "Movies/$name.mkv", data)
        start()
        val films = listOf("Lake", "Sea", "Hill", "Wood").map { known("$it.mkv") }
        runBlocking { graph.settings.update { it.copy(playOneAfterAnother = false) } }
        films.drop(1).forEach { runBlocking { graph.queue.add(it.id) } }
        play(films[0].id, LENGTH - 2_000)
        until("it is over") { film.ending != null }
        assertEquals(films[1].id, film.ending!!.next.id)
        hide(TABLET, "Movies/Sea.mkv")
        until("the one after it") { film.ending?.next?.id == films[2].id }
        runBlocking { graph.videos.remove(films[2].id) }
        until("the last one") { film.ending?.next?.id == films[3].id }
        on { session.playNext() }
        plays(films[3].id)
    }

    @Test
    fun `a film that is hidden while it plays goes on, and can be opened again`() {
        Disk.put(TABLET, "Movies/Lake.mkv", data)
        start()
        val lake = known("Lake.mkv")
        play(lake.id, 5_000)
        hide(TABLET, "Movies/Lake.mkv")
        until("the library does not show it") { all().isEmpty() }
        run(3_000)
        assertTrue(session.player.value!!.isPlaying)
        on { graph.modules.all.forEach { it.onBackground() } }
        run(200)
        on { graph.modules.all.forEach { it.onForeground() } }
        until("it is open again") { session.player.value?.playbackState == androidx.media3.common.Player.STATE_READY }
    }

    @Test
    fun `a file deleted elsewhere is said to be gone`() {
        Disk.put(TABLET, "Movies/Lake.mkv", data)
        start()
        val lake = known("Lake.mkv")
        // No search may still be going on: it would hide the film before the player has it.
        val searched = graph.scope.launch { graph.library.rescan() }
        until("the library is at rest") { searched.isCompleted && graph.library.scan.value == ScanState.Done }
        assertEquals("it is still shown", listOf(lake.id), all().map { it.id })
        Disk.ids.clear()
        on { graph.navigator.go(Destination.Player(lake.id)) }
        until("it says so", seconds = 60) { here is Destination.CantPlay }
        assertEquals(CantPlayReason.GONE, (here as Destination.CantPlay).reason)
    }

    // ---- However a film was found

    private fun view(v: View = compose.activity.window.decorView): TextureView? =
        v as? TextureView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { view(g.getChildAt(it)) } }

    private fun everythingBeside(name: String, address: String) {
        val lake = known(name)
        assertTrue(lake.uri, lake.uri.startsWith(address))
        play(lake.id, 2_000)
        view()!!.surfaceTextureListener!!.onSurfaceTextureAvailable(SurfaceTexture(0), 1280, 533)
        until("the picture is there") { film.visible }
        until("its chapters") { film.chapters.list.map { it.title } == listOf("Start", "Middle") }
        until("the file beside it, and not the other film's") { film.subtitles.size == 1 }
        on { session.pickSubtitle(film.subtitles.single()) }
        until("its line") { session.lines.value.map { it.text.toString() } == listOf("Hello") }

        PicturesOfFilms.asked.clear()
        on { session.seekTo(3_000) }
        run(600)
        compose.onRoot().performTouchInput { down(Offset(700f, 684f)) }
        run(400)
        compose.onRoot().performTouchInput { moveTo(Offset(876f, 684f)) }
        until("pictures of the place under the finger") { PicturesOfFilms.asked.any { it in 19_000..21_000 } }
        compose.onRoot().performTouchInput { up() }
        until("it plays there") { place > 19_000 && session.player.value!!.isPlaying }
    }

    private fun withSubtitles(volume: String) {
        Disk.put(volume, "Films/Lake.mkv", data)
        Disk.put(volume, "Films/Lake.en.srt", "1\n00:00:01,000 --> 00:00:39,000\nHello\n".toByteArray())
        Disk.put(volume, "Films/Lakeside.srt", "1\n00:00:01,000 --> 00:00:39,000\nNo\n".toByteArray())
    }

    @Test
    @Config(sdk = [29, 33, 36])
    fun `a film from Android's index has its chapters, pictures and subtitles`() {
        withSubtitles(STICK)
        start()
        everythingBeside("Lake.mkv", "content://media/1234-abcd/video/media/")
    }

    @Test
    @Config(sdk = [29])
    fun `and so has one that only the app's own walk finds, and its words`() {
        val films = File(android.os.Environment.getExternalStorageDirectory(), "Films").apply { mkdirs() }
        // All that means something else in an address.
        File(films, "Lake #1 50%25?.mkv").writeBytes(data)
        File(films, "Lake #1 50%25?.en.srt").writeText("1\n00:00:01,000 --> 00:00:39,000\nHello\n")
        File(films, "Lake #1.srt").writeText("1\n00:00:01,000 --> 00:00:39,000\nNo\n")
        start(stick = false)
        everythingBeside("Lake #1 50%25?.mkv", "file:///")
        back()
        until("its words are found") { runBlocking { graph.spokenLines.find("hello") }.isNotEmpty() }
        films.deleteRecursively()
    }

    @Test
    fun `and so has one from a folder the viewer picked`() {
        withSubtitles(STICK)
        Disk.onlyFolders = true
        start()
        val tree = TestUnit.tree("$STICK:")
        until("the drive is known") { graph.library.volumes.value.any { it.id == STICK.lowercase() } }
        on { graph.scope.launch { graph.library.useFolder(STICK.lowercase(), tree) } }
        everythingBeside("Lake.mkv", "content://com.android.externalstorage.documents/tree/")
    }
}
