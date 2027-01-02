package app.showtime.motion

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ViewRootForTest
import androidx.core.view.get
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.nav.SettingsPage
import app.showtime.core.nav.ShowtimeRoot
import app.showtime.core.ui.Fading
import app.showtime.core.ui.FilmFlight
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.Samples
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration
import kotlin.random.Random

/** Whatever happens on the way, and however late the frames come: in the end everything is at rest where the navigator is. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w1280dp-h720dp-land-mdpi")
class StandsStillTest {
    private lateinit var window: ActivityController<ComponentActivity>
    private lateinit var clock: BroadcastFrameClock
    private lateinit var scope: CoroutineScope
    private lateinit var graph: FakeAppGraph
    private val looper = shadowOf(Looper.getMainLooper())
    private val root get() = (window.get().findViewById<ViewGroup>(android.R.id.content)[0] as ViewGroup)[0] as ViewRootForTest
    private val flight: FilmFlight get() = graph.filmBounds.flight!!
    private val films = listOf(Samples.cosmos, Samples.sintel, Samples.tears, Samples.valley).map { it.id }

    /** Compose gets its frames from the test alone, each as late as the test likes. */
    private fun show(content: @Composable () -> Unit) {
        clock = BroadcastFrameClock()
        scope = CoroutineScope(Handler(Looper.getMainLooper()).asCoroutineDispatcher() + clock + Job())
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        window.get().setContent(recomposer) { content() }
        looper.idle()
    }

    private fun start() {
        window = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        graph = FakeAppGraph(window.get())
        show { ShowtimeRoot(graph) }
        settle()
    }

    @After
    fun close() {
        scope.cancel()
        graph.scope.cancel()
        window.pause().stop().destroy()
    }

    private fun frame(after: Long = 16) {
        looper.idleFor(Duration.ofMillis(after))
        Snapshot.sendApplyNotifications()
        clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000)
        looper.idle()
        // Robolectric does not draw by itself, and Compose measures when it is drawn.
        root.measureAndLayoutForTest()
        looper.idle()
    }

    /** When the next frame comes: mostly in time, now and then seconds later. */
    private fun Random.late() = listOf(1L, 16, 16, 16, 16, 60, 400, 2_500).random(this)

    /** A film that shows nothing is waited for, 3 seconds at most. */
    private fun settle() {
        repeat(8) { frame(1_000) }
        repeat(40) { frame() }
    }

    private fun atRest(how: String) {
        val inFilm = graph.navigator.stack.value.last().destination is Destination.Player
        val f = flight
        val parts = listOf(f.film, f.backdrop, f.title, f.shade, f.frame, f.page, f.pageFade, f.controls, f.subtitle).map { it.value }
        val end = if (inFilm) 1f else 0f
        assertEquals(how, List(9) { end }, parts)
        assertNull("$how still flies", f.flying)
        assertEquals("$how player", end, f.player, 0f)
        assertEquals("$how picture", 1f, f.pictureSeen, 0f)
        assertEquals("$how player gone", !inFilm, f.playerGone)
        assertFalse("$how asks for frames", clock.hasAwaiters)
    }

    private fun Random.step(): Pair<String, () -> Unit> {
        val nav = graph.navigator
        val film = films.random(this)
        fun go(d: Destination) = "go $d" to { nav.go(d) }
        fun replace(d: Destination) = "replace $d" to { nav.replace(d) }
        return when (nextInt(16)) {
            0, 1, 2, 3 -> go(Destination.Player(film))
            4, 5, 6 -> "back" to nav::back
            7 -> go(Destination.Film(film))
            8 -> go(Destination.Library())
            9 -> MenuItem.entries.random(this).let { "goTo $it" to { nav.goTo(it) } }
            10 -> go(Destination.Settings(SettingsPage.entries.random(this)))
            11 -> replace(Destination.Player(film))
            12 -> replace(Destination.CantPlay(film, CantPlayReason.DAMAGED))
            13 -> replace(Destination.Library())
            14 -> "film shown" to { flight.filmShown() }
            else -> nextLong().let { at ->
                "films change" to {
                    graph.videos.films.update { all -> all.map { if (it.id == film) it.copy(lastPlayedAt = at, positionMs = 60_000) else it } }
                    graph.queue.entries.update { it.shuffled(Random(at)) }
                }
            }
        }
    }

    /** A film, "Find a film" in its Up next, and another film from the Library. Two Backs in one frame leave the first film open, over another page than before. */
    @Test
    fun twoBacksAtOnceWhileAFilmOpens() {
        start()
        for (d in listOf(Destination.Player(Samples.cosmos.id), Destination.Library())) {
            graph.navigator.go(d)
            settle()
        }
        graph.navigator.go(Destination.Player(Samples.sintel.id))
        repeat(8) { frame() }
        assertTrue("half-way: ${flight.flying}", flight.flying!! in 0.1f..0.9f)
        repeat(2) { graph.navigator.back() }
        settle()
        assertEquals(listOf(Destination.Home, Destination.Player(Samples.cosmos.id)), graph.navigator.stack.value.map { it.destination })
        atRest("the first film")
        graph.navigator.back()
        settle()
        atRest("Home")
    }

    /** The same film again, and no frame that saw it gone. */
    @Test
    fun anotherPageBelowWhileAFilmOpens() {
        start()
        graph.navigator.go(Destination.Player(Samples.sintel.id))
        repeat(10) { frame() }
        assertTrue("half-way", flight.flying!! in 0.1f..0.9f)
        graph.navigator.replace(Destination.QueueEnd(Samples.sintel.id))
        graph.navigator.go(Destination.Player(Samples.sintel.id))
        settle()
        atRest("the same film")
    }

    @Test
    fun anyWayThroughTheApp() {
        start()
        for (seed in 0 until 100) {
            graph.navigator.goTo(MenuItem.HOME)
            settle()
            val random = Random(seed)
            val how = StringBuilder("seed $seed:")
            graph.filmAtOnce = random.nextBoolean()
            flight.playerLetsThrough = random.nextBoolean()
            repeat(random.nextInt(2, 9)) {
                // Now and then a few come so close together that no frame sees the first.
                repeat(if (random.nextInt(4) == 0) random.nextInt(2, 4) else 1) {
                    val (name, step) = random.step()
                    how.append(" $name,")
                    step()
                }
                repeat(random.nextInt(1, 14)) { frame(random.late()) }
                how.append(" |")
            }
            settle()
            atRest("$how")
        }
    }

    private data class Place(val menu: Boolean, val id: Int, val contents: Int) {
        val color get() = Color(40 + id * 60, 40 + contents * 60, if (menu) 200 else 40)
    }

    /** The pages as `NavHost` nests them, in one colour each. */
    @Test
    fun anyWayThroughTheFades() {
        window = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        graph = FakeAppGraph(window.get())
        val first = Place(true, 0, 0)
        var place by mutableStateOf(first)
        val there = mutableListOf<Place>()
        show {
            var with by remember { mutableStateOf(first) }
            var without by remember { mutableStateOf(first) }
            if (place.menu) with = place else without = place
            Fading(place.menu, Modifier.fillMaxSize()) { menu ->
                Fading(if (menu) with else without, id = { it.id }) {
                    DisposableEffect(it) {
                        there += it
                        onDispose { there -= it }
                    }
                    Box(Modifier.fillMaxSize().background(it.color))
                }
            }
        }
        val bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        fun seen(): Int {
            (root as View).draw(Canvas(bitmap))
            return bitmap.getPixel(600, 300)
        }
        repeat(2) { frame() }
        place = Place(false, 1, 0)
        repeat(5) { frame() }
        assertEquals(2, there.size)
        assertTrue("one shines through the other", seen() != first.color.toArgb() && seen() != place.color.toArgb())
        for (seed in 0 until 300) {
            val random = Random(seed)
            val how = StringBuilder("seed $seed:")
            repeat(random.nextInt(1, 7)) {
                place = Place(random.nextBoolean(), random.nextInt(3), random.nextInt(3))
                how.append(" $place")
                repeat(random.nextInt(0, 12)) { frame(random.late()) }
            }
            repeat(60) { frame() }
            assertEquals(how.toString(), listOf(listOf(place), place.color.toArgb(), false), listOf(there.toList(), seen(), clock.hasAwaiters))
        }
    }
}
