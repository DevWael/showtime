package app.showtime.player

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import app.showtime.core.model.PictureFit
import app.showtime.core.model.SubtitleSize
import app.showtime.core.ui.guardTaps
import app.showtime.player.chapters.Chapters
import app.showtime.player.screen.Panel
import app.showtime.player.screen.PlayerScreen
import app.showtime.player.screen.PlayerUi
import app.showtime.player.screen.rememberPlayerUi
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeSeatAudio
import app.showtime.testing.FakeVoiceEffects
import app.showtime.testing.FakeVolumeControl
import app.showtime.testing.ScreenTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real fingers on the real player screen. */
class PlayerTouchTest : ScreenTest() {
    private val film = FakeFilm()
    private lateinit var ui: PlayerUi
    private val settings get() = graph.settings.settings.value

    private fun show(compact: Boolean = false, rightHand: Boolean = false, reduced: Boolean = false, guarded: Boolean = false) =
        screenTest("touch/player", compact = compact, rightHand = rightHand, reducedMotion = reduced) {
            ui = rememberPlayerUi(film)
            Box(if (guarded) androidx.compose.ui.Modifier.guardTaps(graph.tapGuard) else androidx.compose.ui.Modifier) {
                PlayerScreen(film, ui) { _, _, _ -> }
            }
            androidx.compose.runtime.SideEffect { compose.mainClock.autoAdvance = false }
        }

    private fun pass(ms: Long = 600) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun tap(x: Int, y: Int) {
        compose.onNodeWithTag("screen").performTouchInput { click(Offset(x.toFloat(), y.toFloat())) }
        pass()
    }

    private fun press(name: String) {
        compose.onNodeWithContentDescription(name).performClick()
        pass()
    }

    private fun there(name: String) = compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()
    private fun says(words: String) = compose.onAllNodesWithText(words).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `hidden controls are gone for fingers and for the screen reader`() {
        show()
        assertTrue(there("Pause"))
        tap(640, 300)
        assertFalse(there("Pause"))
        assertFalse(there("Position in the film"))
        // Where the pause button was. It must bring the controls, not pause.
        tap(80, 670)
        assertTrue(film.calls.isEmpty())
        assertTrue(there("Pause"))
        tap(80, 670)
        assertEquals(listOf("pause"), film.calls)
    }

    @Test
    fun `a tap while they still slide out counts for the film`() {
        show()
        compose.onNodeWithTag("screen").performTouchInput { click(Offset(640f, 300f)) }
        pass(40)
        assertFalse("Not read out either", there("Pause"))
        tap(80, 660)
        assertTrue("Not paused: ${film.calls}", film.calls.isEmpty())
        assertTrue(ui.bars.shown)
    }

    @Test
    fun `the second half of a double tap does nothing`() {
        show(guarded = true)
        tap(640, 300)
        android.os.SystemClock.setCurrentTimeMillis(0)
        compose.onNodeWithTag("screen").performTouchInput { click(Offset(80f, 670f)) }
        compose.onNodeWithTag("screen").performTouchInput { click(Offset(80f, 670f)) }
        pass()
        assertTrue(film.calls.isEmpty())
        assertTrue(ui.bars.shown)
    }

    @Test
    fun `missing a button by a little does nothing`() {
        show()
        // Between the buttons of the lower bar.
        tap(152, 670)
        assertTrue(ui.bars.shown)
        assertTrue(film.calls.isEmpty())
    }

    @Test
    fun `skip, next and back`() {
        show()
        press("Forward 30 seconds")
        press("Back 10 seconds")
        assertEquals(listOf("seek 368000", "seek 358000"), film.calls)
        press("Next film, Spring")
        press("Back")
        assertEquals(listOf("next", "stop"), film.calls.takeLast(2))
    }

    @Test
    fun `without a next film there is no button that does nothing`() {
        graph.queue = FakeQueue(emptyList())
        show()
        assertFalse(there("Next film, Spring"))
        compose.onNodeWithContentDescription("No next film").performClick()
        pass()
        assertTrue(film.calls.isEmpty())
    }

    @Test
    fun `dragging the seek bar and letting go`() {
        show()
        // The bar runs from 504 to 1248.
        compose.onNodeWithTag("screen").performTouchInput { down(Offset(700f, 684f)) }
        pass(50)
        assertTrue(film.held)
        compose.onNodeWithTag("screen").performTouchInput { moveTo(Offset(876f, 684f)) }
        pass(50)
        assertEquals(365_000f, ui.seek.drag!!.atMs.toFloat(), 3_000f)
        compose.onNodeWithTag("screen").performTouchInput { moveTo(Offset(900f, 300f)) }
        pass(50)
        assertEquals(338_000, ui.seek.drag!!.atMs)
        assertTrue(ui.seek.drag!!.away)
        compose.onNodeWithTag("screen").performTouchInput { moveTo(Offset(876f, 684f)) }
        compose.onNodeWithTag("screen").performTouchInput { up() }
        pass(300)
        assertFalse(film.held)
        assertEquals("play", film.calls.last())
        compose.onNodeWithText("Undo to 5:38").assertIsDisplayed().performClick()
        pass()
        assertEquals(338_000, film.positionMs.value)
    }

    @Test
    fun `the seek bar runs from left to right on a right-hand drive unit too`() {
        show(rightHand = true)
        compose.onNodeWithTag("screen").performTouchInput { down(Offset(32f + 74f, 684f)) }
        pass(50)
        assertEquals(73_000f, ui.seek.drag!!.atMs.toFloat(), 3_000f)
        compose.onNodeWithTag("screen").performTouchInput { cancel() }
        pass(50)
        assertNull(ui.seek.drag)
        assertEquals(338_000, film.positionMs.value)
    }

