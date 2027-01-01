package app.showtime.motion

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.showtime.core.model.QueueEntry
import app.showtime.core.nav.Destination
import app.showtime.core.nav.ShowtimeRoot
import app.showtime.core.ui.Motion
import app.showtime.core.ui.ShowtimeTheme
import app.showtime.core.ui.press
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.FakeLibrary
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.Shadows.shadowOf
import kotlin.math.abs

/** Lists, rows, buttons and the voice bars half-way, on a clock that stands still between the steps. */
class MovesTest : ScreenTest() {
    @get:Rule val folder = TemporaryFolder()

    private fun start(at: Destination, reduced: Boolean = false) {
        // Every tap counts here; the guard against double taps has its own tests.
        var now = 0L
        graph.tapClock = { now += 1_000; now }
        graph.navigator.go(at)
        if (reduced) Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        compose.setContent { ShowtimeRoot(graph) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
    }

    private fun pass(ms: Int) = compose.mainClock.advanceTimeBy(ms.toLong())

    /** With one frame to notice the tap and one to begin. */
    private fun tap(name: String) = tapAt(compose.onNodeWithContentDescription(name).fetchSemanticsNode().boundsInRoot.center).also { pass(16) }
    private fun tapAt(at: Offset) = compose.onRoot().performTouchInput { click(at) }.also { pass(16) }

    /** Also where it is outside its list and cannot be seen. */
    private fun top(name: String) = compose.onNodeWithContentDescription(name).fetchSemanticsNode().positionInRoot.y
    private fun isThere(name: String) = compose.onAllNodes(hasContentDescription(name)).fetchSemanticsNodes().isNotEmpty()

    private fun shot(): Bitmap {
        val file = folder.newFile("${System.nanoTime()}.png")
        compose.onRoot().captureRoboImage(file.path)
        return BitmapFactory.decodeFile(file.path)
    }

    private fun Bitmap.all() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
    private fun light(c: Int) = Color.red(c) + Color.green(c) + Color.blue(c)

    /** How far a fade has got: 0 looks like [before], 1 like [after]. Right of the menu only. */
    private fun faded(before: Bitmap, now: Bitmap, after: Bitmap): Float {
        val (a, n, b) = listOf(before.all(), now.all(), after.all())
        val changing = a.indices.filter { it % before.width > 130 && abs(light(a[it]) - light(b[it])) > 200 }
        assertTrue("something has to change", changing.size > 500)
        return changing.map { (light(n[it]) - light(a[it])).toFloat() / (light(b[it]) - light(a[it])) }.average().toFloat()
    }

    private fun assertSame(what: String, a: Bitmap, b: Bitmap) =
        assertEquals(what, 0, a.all().zip(b.all().asIterable()).count { (x, y) -> abs(light(x) - light(y)) > 6 })

    // ---- Turning a page

    private fun manyInUpNext() {
        graph.queue = FakeQueue(
            listOf(Samples.cosmos, Samples.sintel, Samples.tears, Samples.spring, Samples.coffee, Samples.caminandes)
                .mapIndexed { i, film -> QueueEntry(i + 1L, film) },
        )
    }

    private fun manyInTheLibrary() {
        graph.videos = FakeVideoStore(Samples.films.map { it.copy(folder = null) })
        graph.library = FakeLibrary(graph.videos)
    }

    /**
     * @param old on the first page, and [new] at the same place on the second.
     * @param height of a page with its gap, and [inset] from its top to the top of the first picture.
     */
    private fun turns(old: String, new: String, height: Float, inset: Int = 0) {
        val first = shot()
        val place = top(old)
        tap("Page down")
        // One frame has gone by already.
        pass(84)
        assertFalse("what leaves is no longer to be had", isThere(old))
        val at = top(new) - place
        assertTrue("half-way after 100 ms: $at", at > 2 && at < height * .6f)
        // The cards that come in are cut soft, not hard: they show above the lowest line of the list, and not on it.
        val edge = (place - inset + height).toInt() - 1
        var on = 0
        var above = 0
        repeat(4) {
            val now = shot()
            val x = compose.onNodeWithContentDescription(new).fetchSemanticsNode().boundsInRoot.center.x.toInt()
            fun seen(y: Int) = (x - 60..x + 60).maxOf { abs(light(now.getPixel(it, y)) - light(now.getPixel(it, edge + 3))) }
            on = maxOf(on, seen(edge))
            above = maxOf(above, seen(edge - 30))
            pass(16)
        }
        assertTrue("soft edge: $on on it, $above above", on < 30 && above > 90)
        pass(Motion.pageTurn.ms - 100 - 64 - 16)
        assertTrue("slow at its end", top(new) - place in 0f..2f)
        pass(64)
        assertEquals("at its place after 300 ms", place, top(new), 0f)
        val second = shot()
        pass(1_000)
        assertSame("at rest", second, shot())

        // Turned back half-way: it ends as it began.
        tap("Page up")
        pass(84)
        tap("Page down")
        pass(64)
        tap("Page up")
        pass(1_000)
        assertEquals(place, top(old), 0f)
        assertFalse(isThere(new))
        assertSame("as before", first, shot())
    }

    private fun crossfades(old: String, new: String) {
        val first = shot()
        val place = top(old)
        tap("Page down")
        assertEquals("no slide", place, top(new), 0f)
        pass(48)
        assertEquals(place, top(new), 0f)
        val now = shot()
        pass(Motion.Reduced.pageTurn.ms - 32)
        val second = shot()
        pass(1_000)
        assertSame("over after 120 ms", second, shot())
        val amount = faded(first, now, second)
        assertTrue("half faded: $amount", amount in .2f..0.8f)
    }

    @Test
    fun theLibraryTurnsByOnePage() {
        manyInTheLibrary()
        start(Destination.Library(Samples.USB))
        turns("Play Cosmos Laundromat", "Play Coffee Run", 2 * (top("Play Above the glacier") - top("Play Cosmos Laundromat")))
    }

    @Test
    fun theLibraryCrossfadesWithReducedMotion() {
        manyInTheLibrary()
        start(Destination.Library(Samples.USB), reduced = true)
        crossfades("Play Cosmos Laundromat", "Play Coffee Run")
    }

    @Test
    fun upNextTurnsByOnePage() {
        manyInUpNext()
        start(Destination.Queue)
        turns("Play Cosmos Laundromat", "Play Spring", 3 * 132f + 2 * 16f, inset = 14)
    }

    @Test
    fun upNextCrossfadesWithReducedMotion() {
        manyInUpNext()
        start(Destination.Queue, reduced = true)
        crossfades("Play Cosmos Laundromat", "Play Spring")
    }

    @Test
    fun aTapDuringATurnPlaysWhatArrivesOnce() {
        manyInUpNext()
        start(Destination.Queue)
        tap("Page down")
        pass(100)
        tap("Play Coffee Run")
        pass(1_000)
        assertEquals(listOf(Destination.Home, Destination.Queue, Destination.Player(Samples.coffee.id)), places)
        assertEquals("only that one has left the list", 5, graph.queue.entries.value.size)
    }

    @Test
    fun aTapDuringATurnOfTheLibraryPlaysOnce() {
        manyInTheLibrary()
        start(Destination.Library(Samples.USB))
        tap("Page down")
        pass(100)
        tap("Play Coffee Run")
        pass(1_000)
        assertEquals(listOf(Destination.Home, Destination.Library(Samples.USB), Destination.Player(Samples.coffee.id)), places)
    }

    private val places get() = graph.navigator.stack.value.map { it.destination }

    // ---- Taking a row off

    private val waiting get() = graph.queue.entries.value.map { it.video.title }

    /** The row fades where it is, Undo comes in its place, and Undo plays that backwards. Nothing else moves. */
    private fun takenOffAndPutBack(reduced: Boolean) {
        start(Destination.Queue, reduced)
        val before = shot()
        val place = top("Play Coffee Run")
        tap("Take Spring off the list")
        pass(48)
        assertEquals(place, top("Play Coffee Run"), 0f)
        val leaving = shot()
        pass(120)
        val off = shot()
        faded(before, leaving, off).let { assertTrue("half gone: $it", it in .2f..0.8f) }
        assertEquals(listOf("Coffee Run", "Sintel"), waiting)

        tap("Put Spring back")
        pass(48)
        val coming = shot()
        assertEquals(place, top("Play Coffee Run"), 0f)
        faded(off, coming, before).let { assertTrue("half back: $it", it in .2f..0.8f) }
        pass(1_000)
        assertSame("as before", before, shot())
        assertEquals(listOf("Spring", "Coffee Run", "Sintel"), waiting)
    }

    @Test fun aRowFadesAndUndoPlaysItBackwards() = takenOffAndPutBack(reduced = false)
    @Test fun aRowFadesWithReducedMotionToo() = takenOffAndPutBack(reduced = true)

    private fun closesUp(reduced: Boolean) {
        start(Destination.Queue, reduced)
        val first = top("Play Spring")
        val second = top("Play Coffee Run")
        tap("Take Spring off the list")
        pass(5_000)
        while (isThere("Put Spring back")) {
            assertEquals("waits for Undo", second, top("Play Coffee Run"), 0f)
            pass(16)
        }
        // Two frames have gone at most.
        pass(Motion.RowRemoved.fade.ms + 80)
        val at = top("Play Coffee Run")
        if (reduced) assertEquals("no slide", first, at, 0f) else assertTrue("on its way: $at", at > first && at < second)
        tap("Play Coffee Run")
        pass(1_000)
        assertEquals(Destination.Player(Samples.coffee.id), places.last())
        assertEquals("one tap, one film", listOf("Sintel"), waiting)
    }

    @Test fun theOthersCloseUpAndTakeATapMeanwhile() = closesUp(reduced = false)
    @Test fun theOthersAreJustThereWithReducedMotion() = closesUp(reduced = true)

    @Test
    fun aTapOnUndoWhileItStillFadesInCountsOnce() {
        start(Destination.Queue)
        tap("Take Spring off the list")
        pass(32)
        tap("Put Spring back")
        pass(1_000)
        assertEquals(listOf("Spring", "Coffee Run", "Sintel"), waiting)
        assertFalse(isThere("Put Spring back"))
    }

    // ---- Pressing

    private fun button(reduced: Boolean): () -> Int {
        var presses = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShowtimeTheme(reducedMotion = reduced) {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.offset(200.dp, 200.dp).size(200.dp, 100.dp).press({ presses++ }, 0.dp, "button")
                            .background(androidx.compose.ui.graphics.Color(0xFF646464)),
                    )
                }
            }
        }
        pass(100)
        return { presses }
    }

    private val wide get() = compose.onNodeWithContentDescription("button").fetchSemanticsNode().boundsInRoot.width
    private fun colour() = shot().getPixel(300, 250).let(Color::red)

    @Test
    fun aButtonShrinksAndComesBack() {
        val presses = button(reduced = false)
        compose.onRoot().performTouchInput { down(Offset(300f, 250f)) }
        pass(48)
        assertTrue("on its way: $wide", wide > 192f && wide < 200f)
        pass(48)
        assertEquals("0.96 within 60 ms", 192f, wide, .01f)
        assertEquals("it does not brighten", 100, colour())
        compose.onRoot().performTouchInput { up() }
        pass(64)
        assertTrue("on its way back: $wide", wide > 192f && wide < 200f)
        pass(96)
        assertEquals(200f, wide, 0f)
        assertEquals(1, presses())
    }

    @Test
    fun withReducedMotionItBrightensInstead() {
        val presses = button(reduced = true)
        compose.onRoot().performTouchInput { down(Offset(300f, 250f)) }
        pass(96)
        assertEquals("it does not shrink", 200f, wide, 0f)
        assertEquals("a quarter brighter", 125f, colour().toFloat(), 1f)
        compose.onRoot().performTouchInput { up() }
        pass(160)
        assertEquals(100, colour())
        assertEquals(1, presses())
    }

    /** The second tap comes while the button is still on its way back. */
    @Test
    fun everyTapOnAMovingButtonCountsOnce() {
        val presses = button(reduced = false)
        repeat(2) {
            tapAt(Offset(300f, 250f))
            pass(80)
        }
        assertTrue("still moving: $wide", wide < 200f)
        pass(300)
        assertEquals(200f, wide, 0f)
        assertEquals(2, presses())
    }

    // ---- Voice bars

    private fun listen(reduced: Boolean) {
        shadowOf(context as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        start(Destination.Search(), reduced)
        // Only now: what repeats for ever does not run while the test's clock goes by itself.
        compose.runOnUiThread { graph.navigator.go(Destination.Listening) }
        pass(300)
    }

    /** How many pixels look different from what they were [ms] ago. */
    private fun changedIn(ms: Int): Int {
        val then = shot().all()
        pass(ms)
        return then.zip(shot().all().asIterable()).count { (a, b) -> abs(light(a) - light(b)) > 60 }
    }

    @Test
    fun theVoiceBarsMove() {
        listen(reduced = false)
        assertTrue(changedIn(Motion.voiceBar.ms / 2) > 200)
    }

    @Test
    fun theVoiceBarsStandStillWithReducedMotion() {
        listen(reduced = true)
        assertEquals(0, changedIn(Motion.voiceBar.ms / 2))
        graph.voice.loudness.value = .1f
        assertEquals("also when it gets quiet", 0, changedIn(200))
    }
}
