package app.showtime.search

import android.app.Application
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.data.VideoRow
import app.showtime.core.data.VolumeRow
import app.showtime.core.model.PlayerState
import app.showtime.core.model.ScanState
import app.showtime.core.model.VolumeKind
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.Samples
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When the reading of subtitles may go on, in the app as it is put together. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SearchModuleTest {
    @get:Rule val folder = TemporaryFolder()
    private val graph = FakeAppGraph(ApplicationProvider.getApplicationContext())
    private val module get() = graph.modules.search

    @Before
    fun oneFilm() = runBlocking {
        val file = File(folder.root, "film.mkv").apply { writeBytes(SearchModuleTest::class.java.getResourceAsStream("/subtitles/two-tracks.mkv")!!.readBytes()) }
        val uri = Uri.fromFile(file).toString()
        graph.database.volumes().upsert(VolumeRow("usb", VolumeKind.USB, true, 1, 1, 0))
        graph.database.videos().insert(
            VideoRow(
                id = 2, volumeId = "usb", path = "film.mkv", uri = uri, title = "Film", fileName = "film.mkv", folder = null, durationMs = 1,
                width = 1, height = 1, sizeBytes = 1, addedAt = 1, modifiedAt = 0, fromCamera = false, subtitleLanguages = emptyList(),
            ),
        )
        graph.videos = FakeVideoStore(listOf(Samples.sintel.copy(uri = uri, volumeId = "usb")))
    }

    @After
    fun close() {
        graph.scope.cancel()
        graph.database.close()
    }

    private suspend fun read() = graph.database.subtitles().index(2)

    private fun waitsUntil(what: String, change: () -> Unit) = runBlocking {
        module.restMs = 0
        module.onAppStart()
        delay(1_500)
        assertNull("not while $what", read())
        change()
        withTimeout(8_000) { while (read() == null) delay(20) }
    }

    @Test
    fun notWhileAFilmPlays() {
        module.onForeground()
        graph.player.state.value = PlayerState(videoId = 1, playing = true)
        waitsUntil("a film plays") { graph.player.state.value = PlayerState(videoId = 1, playing = false) }
    }

    @Test
    fun notWhileTheLibraryIsRead() {
        module.onForeground()
        graph.library.scan.value = ScanState.Reading(1, 0.5f, "usb")
        waitsUntil("the library is read") { graph.library.scan.value = ScanState.Done }
    }

    @Test
    fun notInTheBackground() {
        module.onForeground()
        module.onBackground()
        waitsUntil("in the background") { module.onForeground() }
    }
}
