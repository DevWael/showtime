@file:OptIn(UnstableApi::class)
@file:kotlin.OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.showtime.player

import android.graphics.Bitmap
import androidx.annotation.OptIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackException.*
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.model.PictureFit
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.RepeatMode
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.ui.Motion
import app.showtime.player.chapters.Chapter
import app.showtime.player.chapters.Chapters
import app.showtime.player.film.Ending
import app.showtime.player.film.Places
import app.showtime.player.film.Problem
import app.showtime.player.film.WhatNext
import app.showtime.player.film.problemIn
import app.showtime.player.film.problemOf
import app.showtime.player.film.sizeName
import app.showtime.player.film.unitLimit
import app.showtime.player.film.whatNext
import app.showtime.player.panel.pagesOf
import app.showtime.player.panel.speedWords
import app.showtime.player.screen.ChapterWindow
import app.showtime.player.screen.Dimming
import app.showtime.player.screen.FilmPlaces
import app.showtime.player.screen.Frames
import app.showtime.player.screen.Panel
import app.showtime.player.screen.PlayerUi
import app.showtime.player.screen.Segments
import app.showtime.player.screen.Strip
import app.showtime.player.screen.distance
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeVolumeControl
import app.showtime.testing.Samples
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Everything that decides something, without a screen. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PlayerLogicTest {
    // ---- What an error means

    private fun why(code: Int, name: String = "a.mkv", width: Int = 1920) =
        problemOf(PlaybackException(null, null, code), Samples.road.copy(fileName = name, width = width, height = width * 9 / 16))

    @Test
    fun `errors and what they mean`() {
        fun hopeless(r: CantPlayReason) = Problem.Hopeless(r)
        assertEquals(hopeless(CantPlayReason.DAMAGED), why(ERROR_CODE_PARSING_CONTAINER_MALFORMED))
        assertEquals("Recognised, but not all of it", hopeless(CantPlayReason.UNKNOWN_KIND), why(ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, "a.MP4"))
        assertEquals(hopeless(CantPlayReason.DAMAGED), why(ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE))
        assertEquals(hopeless(CantPlayReason.TOO_LARGE), why(ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES))
        assertEquals(hopeless(CantPlayReason.UNKNOWN_KIND), why(ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertEquals("Perhaps only for now", Problem.Taken(CantPlayReason.UNKNOWN_KIND), why(ERROR_CODE_DECODER_INIT_FAILED))
        assertEquals(Problem.Taken(CantPlayReason.TOO_LARGE), why(ERROR_CODE_DECODER_INIT_FAILED, width = 7680))
        assertEquals(hopeless(CantPlayReason.DAMAGED), why(ERROR_CODE_DECODING_FAILED))
        assertEquals(hopeless(CantPlayReason.TOO_LARGE), why(ERROR_CODE_DECODING_FAILED, width = 7680))
        assertEquals(hopeless(CantPlayReason.UNKNOWN_KIND), why(ERROR_CODE_DRM_SYSTEM_ERROR))
        assertEquals(hopeless(CantPlayReason.DAMAGED), why(ERROR_CODE_UNSPECIFIED))
        for (io in listOf(ERROR_CODE_IO_UNSPECIFIED, ERROR_CODE_IO_FILE_NOT_FOUND, ERROR_CODE_IO_NO_PERMISSION)) assertEquals(Problem.Unreadable, why(io))
        for (code in listOf(ERROR_CODE_DECODING_RESOURCES_RECLAIMED, ERROR_CODE_AUDIO_TRACK_INIT_FAILED, ERROR_CODE_TIMEOUT)) assertEquals(Problem.Passing, why(code))
    }

    @Test
    fun `a sound track that fails is not blamed on the size of the picture`() {
        fun failed(format: Format, support: Int) = problemOf(
            ExoPlaybackException.createForRenderer(
                IllegalStateException(), "r", 0, format, support, null, false, ERROR_CODE_DECODER_INIT_FAILED,
            ),
            Samples.road.copy(width = 7680, height = 4320),
        )
        assertEquals(Problem.Taken(CantPlayReason.UNKNOWN_KIND), failed(Format.Builder().setSampleMimeType("audio/ac3").build(), C.FORMAT_HANDLED))
        val picture = Format.Builder().setSampleMimeType("video/hevc").setWidth(3840).setHeight(2160).build()
        assertEquals(Problem.Taken(CantPlayReason.TOO_LARGE), failed(picture, C.FORMAT_EXCEEDS_CAPABILITIES))
        assertEquals(Problem.Taken(CantPlayReason.UNKNOWN_KIND), failed(picture, C.FORMAT_HANDLED))
    }

    private fun tracks(vararg t: Pair<String, Int>) = Tracks(
        t.mapIndexed { i, (mime, support) ->
            Tracks.Group(TrackGroup("$i", Format.Builder().setSampleMimeType(mime).build()), false, intArrayOf(support), booleanArrayOf(support == C.FORMAT_HANDLED))
        },
    )

    @Test
    fun `a film does not play on without picture or sound`() {
        assertNull(problemIn(Tracks.EMPTY))
        assertNull(problemIn(tracks("video/avc" to C.FORMAT_HANDLED, "audio/ac3" to C.FORMAT_HANDLED)))
        assertNull("A film may have no sound at all", problemIn(tracks("video/avc" to C.FORMAT_HANDLED)))
        assertNull("One track of two is enough", problemIn(tracks("video/avc" to C.FORMAT_HANDLED, "audio/ac3" to C.FORMAT_HANDLED, "audio/x" to C.FORMAT_UNSUPPORTED_SUBTYPE)))
        assertNull("Larger than promised is tried", problemIn(tracks("video/avc" to C.FORMAT_EXCEEDS_CAPABILITIES)))
        assertEquals(CantPlayReason.UNKNOWN_KIND, problemIn(tracks("video/avc" to C.FORMAT_HANDLED, "audio/ac3" to C.FORMAT_UNSUPPORTED_SUBTYPE)))
        assertEquals(CantPlayReason.UNKNOWN_KIND, problemIn(tracks("video/avc" to C.FORMAT_UNSUPPORTED_SUBTYPE, "audio/ac3" to C.FORMAT_HANDLED)))
        assertEquals("Its picture was left out", CantPlayReason.UNKNOWN_KIND, problemIn(tracks("audio/ac3" to C.FORMAT_HANDLED)))
        assertEquals(CantPlayReason.UNKNOWN_KIND, problemIn(tracks("application/x-subrip" to C.FORMAT_HANDLED)))
    }

    @Test
    @Config(sdk = [29, 33, 36])
    fun `names of sizes, and asking the unit never throws`() {
        assertEquals(listOf("8K", "4K", "4K", "1080p", "720p", null), listOf(7680 to 4320, 3840 to 1600, 2160 to 3840, 1920 to 804, 1280 to 720, 0 to 0).map { (w, h) -> sizeName(w, h) })
        unitLimit(null)
        unitLimit("video/hevc")
    }

    // ---- What comes next, and where a film starts

    @Test
    fun `what comes after a film`() {
        val me = Samples.road
        val out = QueueEntry(1, Samples.sintel.copy(available = false))
        val next = QueueEntry(2, Samples.spring)
        assertEquals(WhatNext.Nothing, whatNext(RepeatMode.OFF, true, emptyList(), me))
        assertEquals(WhatNext.Nothing, whatNext(RepeatMode.OFF, true, listOf(out), me))
        assertEquals(WhatNext.Film(Samples.spring, true), whatNext(RepeatMode.OFF, true, listOf(out, next), me))
        assertEquals(WhatNext.Film(Samples.spring, false), whatNext(RepeatMode.OFF, false, listOf(next), me))
        assertEquals(WhatNext.Again, whatNext(RepeatMode.ONE, false, listOf(next), me))
        assertEquals(WhatNext.Film(me, true), whatNext(RepeatMode.ALL, true, emptyList(), me))
        assertEquals(WhatNext.Film(Samples.spring, true), whatNext(RepeatMode.ALL, true, listOf(next), me))
    }

    @Test
    fun `where a film starts`() {
        val film = Samples.road.copy(durationMs = 600_000, positionMs = 100_000)
        assertEquals(100_000, Places.start(null, film))
        assertEquals(5_000, Places.start(5_000, film))
        assertEquals(0, Places.start(0, film))
        assertEquals(599_000, Places.start(9_000_000, film))
        assertEquals(0, Places.start(null, film.copy(watched = true)))
        assertEquals(0, Places.start(null, film.copy(positionMs = 592_000)))
        assertEquals(589_000, Places.start(null, film.copy(positionMs = 589_000)))
        assertEquals("Length not known", 7_000, Places.start(7_000, film.copy(durationMs = 0)))
        assertFalse("Short clips have a short end", Places.nearEnd(15_000, 20_000))
        assertTrue(Places.nearEnd(18_500, 20_000))
    }

    // ---- Where things are

    @Test
    fun `the film on the screen and beside a panel`() {
        val wide = FilmPlaces.full(1280f, 720f, 2.4f, PictureFit.WHOLE_FILM)
        assertEquals(1280f, wide.outer.width, 0.1f)
        assertEquals(1280 / 2.4f, wide.outer.height, 0.1f)
        val filled = FilmPlaces.full(1280f, 720f, 2.4f, PictureFit.FILL_SCREEN)
        assertEquals(Rect(0f, 0f, 1280f, 720f), filled.outer)
        assertEquals(1728f, filled.picture.width, 0.1f)
        assertEquals(640f, filled.picture.center.x, 0.1f)
        val tall = FilmPlaces.full(1280f, 720f, 9 / 16f, PictureFit.WHOLE_FILM)
        assertEquals(405f, tall.outer.width, 0.1f)
        val small = FilmPlaces.small(filled, Rect(32f, 24f, 688f, 393f))
        assertEquals(filled.picture.width / filled.outer.width, small.picture.width / small.outer.width, 0.001f)
        assertFalse(FilmPlaces.fitMatters(1280f, 720f, 16 / 9f))
        assertTrue(FilmPlaces.fitMatters(1024f, 600f, 16 / 9f))
    }

    private fun chapters(vararg s: Long, length: Long = 100_000) = Chapters(s.map { Chapter(it * 1_000, null) }, length)

    @Test
    fun `chapters on the seek bar`() {
        assertEquals(listOf(0f..500f), Segments.of(Chapters.None, 500f, 6f, 8f))
        val two = Segments.of(chapters(0, 25), 506f, 6f, 8f)
        assertEquals(listOf(0f..125f, 131f..506f), two)
        val many = Segments.of(Chapters((0 until 90L).map { Chapter(it * 1_000, null) }, 90_000), 500f, 6f, 8f)
        assertEquals("Too many to see is one bar", listOf(0f..500f), many)
    }

    @Test
    fun `the list of chapters slides no further than it has to`() {
        val w = ChapterWindow(0, 5, 7)
        assertEquals(1, w.around(3).first)
        assertEquals(0, w.around(0).first)
        assertEquals(0, w.around(-1).first)
        assertEquals(2, w.around(6).first)
        assertEquals(0, w.showing(4).first)
        assertEquals(1, w.showing(5).first)
        assertEquals(2, w.later().first)
        assertEquals(0, w.later().earlier().first)
        assertFalse(w.later().hasLater)
        assertFalse(ChapterWindow(0, 3, 3).hasLater)
    }

    @Test
    fun `rows of the Sound page go on a second one only when they must`() {
        assertEquals(listOf(0..2), pagesOf(listOf(100, 100, 100), 324, 12, 80))
        assertEquals(listOf(0..1, 2..2), pagesOf(listOf(100, 100, 100), 323, 12, 80))
        assertEquals(listOf(0..0, 1..1), pagesOf(listOf(400, 100), 300, 12, 80))
        assertEquals(listOf("0.5", "1", "1.25"), listOf(0.5f, 1f, 1.25f).map(::speedWords))
    }

    @Test
    fun `how dark the film is`() {
        fun dim(paused: Boolean = false, whenPaused: Boolean = true, night: Boolean = false, atNight: Boolean = true) = Dimming.of(paused, whenPaused, night, atNight)
        assertEquals(0f, dim())
        assertEquals(0f, dim(paused = true, whenPaused = false))
        assertEquals(0f, dim(night = true, atNight = false))
        assertTrue(dim(night = true) > 0)
        assertTrue(dim(paused = true) > dim(night = true))
        assertEquals("Not twice", dim(paused = true), dim(paused = true, night = true))
    }

    // ---- Pictures under the finger

    private val picture: Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

    @Test
    fun `only the newest wish counts while a picture is made`() = runTest {
        val asked = mutableListOf<Long>()
        val first = CompletableDeferred<Unit>()
        val frames = Frames(backgroundScope, 10, 0) { ms -> asked += ms; if (ms == 1L) first.await(); picture }
        frames.want(listOf(1))
        runCurrent()
        for (ms in 2L..50) frames.want(listOf(ms))
        runCurrent()
        assertEquals(listOf(1L), asked)
        first.complete(Unit)
        runCurrent()
        assertEquals(listOf(1L, 50), asked)
        assertNotNull(frames[50])
        assertNull(frames[2])
    }

    @Test
    fun `slow and missing pictures are given up, old ones thrown away, none made twice`() = runTest {
        val asked = mutableListOf<Long>()
        val frames = Frames(backgroundScope, 2, 60) { ms ->
            asked += ms
            when (ms) { 1L -> null; 2L -> { delay(60_000); picture } else -> picture }
        }
        frames.want(listOf(1, 2, 3))
        advanceTimeBy(13_000)
        assertEquals("No more at once than are kept", listOf(1L, 2), asked)
        for (ms in 3L..5) {
            frames.want(listOf(ms))
            advanceTimeBy(100)
        }
        assertEquals(listOf(1L, 2, 3, 4, 5), asked)
        assertNull(frames[3])
        assertNotNull(frames[5])
        frames.stop()
        frames.want(listOf(1, 2, 5))
        advanceTimeBy(1_000)
        assertEquals(5, asked.size)
    }

    @Test
    fun `the first picture of a film may take long`() = runTest {
        val frames = Frames(backgroundScope, 10, 0) { delay(6_000); picture }
        frames.want(listOf(1))
        advanceTimeBy(6_100)
        assertNotNull(frames[1])
    }

    @Test
    fun `a missed place is tried again later, and not for ever`() = runTest {
        val asked = mutableListOf<Long>()
        var works = false
        val frames = Frames(backgroundScope, 10, 0) { ms -> asked += ms; if (works && ms == 1L) picture else null }
        frames.want(listOf(1, 2))
        // FilmPictures says no to this film for a minute after it did not answer.
        advanceTimeBy(60_000)
        assertEquals("left alone for a while", listOf(1L, 2), asked)
        works = true
        advanceTimeBy(6_000)
        assertNotNull("without another wish", frames[1])
        advanceTimeBy(600_000)
        assertEquals(1, asked.count { it == 1L } - 1)
        assertEquals(3, asked.count { it == 2L })
    }

    @Test
    fun `about forty pictures for a whole film`() {
        assertEquals(20_000, Strip.of(730_000).stepMs)
        assertEquals(1_000, Strip.of(30_000).stepMs)
        assertEquals(300_000, Strip.of(3 * 3_600_000).stepMs)
        assertEquals(24, Strip(20_000).indexAt(484_000))
        assertEquals("+2:26", distance(146_000))
        assertEquals("−0:10", distance(-10_000))
    }

    // ---- The controls

    private val film = FakeFilm()
    private val graph = FakeAppGraph(ApplicationProvider.getApplicationContext())
    private fun TestScope.ui() = PlayerUi(film, graph, backgroundScope, { currentTime }).also { it.watch() }

    @Test
    fun `controls leave five seconds after the last touch`() = runTest {
        val ui = ui()
        advanceTimeBy(4_000)
        ui.touched()
        advanceTimeBy(4_900)
        assertTrue(ui.bars.shown)
        advanceTimeBy(200)
        assertFalse(ui.bars.shown)
        ui.tap()
        assertTrue(ui.bars.shown)
        ui.tap()
        assertFalse("A tap on the film takes them away too", ui.bars.shown)
        assertTrue(film.calls.isEmpty())
    }

    @Test
    fun `they stay while paused, and a tap on the film plays on`() = runTest {
        val ui = ui()
        ui.toggle()
        advanceTimeBy(60_000)
        assertTrue(ui.bars.shown)
        ui.tap()
        assertEquals(listOf("pause", "play"), film.calls)
        advanceTimeBy(5_100)
        assertFalse(ui.bars.shown)
    }

    @Test
    fun `a panel stays, and a tap beside it or the same button closes it`() = runTest {
        val ui = ui()
        ui.open(Panel.PICTURE)
        advanceTimeBy(60_000)
        assertEquals(Panel.PICTURE, ui.panel)
        ui.tap()
        assertNull(ui.panel)
        assertTrue(ui.bars.shown)
        ui.open(Panel.SOUND)
        ui.open(Panel.AUDIO_TRACK)
        assertEquals(Panel.AUDIO_TRACK, ui.panel)
        ui.back()
        assertEquals(Panel.SOUND, ui.panel)
        ui.open(Panel.SOUND)
        assertNull(ui.panel)
        ui.back()
        assertEquals("stop", film.calls.last())
    }

    @Test
    fun `skips add up in one direction while the badge is there`() = runTest {
        val ui = ui()
        ui.skip(30)
        ui.skip(30)
        assertEquals(60, ui.seek.badge!!.seconds)
        assertEquals(398_000, film.positionMs.value)
        ui.skip(-10)
        assertEquals(-10, ui.seek.badge!!.seconds)
        advanceTimeBy(Motion.Skip.badgeIn.ms + Motion.Skip.BADGE_STAYS_MS + 1)
        assertNull(ui.seek.badge)
        film.positionMs.value = 727_000
        ui.skip(30)
        assertEquals("Only as far as there is film", 3, ui.seek.badge!!.seconds)
        assertTrue(film.positionMs.value < film.film.value.durationMs)
        ui.skip(30)
        assertEquals(3, ui.seek.badge!!.seconds)
        film.positionMs.value = 0
        ui.skip(-10)
        assertEquals(0, ui.seek.badge!!.seconds)
        assertFalse(ui.seek.badge!!.forward)
    }

    @Test
    fun `dragging shows, sliding up cancels, letting go plays from there`() = runTest {
        val ui = ui()
        ui.seek.grab(0.5f)
        assertTrue(film.held)
        assertEquals(365_000, ui.seek.drag!!.atMs)
        ui.seek.move(0.6f, away = true)
        assertEquals("Back where it began", 338_000, ui.seek.drag!!.atMs)
        ui.release()
        assertFalse(film.held)
        assertNull(ui.seek.jump)
        assertTrue(film.calls.isEmpty())

        ui.seek.grab(0.5f)
        ui.seek.move(1.5f, away = false)
        assertTrue("Not on the end itself", ui.seek.drag!!.atMs < 730_000)
        ui.seek.move(0.6f, away = false)
        ui.release()
        assertEquals(listOf("seek 438000", "play"), film.calls)
        assertEquals(338_000, ui.seek.jump!!.fromMs)
    }

    @Test
    fun `steps of a second hold the film still, and undo puts everything back`() = runTest {
        val ui = ui()
        ui.seek.grab(0.6f)
        ui.release()
        ui.seek.step(1)
        assertEquals(439_000, film.positionMs.value)
        assertFalse(film.film.value.playing)
        ui.seek.step(-1)
        ui.seek.undo()
        assertEquals(338_000, film.positionMs.value)
        assertTrue("It played before", film.film.value.playing)
        assertNull(ui.seek.jump)

        film.pause()
        ui.seek.grab(0.6f)
        ui.release()
        assertTrue(film.film.value.playing)
        ui.seek.undo()
        assertFalse("It was paused before", film.film.value.playing)
    }

    @Test
    fun `the way back goes with the controls`() = runTest {
        val ui = ui()
        ui.seek.grab(0.6f)
        advanceTimeBy(10_000)
        assertTrue("Not under a finger", ui.bars.shown)
        ui.touched()
        ui.release()
        assertNotNull(ui.seek.jump)
        advanceTimeBy(5_100)
        assertFalse(ui.bars.shown)
        assertNull(ui.seek.jump)
    }

    @Test
    fun `a call in the middle of a drag cancels it`() = runTest {
        val ui = ui()
        ui.seek.grab(0.9f)
        ui.seek.cancel()
        assertFalse(film.held)
        assertEquals(338_000, film.positionMs.value)
    }

    @Test
    fun `a finger on the film changes the volume from where it was`() = runTest {
        val ui = ui()
        ui.grabVolume()
        ui.moveVolume(10f)
        assertEquals(55, graph.volume.level.value)
        ui.moveVolume(-90f)
        assertEquals(0, graph.volume.level.value)
        ui.letGoOfVolume()
        assertTrue(ui.volumeShown)
        advanceTimeBy(Motion.VolumeLevel.STAYS_MS + 1)
        assertFalse(ui.volumeShown)
        ui.switchSound()
        assertFalse(graph.volume.muted.value)
        assertTrue("Loud enough to hear", graph.volume.level.value > 0)
        graph.volume = FakeVolumeControl(supported = false)
        val deaf = PlayerUi(film, graph, backgroundScope, { currentTime })
        deaf.grabVolume()
        assertFalse(deaf.volumeShown)
    }

    @Test
    fun `controls that appear do not take the second half of a double tap`() = runTest {
        val ui = ui()
        fun finger() = graph.tapGuard.allows(Offset(100f, 650f), 48f)
        assertTrue(finger())
        ui.tap()
        assertFalse(ui.bars.shown)
        assertTrue(finger())
        ui.tap()
        assertFalse("The play button came under the finger", finger())
    }

    @Test
    fun `another film brings the controls and forgets the old film`() = runTest {
        val ui = ui()
        ui.skip(30)
        ui.seek.grab(0.5f)
        ui.newFilm()
        assertNull(ui.seek.drag)
        assertNull(ui.seek.badge)
        assertTrue(ui.bars.shown)
        film.film.value = film.film.value.copy(ending = Ending(Samples.spring, 9))
        ui.watch()
        advanceTimeBy(60_000)
        assertTrue(ui.bars.shown)
    }
}