    @Test
    fun `a finger up the film is the volume, not a tap`() {
        show()
        compose.onNodeWithTag("screen").performTouchInput {
            down(Offset(640f, 400f))
            repeat(20) { moveBy(Offset(0f, -10f)) }
        }
        pass(50)
        assertTrue(ui.volumeShown)
        assertTrue("Louder: ${graph.volume.level.value}", graph.volume.level.value in 75..95)
        compose.onNodeWithTag("screen").performTouchInput { up() }
        pass(3_000)
        assertFalse(ui.volumeShown)
        assertTrue(film.film.value.playing)
    }

    @Test
    fun `no volume control, no such drag and no Volume row`() {
        graph.volume = FakeVolumeControl(supported = false)
        show()
        compose.onNodeWithTag("screen").performTouchInput {
            down(Offset(640f, 400f))
            repeat(20) { moveBy(Offset(0f, -10f)) }
            up()
        }
        pass(50)
        assertFalse(ui.volumeShown)
        ui.open(Panel.SOUND)
        pass()
        assertFalse(says("Volume"))
    }

    @Test
    fun `panels open from their buttons and close by a tap beside them`() {
        show()
        compose.onNodeWithText("Picture").performClick()
        pass()
        assertEquals(Panel.PICTURE, ui.panel)
        compose.onNodeWithText("Fill screen").performClick()
        pass()
        assertEquals(PictureFit.FILL_SCREEN, settings.fit)
        // The small film.
        tap(350, 150)
        assertNull(ui.panel)
        assertEquals("The film did not notice", emptyList<String>(), film.calls)
    }

    @Test
    fun `a tap inside the panel that hits nothing leaves it open`() {
        show()
        compose.onNodeWithText("Chapters").performClick()
        pass()
        tap(900, 65)
        assertEquals(Panel.CHAPTERS, ui.panel)
        compose.onNodeWithText("The storm").performClick()
        pass()
        assertEquals("seek 402000", film.calls.single())
        assertEquals("It stays, so another one can be tried", Panel.CHAPTERS, ui.panel)
    }

    @Test
    fun `every row of Subtitles and Sound does what it says`() {
        show()
        compose.runOnUiThread { ui.open(Panel.SUBTITLES) }
        pass()
        compose.onNodeWithText("Italiano").performClick()
        pass()
        assertEquals("it", film.film.value.subtitle?.language)
        press("Show subtitles half a second later")
        assertEquals(500, film.film.value.subtitleOffsetMs)
        assertTrue(says("0.5 s later"))
        press("Show subtitles half a second sooner")
        press("Show subtitles half a second sooner")
        assertTrue(says("0.5 s sooner"))
        press("Larger text")
        assertEquals(SubtitleSize.LARGE, settings.subtitleSize)
        compose.onNodeWithText("Off").performClick()
        pass()
        assertNull(film.film.value.subtitle)
        assertFalse("Nothing to time or size", says("Timing"))

        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        compose.onNodeWithText("Driver").performClick()
        compose.onNodeWithText("Audio track").performClick()
        pass()
        compose.onNodeWithText("Español").performClick()
        pass()
        assertEquals("es", film.film.value.sound?.language)
        press("Back")
        press("Later")
        compose.onNodeWithText("Clearer voices").performClick()
        compose.onNodeWithText("Soften loud scenes").performClick()
        pass()
        press("Faster")
        assertEquals(1.25f, settings.speed)
        assertTrue(settings.clearerVoices && settings.softenLoudScenes)
        assertEquals(app.showtime.core.model.Seats.DRIVER, settings.seats)
    }

    @Test
    fun `what the unit or the film does not have is not offered`() {
        graph.seatAudio = FakeSeatAudio(supported = false)
        graph.voiceEffects = FakeVoiceEffects(clearerVoicesSupported = false, softenLoudSupported = false)
        film.film.value = film.film.value.copy(chapters = Chapters.None, sounds = film.film.value.sounds.take(1), subtitles = emptyList(), subtitle = null)
        show()
        assertFalse(says("Chapters"))
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        for (no in listOf("Play sound for", "Clearer voices", "Soften loud scenes", "Audio track")) assertFalse(no, says(no))
        compose.runOnUiThread { ui.open(Panel.SUBTITLES) }
        pass()
        assertTrue(says("This film has no subtitles."))
        assertFalse(says("Text size"))
    }

    @Test
    fun `the sound can be turned on again from the note`() {
        graph.volume.setMuted(true)
        show()
        compose.onNodeWithText("Sound is off. Turn it on").performClick()
        pass()
        assertFalse(graph.volume.muted.value)
        assertFalse(says("Sound is off. Turn it on"))
    }

    @Test
    fun `every button of the small screen is large enough to hit`() {
        show(compact = true)
        for (panel in listOf(null) + Panel.entries.filter { it != Panel.UP_NEXT }) {
            compose.runOnUiThread { if (panel != null) ui.open(panel) }
            pass()
            val small = compose.onAllNodes(androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes()
                .filter { it.size.height < 76 || it.size.width < 76 }
                .map { "${it.config} ${it.size}" }
            assertEquals("$panel", emptyList<String>(), small)
        }
    }

    @Test
    fun `the screen reader can move through the film`() {
        show()
        compose.onNodeWithContentDescription("Position in the film").performSemanticsAction(SemanticsActions.SetProgress) { it(100f) }
        pass()
        assertEquals("seek 100000", film.calls.last())
    }

    @Test
    fun `reduced motion works the same`() {
        show(reduced = true)
        tap(640, 300)
        assertFalse(there("Pause"))
        tap(640, 300)
        compose.onNodeWithText("Sound").performClick()
        pass()
        assertNotNull(ui.panel)
        tap(350, 150)
        assertNull(ui.panel)
        assertTrue(there("Pause"))
    }
}
