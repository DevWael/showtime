package app.showtime.player

import android.graphics.Bitmap
import androidx.activity.addCallback
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import app.showtime.core.data.Thumbnails
import app.showtime.core.model.PictureFit
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.RepeatMode
import app.showtime.core.model.SubtitleSize
import app.showtime.core.model.Video
import app.showtime.core.nav.Destination
import app.showtime.core.ui.guardTaps
import app.showtime.player.chapters.Chapters
import app.showtime.player.film.Ending
import app.showtime.player.screen.FilmSurface
import app.showtime.player.screen.Panel
import app.showtime.player.screen.PlayerScreen
import app.showtime.player.screen.PlayerUi
import app.showtime.player.screen.rememberPlayerUi
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeSeatAudio
import app.showtime.testing.FakeVoiceEffects
import app.showtime.testing.FakeVolumeControl
import app.showtime.testing.Samples
import app.showtime.testing.ScreenTest
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.util.ReflectionHelpers

/** Real fingers on the real player screen. */
@OptIn(ExperimentalTestApi::class)
class PlayerTouchTest : ScreenTest() {
    private val film = FakeFilm()
    private lateinit var ui: PlayerUi
    private lateinit var inputMode: InputModeManager
    private val settings get() = graph.settings.settings.value

    private fun show(
        compact: Boolean = false, rightHand: Boolean = false, reduced: Boolean = false, guarded: Boolean = false,
        surface: FilmSurface = { _, _, _ -> },
    ) =
        screenTest("touch/player", compact = compact, rightHand = rightHand, reducedMotion = reduced) {
            ui = rememberPlayerUi(film)
            inputMode = LocalInputModeManager.current
            Box(if (guarded) androidx.compose.ui.Modifier.guardTaps(graph.tapGuard) else androidx.compose.ui.Modifier) {
                PlayerScreen(film, ui, surface)
            }
            androidx.compose.runtime.SideEffect { compose.mainClock.autoAdvance = false }
        }

