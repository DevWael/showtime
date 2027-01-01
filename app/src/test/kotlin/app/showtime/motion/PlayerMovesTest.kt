package app.showtime.motion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.text.Cue
import app.showtime.core.model.PictureColours
import app.showtime.core.model.PictureFit
import app.showtime.core.model.Video
import app.showtime.player.FakeFilm
import app.showtime.player.film.Ending
import app.showtime.player.screen.FilmPicture
import app.showtime.player.screen.FilmPlaces
import app.showtime.player.screen.Panel
import app.showtime.player.screen.PlayerScreen
import app.showtime.player.screen.PlayerUi
import app.showtime.player.screen.rememberPlayerUi
import app.showtime.testing.FakeThumbnails
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.math.cos
import kotlin.math.sin

/**
 * The player's rows of the motion guide, half-way and at rest. The film is a white sheet of 1280 by 536, so it lies from
 * 92 to 628, and everything over it can be measured.
 */
class PlayerMovesTest : ScreenTest() {
    @get:Rule val folder = TemporaryFolder()
    private val film = FakeFilm()
    private lateinit var ui: PlayerUi

    private fun show(reduced: Boolean = false) {
        graph.settings.settings.value = graph.settings.settings.value.copy(dimAtNight = false)
        film.lines.value = emptyList()
        screenTest("touch/moves", reducedMotion = reduced) {
            ui = rememberPlayerUi(film)
            PlayerScreen(film, ui) { _, _, modifier -> Box(modifier.background(androidx.compose.ui.graphics.Color.White)) }
            SideEffect { compose.mainClock.autoAdvance = false }
        }
        pass(600)
    }

    private fun pass(ms: Int) {
        compose.waitForIdle()
        ShadowSystemClock.advanceBy(Duration.ofMillis(ms.toLong()))
        compose.mainClock.advanceTimeBy(ms.toLong())
        compose.waitForIdle()
    }

    /** With a frame to notice it, so that what follows is counted from the start of the move. */
    private fun does(what: () -> Unit) {
        compose.runOnUiThread(what)
        pass(16)
    }

    private fun tap(x: Int, y: Int) {
        compose.onNodeWithTag("screen").performTouchInput { click(Offset(x.toFloat(), y.toFloat())) }
        pass(16)
    }

    private fun shot(): Bitmap {
        val file = folder.newFile("${System.nanoTime()}.png")
        compose.onNodeWithTag("screen").captureRoboImage(file.path)
        return BitmapFactory.decodeFile(file.path)
    }

