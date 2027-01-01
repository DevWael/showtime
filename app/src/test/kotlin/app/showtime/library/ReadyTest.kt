package app.showtime.library

import android.app.Application
import android.os.Looper
import app.showtime.core.model.ScanState
import app.showtime.core.model.VideoAccess
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.Samples
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** When the start picture may go: as soon as Home has something to show. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ReadyTest {
    private val unit = TestUnit()
    private val graph = FakeAppGraph(unit.app)
    private val module = LibraryModule(graph)

    @After
    fun close() {
        graph.scope.cancel()
        unit.close()
    }

    private fun readyWithin(ms: Long): Boolean {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end && !module.readyForHome.value) {
            // The main thread's clock goes along with the real one.
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(15))
            Thread.sleep(15)
        }
        return module.readyForHome.value
    }

    @Test
    fun theSearchItselfIsSomethingToShow() {
        graph.videos = FakeVideoStore(emptyList())
        // A stick Android is still reading: the search goes on for a long time.
        unit.media.volumes += "1234-abcd"
        unit.media.scanning = "1234-abcd"
        unit.put("1234-ABCD")
        module.onAppStart()
        assertFalse("nothing is known yet", module.readyForHome.value)
        assertTrue(readyWithin(3_000))
        assertTrue("${module.repository.scan.value}", module.repository.scan.value is ScanState.Reading)
    }

    @Test
    fun filmsAreSomethingToShow() {
        graph.videos = FakeVideoStore(listOf(Samples.spring))
        module.onAppStart()
        assertFalse("first which drives are in", module.readyForHome.value)
        assertTrue(readyWithin(3_000))
    }

    @Test
    fun soIsTheQuestionForPermission() {
        graph.videos = FakeVideoStore(emptyList())
        unit.deny()
        module.onAppStart()
        assertTrue(readyWithin(3_000))
        assertTrue(module.repository.access.value == VideoAccess.NONE)
    }
}