    private fun pass(ms: Long = 600) {
        compose.waitForIdle()
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms))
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
    fun `sound effects this film cannot have are not offered`() {
        film.film.value = film.film.value.copy(soundEffects = false)
        show()
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        press("Later")
        for (no in listOf("Clearer voices", "Soften loud scenes")) assertFalse(no, says(no))
        compose.runOnUiThread { film.film.value = film.film.value.copy(soundEffects = true) }
        pass()
        assertTrue(says("Clearer voices"))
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

    // ---- The end page lies over everything

    private fun finish() {
        film.film.value = film.film.value.copy(playing = false, ending = Ending(Samples.spring, 8))
        pass()
    }

    @Test
    fun `nothing under the end page can be touched or is read out`() {
        show()
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        finish()
        assertNull(ui.panel)
        for (name in listOf("Pause", "Play", "Close", "Position in the film", "Play on", "Close the panel", "Mute")) assertFalse(name, there(name))
        for ((x, y) in listOf(300 to 457, 700 to 680, 180 to 672, 640 to 300)) tap(x, y)
        assertEquals(emptyList<String>(), film.calls)
        assertNull(ui.panel)
        compose.onNodeWithText("Play now").performClick()
        pass()
        assertEquals(listOf("next"), film.calls)
    }

    @Test
    fun `Back on the end page is not for a panel nobody sees`() {
        var left = 0
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.addCallback { left++ } }
        show()
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        finish()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(1, left)
    }

    @Test
    fun `a finger up the end page does not change the volume`() {
        show()
        finish()
        compose.onNodeWithTag("screen").performTouchInput {
            down(Offset(640f, 400f))
            repeat(20) { moveBy(Offset(0f, -10f)) }
            up()
        }
        pass()
        assertEquals(45, graph.volume.level.value)
    }

    @Test
    fun `Back closes a panel first`() {
        show()
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        pass()
        assertNull(ui.panel)
        assertTrue("Not the film", film.calls.isEmpty())
    }

    @Test
    fun `a panel on its way out is not read out`() {
        show()
        compose.runOnUiThread { ui.open(Panel.PICTURE) }
        pass()
        assertTrue(says("Fill screen") && there("Close"))
        compose.runOnUiThread { ui.close() }
        pass(40)
        assertFalse(says("Fill screen") || there("Close"))
    }

    @Test
    fun `the screen stays on while it plays and not longer`() {
        show()
        fun on(v: android.view.View): Boolean = v.keepScreenOn || (v is android.view.ViewGroup && (0 until v.childCount).any { on(v.getChildAt(it)) })
        val window = compose.activity.window.decorView
        assertTrue(on(window))
        compose.runOnUiThread { film.pause() }
        pass()
        assertFalse(on(window))
        compose.runOnUiThread { film.play() }
        pass()
        assertTrue(on(window))
        finish()
        assertFalse(on(window))
    }

    // ---- Without a length

    @Test
    fun `a film VLC cannot jump in shows its time without a bar`() {
        film.film.value = film.film.value.copy(chapters = Chapters.None, canJump = false)
        show()
        fun left() = compose.onAllNodesWithText("left", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        assertFalse(there("Position in the film"))
        assertTrue(left())
        press("Forward 30 seconds")
        assertTrue(film.calls.isEmpty())
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        assertFalse(there("Position in the film"))
        assertTrue(left())
    }

    @Test
    fun `a film that does not say how long it is`() {
        film.film.value = film.film.value.copy(durationMs = 0, chapters = Chapters.None, canJump = false)
        film.positionMs.value = 600_000
        show()
        assertFalse(there("Position in the film"))
        assertFalse("0:00 left", compose.onAllNodesWithText("left", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        press("Forward 30 seconds")
        press("Back 10 seconds")
        assertTrue(film.calls.isEmpty())
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        assertFalse(there("Position in the film"))
    }

    @Test
    fun `a film that cannot jump has no bar to drag, also when its length is known`() {
        film.film.value = film.film.value.copy(canJump = false)
        show()
        assertFalse(there("Position in the film"))
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        assertFalse(there("Position in the film"))
    }

    @Test
    fun `it turns out that the film cannot jump, after a drag and during one`() {
        show()
        compose.onNodeWithTag("screen").performTouchInput { down(Offset(876f, 684f)) }
        compose.onNodeWithTag("screen").performTouchInput { up() }
        pass(300)
        assertTrue(says("Undo to 5:38"))
        compose.runOnUiThread { film.film.value = film.film.value.copy(canJump = false) }
        pass(1_000)
        assertNull(ui.seek.jump)
        assertFalse(says("Undo to 5:38"))
        compose.runOnUiThread { film.film.value = film.film.value.copy(canJump = true) }
        pass()
        compose.onNodeWithTag("screen").performTouchInput { down(Offset(876f, 684f)) }
        pass(50)
        assertTrue(film.held)
        film.calls.clear()
        compose.runOnUiThread { film.film.value = film.film.value.copy(canJump = false) }
        pass(1_000)
        assertNull(ui.seek.drag)
        assertFalse("It plays on", film.held)
        compose.onNodeWithTag("screen").performTouchInput { up() }
        pass()
        assertTrue("${film.calls}", film.calls.isEmpty())
    }

    // ---- Up next beside the film

    private val waiting get() = graph.queue.entries.value.map { it.video.title }

    private fun upNext(vararg films: Video, rightHand: Boolean = false, guarded: Boolean = false) {
        graph.queue = FakeQueue(films.mapIndexed { i, film -> QueueEntry(i + 1L, film) })
        graph.navigator.go(Destination.Player(Samples.cosmos.id))
        show(rightHand = rightHand, guarded = guarded)
        compose.runOnUiThread { ui.open(Panel.UP_NEXT) }
        pass()
    }

    @Test
    fun `its buttons work beside the film, and the film notices nothing`() {
        upNext(Samples.spring, Samples.coffee, Samples.sintel)
        press("Move Spring down")
        assertEquals(listOf("Coffee Run", "Spring", "Sintel"), waiting)
        press("Take Coffee Run off the list")
        assertEquals(listOf("Spring", "Sintel"), waiting)
        compose.onNodeWithText("Undo").performClick()
        pass()
        assertEquals(listOf("Coffee Run", "Spring", "Sintel"), waiting)
        compose.onNodeWithText("Play one after another").performClick()
        compose.onNodeWithText("Repeat").performClick()
        pass()
        assertFalse(settings.playOneAfterAnother)
        assertEquals(RepeatMode.ALL, settings.repeat)
        assertEquals(Panel.UP_NEXT, ui.panel)
        assertEquals(emptyList<String>(), film.calls)
    }

    @Test
    fun `missing its buttons does nothing, and it closes like the others`() {
        upNext(Samples.spring, Samples.sintel, rightHand = true)
        // Between the heading and the close button, and under the two films.
        tap(300, 66)
        tap(280, 430)
        assertEquals(Panel.UP_NEXT, ui.panel)
        assertEquals(listOf("Spring", "Sintel"), waiting)
        press("Close")
        assertNull(ui.panel)
        compose.runOnUiThread { ui.open(Panel.UP_NEXT) }
        pass()
        // The small film, which is at the right now.
        tap(900, 150)
        assertNull(ui.panel)
        assertEquals(emptyList<String>(), film.calls)
    }

    @Test
    fun `two quick taps on Take off do not meet Undo`() {
        android.os.SystemClock.setCurrentTimeMillis(android.os.SystemClock.uptimeMillis() + 2_000)
        upNext(Samples.spring, Samples.coffee, Samples.sintel, guarded = true)
        val at = compose.onNodeWithContentDescription("Take Spring off the list").fetchSemanticsNode().boundsInRoot.center
        compose.onNodeWithTag("screen").performTouchInput { click(at) }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag("screen").performTouchInput { click(at) }
        pass()
        assertEquals(listOf("Coffee Run", "Sintel"), waiting)
    }

    // ---- A dial or keyboard

    private fun key(k: Key) {
        compose.onRoot().performKeyInput { pressKey(k) }
        pass()
    }

    private fun focused() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull() ?: it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
    }

    private fun dial() = compose.runOnUiThread { inputMode.requestInputMode(InputMode.Keyboard) }

    @Test
    fun `a dial brings the controls back, and its first turn does nothing else`() {
        show()
        dial()
        tap(640, 300)
        assertFalse(ui.bars.shown)
        key(Key.DirectionCenter)
        assertTrue(ui.bars.shown)
        assertTrue("${film.calls}", film.calls.isEmpty())
        assertEquals(listOf("Pause"), focused())
        key(Key.DirectionCenter)
        assertEquals(listOf("pause"), film.calls)
    }

    @Test
    fun `turning the dial keeps the controls there`() {
        show()
        dial()
        repeat(4) {
            pass(3_000)
            key(if (it % 2 == 0) Key.DirectionRight else Key.DirectionLeft)
        }
        assertTrue(ui.bars.shown)
        assertEquals("On something that can be seen", 1, focused().size)
        pass(6_000)
        assertFalse(ui.bars.shown)
    }

    @Test
    fun `a dial works beside a panel and on the end page`() {
        show()
        dial()
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        key(Key.DirectionRight)
        assertEquals("On something that can be seen", 1, focused().size)
        finish()
        key(Key.DirectionRight)
        assertEquals(listOf("Play now"), focused())
        key(Key.DirectionCenter)
        assertEquals(listOf("next"), film.calls)
    }

    /** What a real finger does to the window. Without it the system gives a lost focus back to the first thing it finds. */
    private fun touchMode() = compose.runOnUiThread {
        val window = ReflectionHelpers.callInstanceMethod<Any>(compose.activity.window.decorView, "getViewRootImpl")
        ReflectionHelpers.callInstanceMethod<Any>(window, "ensureTouchModeLocally", ReflectionHelpers.ClassParameter.from(java.lang.Boolean.TYPE, true))
    }

    /** The buttons go while the level is there, and what was lit with them. */
    @Test
    fun `a finger that sets the volume does not take the dial away`() {
        show()
        dial()
        key(Key.DirectionRight)
        assertEquals(listOf("Pause"), focused())
        touchMode()
        compose.onNodeWithTag("screen").performTouchInput {
            down(Offset(640f, 400f))
            repeat(20) { moveBy(Offset(0f, -10f)) }
        }
        pass(300)
        assertTrue(ui.volumeShown)
        compose.onNodeWithTag("screen").performTouchInput { up() }
        pass(1_500)
        assertFalse(ui.volumeShown)
        // No key is lost: the first one goes to the play button.
        key(Key.DirectionCenter)
        assertEquals(listOf("Pause"), focused())
        assertTrue("${film.calls}", film.calls.isEmpty())
        key(Key.DirectionCenter)
        assertEquals(listOf("pause"), film.calls)
    }

    @Test
    fun `the volume keys of the unit are left alone`() {
        show()
        dial()
        tap(640, 300)
        key(Key.VolumeUp)
        assertFalse(ui.bars.shown)
    }

    // ---- What is drawn

    private fun picture(): Bitmap {
        val file = java.io.File.createTempFile("screen", ".png").apply { deleteOnExit() }
        compose.onNodeWithTag("screen").captureRoboImage(file.path)
        return android.graphics.BitmapFactory.decodeFile(file.path)
    }

    @Test
    fun `Dim at night takes some light from the film and can be turned off`() {
        graph.settings.settings.value = settings.copy(dimAtNight = true)
        show { _, _, place -> Box(place.background(androidx.compose.ui.graphics.Color.White)) }
        fun light() = android.graphics.Color.red(picture().getPixel(200, 300))
        pass()
        assertTrue("Light: ${light()}", light() in 195..210)
        compose.runOnUiThread { graph.settings.settings.value = settings.copy(dimAtNight = false) }
        pass()
        assertEquals(255, light())
    }

    @Test
    fun `the ring has as much left as there are seconds`() {
        show()
        fun red(degrees: Int, seconds: Int): Boolean {
            val ring = compose.onNodeWithContentDescription("$seconds second", substring = true).fetchSemanticsNode().boundsInRoot
            val angle = Math.toRadians(degrees.toDouble())
            val x = ring.center.x + 48 * kotlin.math.sin(angle)
            val y = ring.center.y - 48 * kotlin.math.cos(angle)
            val pixel = picture().getPixel(x.toInt(), y.toInt())
            return android.graphics.Color.red(pixel) > 2 * android.graphics.Color.blue(pixel)
        }
        for ((seconds, ends) in listOf(8 to 288, 3 to 108)) {
            film.film.value = film.film.value.copy(playing = false, ending = Ending(Samples.spring, seconds))
            pass(1_000)
            assertTrue("$seconds: from the top on", red(20, seconds))
            assertTrue("$seconds: up to $ends", red(ends - 10, seconds))
            assertFalse("$seconds: and no further", red(ends + 20, seconds))
            assertFalse("$seconds: nor at the end", red(340, seconds))
        }
    }

    @Test
    fun `the arrow of Audio track stands at the end of its row on a right-hand drive unit too`() {
        show(rightHand = true)
        compose.runOnUiThread { ui.open(Panel.SOUND) }
        pass()
        fun left(words: String) = compose.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left
        assertTrue(left("Audio track") < left("English"))
    }

    // ---- Pictures of the film before

    private class SlowPictures(private val picture: () -> Bitmap?) : Thumbnails {
        var waiting = 0
        override suspend fun poster(v: Video, widthPx: Int): Bitmap? = null
        override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? = picture() ?: try {
            waiting++
            awaitCancellation()
        } finally {
            waiting--
        }
    }

    @Test
    fun `work on pictures of a film ends with the film`() {
        val pictures = SlowPictures { null }
        graph.thumbnails = pictures
        show()
        compose.runOnUiThread { ui.open(Panel.CHAPTERS) }
        pass()
        compose.runOnUiThread { ui.seek.grab(0.6f) }
        pass(100)
        assertEquals("One for the panel, one under the finger", 2, pictures.waiting)
        compose.runOnUiThread {
            ui.seek.cancel()
            film.film.value = film.film.value.copy(video = Samples.spring)
            ui.newFilm()
            ui.close()
        }
        pass(1_000)
        assertEquals(0, pictures.waiting)
    }

    @Test
    fun `dragging in the next film does not show the one before`() {
        val red = Bitmap.createBitmap(64, 27, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.RED) }
        var now: Bitmap? = red
        graph.thumbnails = SlowPictures { now }
        graph.settings.settings.value = settings.copy(dimAtNight = false)
        show()
        fun middle() = picture().getPixel(200, 300)
        compose.runOnUiThread { ui.seek.grab(0.6f) }
        pass()
        assertEquals(android.graphics.Color.RED, middle())
        now = null
        compose.runOnUiThread {
            ui.release()
            film.film.value = film.film.value.copy(video = Samples.spring)
        }
        pass(2_000)
        compose.runOnUiThread { ui.seek.grab(0.3f) }
        pass()
        assertFalse(android.graphics.Color.RED == middle())
    }
}