    private fun Bitmap.light(x: Int, y: Int) = getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) } / 765f
    private fun isRed(c: Int) = Color.red(c) > 60 && Color.red(c) > 2 * Color.blue(c)

    /** The upper edge of the pause button on the bar: 632 at rest, null when it is off the screen. */
    private fun Bitmap.pause() = (629 until 720).firstOrNull { isRed(getPixel(60, it)) }

    /** The lower end of the top bar: 100 at rest. The film below it is white. */
    private fun Bitmap.topBar() = (0 until 100).lastOrNull { light(250, it) < 0.5f }?.let { it + 1 }
    private fun says(words: String) = compose.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()
    private fun there(name: String) = compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()

    // ---- Controls

    @Test
    fun theBarsSlideOutAndIn() {
        show()
        assertEquals(632, shot().pause())
        tap(640, 300)
        pass(80)
        val leaving = shot()
        assertTrue("${leaving.pause()}", leaving.pause()!! in 645..700)
        assertEquals("solid", 1f, Color.red(leaving.getPixel(60, 719)) / 255f, 0.05f)
        pass(80)
        assertEquals("gone in 150", null, shot().pause())

        // A tap anywhere brings them back, and one more half-way turns them round where they are.
        tap(60, 700)
        pass(48)
        val coming = shot().pause()!!
        assertTrue("$coming", coming in 633..690)
        tap(640, 300)
        assertTrue("from where they were", shot().pause()!! in 633..coming)
        pass(160)
        assertEquals(null, shot().pause())
        assertTrue(film.calls.isEmpty())
        tap(640, 300)
        pass(220)
        assertEquals(632, shot().pause())
    }

    @Test
    fun withReducedMotionTheBarsFade() {
        show(reduced = true)
        tap(640, 300)
        pass(48)
        val now = shot()
        assertEquals("nothing slides", 632, now.pause())
        assertTrue(Color.red(now.getPixel(60, 640)) in 60..220)
        pass(96)
        assertEquals(null, shot().pause())
    }

    // ---- Panels

    /** The film's right edge, along a line no other thing crosses. */
    private fun Bitmap.filmEnds(y: Int = 150) = (0 until width).lastOrNull { light(it, y) > 0.9f }

    @Test
    fun aPanelOpensAndCloses() {
        show()
        does { ui.open(Panel.PICTURE) }
        pass(48)
        val early = shot()
        assertTrue("the bars leave", early.pause()!! > 633)
        assertTrue("the film shrinks: ${early.filmEnds()}", early.filmEnds()!! in 700..1278)
        // Where the large pause button will be. It cannot be seen, so the film gets the tap.
        assertFalse("its buttons wait until the bar has gone", isRed(early.getPixel(60, 530)))
        pass(128)
        val later = shot()
        assertEquals("the bar has gone", 0, (700 until 720).count { isRed(later.getPixel(60, it)) })
        assertTrue("the buttons are fading in", Color.red(later.getPixel(150, 530)) in 30..254)
        assertTrue("the name comes last", (36..300).none { x -> (348..360).any { later.light(x, it) > 0.5f } })
        pass(400)
        val rest = shot()
        val pause = compose.onNodeWithContentDescription("Pause").fetchSemanticsNode().boundsInRoot
        assertTrue(pause.width > 250)
        assertEquals("the film at rest", 32 + 656, rest.filmEnds()!! + 1)
        assertTrue((36..300).any { x -> (348..360).any { rest.light(x, it) > 0.9f } })

        does { ui.close() }
        pass(48)
        val closing = shot()
        assertTrue("the panel leaves", closing.light(1270, 400) < 0.3f && closing.filmEnds()!! in 680..800)
        assertEquals("no live labels yet", null, closing.pause().takeIf { it == 632 })
        pass(96)
        val gone = shot()
        assertTrue("the panel has left in 120, the film grows", (1000 until 1279).none { gone.light(it, 610) in 0.08f..0.2f })
        assertTrue("the play buttons are ahead of the top bar", gone.pause() != null)
        pass(400)
        assertEquals(632, shot().pause())
        assertEquals(1279, shot().filmEnds(300))
    }

    @Test
    fun aTapWhereAButtonIsStillToComeIsOneOnTheFilm() {
        show()
        does { ui.open(Panel.PICTURE) }
        pass(32)
        tap(150, 530)
        pass(600)
        assertTrue("${film.calls}", film.calls.isEmpty())
        assertEquals(null, ui.panel)
        // And turned round half-way it all comes to rest.
        assertEquals(632, shot().pause())
        does { ui.open(Panel.PICTURE) }
        pass(200)
        tap(150, 530)
        pass(600)
        assertEquals("once it is there it counts, once", listOf("pause"), film.calls)
    }

    @Test
    fun aPanelWithReducedMotion() {
        show(reduced = true)
        does { ui.open(Panel.PICTURE) }
        pass(32)
        val out = shot()
        assertEquals("the film waits", 1279, out.filmEnds(300))
        assertEquals("nothing slides", 632, out.pause())
        pass(48)
        val into = shot()
        assertEquals("the film has its new size", 688, into.filmEnds()!! + 1)
        assertEquals(null, into.pause())
        pass(80)
        assertTrue(isRed(shot().getPixel(150, 530)))
        does { ui.close() }
        pass(32)
        assertEquals("the film waits", 688, shot().filmEnds()!! + 1)
        pass(160)
        assertEquals(1279, shot().filmEnds(300))
        assertEquals(632, shot().pause())
    }

    @Test
    fun afterAPanelTheControlsComeAtOnceAgain() {
        show()
        does { ui.open(Panel.PICTURE) }
        pass(600)
        does { ui.close() }
        pass(600)
        tap(640, 300)
        pass(300)
        tap(640, 300)
        pass(64)
        val bar = shot().topBar()
        assertTrue("without the wait for a panel: $bar", bar != null && bar > 60)
    }

    @Test
    fun anotherTabStartsAtSixtyPercent() {
        show()
        does { ui.open(Panel.PICTURE) }
        pass(600)
        does { ui.open(Panel.SUBTITLES) }
        pass(16)
        val now = shot()
        assertTrue("the heading is there", says("Subtitles"))
        pass(200)
        val rest = shot()
        val lit = (740 until 1260).flatMap { x -> (130 until 700).map { x to it } }.filter { (x, y) -> rest.light(x, y) > 0.9f }
        val share = lit.map { (x, y) -> now.light(x, y) / rest.light(x, y) }.average()
        assertTrue("$share", share in 0.6..0.95)
    }

    @Test
    fun anotherTabIsJustThereWithReducedMotion() {
        show(reduced = true)
        does { ui.open(Panel.PICTURE) }
        pass(600)
        does { ui.open(Panel.SUBTITLES) }
        pass(16)
        val now = shot()
        pass(200)
        assertTrue(now.sameAs(shot()))
    }

    @Test
    fun theWordsOfTheFilmGoWithIt() {
        show()
        film.lines.value = listOf(Cue.Builder().setText("That’s it?").build())
        pass(100)
        fun middle() = compose.onNodeWithText("That’s it?").fetchSemanticsNode().boundsInRoot.center.y
        val before = middle()
        does { ui.open(Panel.PICTURE) }
        pass(64)
        val now = middle()
        pass(600)
        val after = middle()
        assertTrue("$before, $now, $after", now < before - 10 && now > after + 10)
    }

    // ---- Chapters

    /** How far the list of chapters has slid: where the times at its end are. */
    private fun rows() = (1..7).firstOrNull { says("$it to ${it + 4} of 7") }

    private fun chapters(reduced: Boolean) {
        film.positionMs.value = 0
        show(reduced)
        does { ui.open(Panel.CHAPTERS) }
        pass(600)
        assertEquals(1, rows())
    }

    @Test
    fun theChaptersSlideOnlyWhenTheirRowIsOutOfView() {
        chapters(reduced = false)
        val before = shot()
        does { film.positionMs.value = 300_000 }
        pass(300)
        assertEquals("in view: nothing slides", 1, rows())
        does { film.positionMs.value = 560_000 }
        pass(64)
        val now = shot()
        pass(300)
        assertEquals("no further than needed", 2, rows())
        val after = shot()
        assertFalse(now.sameAs(before) || now.sameAs(after))
    }

    @Test
    fun theChaptersHoldStillUnderAFinger() {
        chapters(reduced = false)
        // Turned to other rows by hand.
        compose.onNodeWithContentDescription("Later").performClick()
        pass(400)
        assertEquals(3, rows())
        does { ui.seek.grab(0.05f) }
        pass(300)
        assertEquals("holds still", 3, rows())
        does { ui.seek.move(0.05f, away = true); ui.release() }
        pass(300)
        assertEquals("cancelled: as it was", 3, rows())
        does { ui.seek.grab(0.3f) }
        pass(300)
        assertEquals(3, rows())
        does { ui.release() }
        pass(300)
        assertEquals("slides once it is let go", 2, rows())
    }

    @Test
    fun theChaptersJumpWithReducedMotion() {
        chapters(reduced = true)
        does { film.positionMs.value = 650_000 }
        pass(32)
        val now = shot()
        pass(300)
        assertEquals(3, rows())
        assertTrue(now.sameAs(shot()))
    }

    // ---- The film

    private fun dims(reduced: Boolean, half: Int, all: Int) {
        show(reduced)
        does { film.film.value = film.film.value.copy(playing = false) }
        pass(half)
        assertTrue("${shot().light(640, 300)}", shot().light(640, 300) in 0.5f..0.9f)
        pass(all - half + 32)
        assertEquals(0.42f, shot().light(640, 300), 0.02f)
        does { film.film.value = film.film.value.copy(playing = true) }
        pass(all + 32)
        assertEquals(1f, shot().light(640, 300), 0.02f)
    }

    @Test fun theFilmDims() = dims(reduced = false, half = 96, all = 208)
    @Test fun theFilmDimsFasterWithReducedMotion() = dims(reduced = true, half = 64, all = 128)

    /** Right of the middle of the film, inside the edge of the badge. */
    private fun Bitmap.badge() = light(1066, 346)

    private fun handle() = shot().let { s -> (340 until 1250).filter { s.light(it, 672) > 0.85f }.average() }

    @Test
    fun aSkipGlidesAndItsBadgeStays() {
        show()
        val from = handle()
        does { ui.skip(30) }
        pass(64)
        val on = handle()
        assertTrue("coming", shot().badge() < 0.9f)
        pass(200)
        assertTrue(shot().badge() < 0.3f)
        val to = handle()
        assertTrue("$from, $on, $to", on > from + 2 && on < to - 2)
        pass(400)
        assertTrue("still whole after 680", shot().badge() < 0.3f)
        does { ui.skip(30) }
        pass(16)
        assertEquals("they add up", 60L, ui.seek.badge!!.seconds)
        pass(680)
        assertTrue("and stay as long again", shot().badge() < 0.3f)
        pass(112)
        assertTrue("fading", shot().badge() in 0.3f..0.95f)
        pass(160)
        assertEquals(1f, shot().badge(), 0.02f)
    }

    @Test
    fun aSkipJumpsWithReducedMotion() {
        show(reduced = true)
        does { ui.skip(30) }
        pass(16)
        val now = handle()
        pass(300)
        assertEquals(now, handle(), 0.5)
    }

    private fun dragEnds(reduced: Boolean, half: Int, all: Int) {
        // No pictures of other places, so that only what is measured changes.
        graph.thumbnails = object : FakeThumbnails() {
            override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? = null
        }
        show(reduced)
        does { ui.open(Panel.PICTURE) }
        pass(600)
        does { ui.seek.grab(0.8f) }
        pass(32)
        val dragging = shot()
        // The hint at the top, the badge in the middle, and the mark where it began.
        fun Bitmap.all3() = listOf(
            360 to 42, 300 to 161,
        ).map { (x, y) -> light(x, y) }
        does { ui.seek.move(0.8f, away = true); ui.release() }
        pass(half)
        val now = shot().all3()
        pass(all - half + 32)
        val after = shot().all3()
        pass(100)
        assertEquals("nothing is left of them", shot().all3(), after)
        val shares = now.indices.map { (now[it] - dragging.all3()[it]) / (after[it] - dragging.all3()[it]) }
        assertTrue("together: $shares", shares.all { it in 0.1f..0.9f } && shares.max() - shares.min() < 0.25f)
    }

    @Test fun whatADragShowsLeavesTogether() = dragEnds(reduced = false, half = 96, all = 200)
    @Test fun whatADragShowsLeavesSoonerWithReducedMotion() = dragEnds(reduced = true, half = 64, all = 120)

    /** Whether the ring is red this far round from the top. */
    private fun ring(degrees: Double): Boolean {
        val ring = compose.onNodeWithContentDescription("second", substring = true).fetchSemanticsNode().boundsInRoot.center
        val angle = Math.toRadians(degrees)
        return isRed(shot().getPixel((ring.x + 48 * sin(angle)).toInt(), (ring.y - 48 * cos(angle)).toInt()))
    }

    private fun countsDown(reduced: Boolean) {
        show(reduced)
        does { film.film.value = film.film.value.copy(playing = false, ending = Ending(Samples.spring, 8)) }
        pass(1_200)
        does { film.film.value = film.film.value.copy(ending = Ending(Samples.spring, 7)) }
        pass(480)
        // From 288 to 252 degrees, and its end is round.
        assertEquals("half-way", !reduced, ring(268.0))
        pass(600)
        assertFalse(ring(268.0))
        assertTrue(ring(245.0))
    }

    @Test fun theRingDrainsEvenly() = countsDown(reduced = false)
    @Test fun theRingStepsWithReducedMotion() = countsDown(reduced = true)

    @Test
    fun theNextFilmComesOutOfTheBlack() {
        show()
        does { film.film.value = film.film.value.copy(video = Samples.sintel, visible = false) }
        pass(80)
        assertTrue(shot().light(640, 300) in 0.2f..0.8f)
        pass(96)
        assertEquals("black in 160", 0f, shot().light(640, 300), 0.01f)
        does { film.film.value = film.film.value.copy(visible = true) }
        pass(96)
        assertTrue(shot().light(640, 300) in 0.2f..0.8f)
        pass(120)
        assertEquals(1f, shot().light(640, 300), 0.01f)
    }

    /** Out of its card the picture is there already: a film coming out of the black would make it dip. */
    @Test
    fun afterAFlightTheFilmIsThereAtOnce() {
        var visible by mutableStateOf(false)
        val all = FilmPlaces.full(1280f, 720f, 1280f / 536, PictureFit.WHOLE_FILM)
        screenTest("touch/at-once") {
            FilmPicture(
                { _, _, modifier -> Box(modifier.background(androidx.compose.ui.graphics.Color.White)) }, null, PictureColours.NATURAL, visible,
                all, all, { 0f }, dim = 0f, preview = null, previewing = false, film = 1L, atOnce = true,
            )
        }
        compose.mainClock.autoAdvance = false
        assertEquals(0f, shot().light(640, 300), 0.01f)
        does { visible = true }
        pass(32)
        assertEquals(1f, shot().light(640, 300), 0.01f)
    }

    @Test
    fun theVolumeLeavesASecondAfterTheFinger() {
        show()
        fun pill() = 1 - shot().light(40, 300)
        does { ui.grabVolume() }
        pass(200)
        val whole = pill()
        assertTrue(whole > 0.5f)
        does { ui.letGoOfVolume() }
        pass(950)
        assertEquals(whole, pill(), 0.01f)
        pass(160)
        assertTrue("${pill()}", pill() in 0.05f..whole - 0.05f)
        pass(240)
        assertEquals(0f, pill(), 0.01f)
        assertFalse(there("Volume"))
    }
}
