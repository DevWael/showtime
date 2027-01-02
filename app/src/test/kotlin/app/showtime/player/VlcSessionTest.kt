@file:OptIn(UnstableApi::class)

package app.showtime.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import app.showtime.core.model.Video
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.player.TestMedia.Spoken
import app.showtime.player.vlc.FakeVlc
import app.showtime.player.vlc.VlcChapter
import app.showtime.player.vlc.VlcEvent
import app.showtime.player.vlc.VlcPlayer
import app.showtime.player.vlc.VlcStart
import app.showtime.testing.Samples
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.TextureView
import java.time.Duration
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

private const val LENGTH = 40_000L

/** Films going from Media3, which is real, to VLC, which is not. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [29, 36])
class VlcSessionTest {
    private val vlc = FakeVlc()
    private lateinit var on: RealPlayer

    private fun unit(vararg films: Video, unsupported: Set<String> = emptySet()) {
        on = RealPlayer(films.toList(), vlc = vlc)
        on.unsupported = unsupported
        on.begin()
    }

    private fun dts(id: Long = 1) = RealPlayer.film(
        id, TestMedia.mkv(LENGTH, audioCodec = "A_DTS", subtitles = mapOf("eng" to listOf(Spoken(11_000, 5_000, "Hello")))), LENGTH,
    )
    private val noDts = setOf("audio/vnd.dts", "audio/vnd.dts.hd")

    /** Little of Android's time and much of the real, for the threads that read the film. */
    private fun gently(what: String, done: () -> Boolean) {
        repeat(30_000) {
            if (done()) return
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(2))
            Thread.sleep(1)
        }
        throw AssertionError("Waited in vain until $what: ${on.film}, ${on.page}")
    }

    private fun untilVlc(count: Int = 1) = gently("VLC has it") { vlc.films.size == count && "play" in vlc.film.calls && on.session.player.value is VlcPlayer }

    @After
    fun end() = on.end()

    @Test
    fun `a film with DTS goes on in VLC, with its place and its subtitles`() {
        unit(dts(), unsupported = noDts)
        on.graph.navigator.go(Destination.Player(1, 12_000))
        untilVlc()
        assertEquals(12_000, vlc.film.start.atMs)
        assertFalse(vlc.film.start.paused)
        vlc.film.begins(LENGTH)
        gently("the line is there") { on.lines == listOf("Hello") }
        assertEquals(listOf("en"), on.film.subtitles.map { it.language })
        assertEquals(1, on.made.size)
        assertTrue(on.made.single().isReleased)
    }

    @Test
    fun `a film Media3 finds nothing in begins in VLC where it was asked to`() {
        val nothing = listOf(
            "a.flv" to FilmKinds.flv(LENGTH, codec = 4), "a.ts" to FilmKinds.ts(LENGTH, video = 0xEA, sound = 0x83),
            // Without a length, Media3 is at the end at once.
            "b.ts" to FilmKinds.ts(LENGTH, video = 0xEA, sound = 0x83, clock = false),
        )
        unit(
            *nothing.mapIndexed { i, (name, data) -> RealPlayer.film(i + 1L, data, LENGTH, name) }.toTypedArray(),
            RealPlayer.film(9, TestMedia.mkv(LENGTH), LENGTH),
        )
        kotlinx.coroutines.runBlocking { on.graph.queue.add(9) }
        for (i in nothing.indices) {
            val id = i + 1L
            on.graph.navigator.go(Destination.Player(id, 12_000))
            untilVlc(i + 1)
            assertEquals(nothing[i].first, 12_000, vlc.film.start.atMs)
            on.run(500)
            assertEquals(12_000, on.session.positionMs.value)
            assertFalse(on.stored(id).watched)
            assertEquals(Destination.Player(id, 12_000), on.page)
        }
    }

    @Test
    fun `a film that is left and then ejected is closed first`() {
        unit(RealPlayer.film(1, FilmKinds.asf(), LENGTH, name = "Old.wmv"))
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        val closes = CountDownLatch(1)
        vlc.film.closesWhen = closes
        on.graph.navigator.back()
        on.run(100)
        assertEquals(0, vlc.film.closed)
        thread { Thread.sleep(200); closes.countDown() }
        on.session.releaseVolume(Samples.USB)
        assertEquals("before it returns", 1, vlc.film.closed)
    }

    @Test
    fun `a drive that hangs while VLC opens is not called an unknown kind`() {
        val film = RealPlayer.film(1, FilmKinds.asf(), LENGTH, name = "Old.wmv")
        unit(film)
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        java.io.File(android.net.Uri.parse(film.uri).path!!).delete()
        on.until("it is given up", 120_000) { on.page is Destination.CantPlay }
        assertEquals(Destination.CantPlay(1, CantPlayReason.GONE), on.page)
    }

    @Test
    fun `when VLC fails too it ends there`() {
        unit(dts(), unsupported = noDts)
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        vlc.film.say(VlcEvent.Failed)
        on.until("it says so") { on.page is Destination.CantPlay }
        assertEquals(Destination.CantPlay(1, CantPlayReason.DAMAGED), on.page)
        on.run(5_000)
        assertEquals(1, vlc.films.size)
        assertEquals(1, on.made.size)
    }

    @Test
    fun `when VLC cannot start Media3's reason stands`() {
        vlc.starts = false
        unit(dts(), unsupported = noDts)
        on.graph.navigator.go(Destination.Player(1))
        on.until("it says so") { on.page is Destination.CantPlay }
        assertEquals(Destination.CantPlay(1, CantPlayReason.UNKNOWN_KIND), on.page)
        assertEquals(1, on.made.size)
    }

    @Test
    fun `a decoder that was taken gets its second try before VLC`() {
        unit(RealPlayer.film(1, TestMedia.mkv(LENGTH), LENGTH))
        on.open(1, 10_000)
        on.fault = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        on.until("it failed") { on.fault == null }
        on.until("it plays again") { on.player!!.isPlaying && on.place > 11_000 }
        assertEquals("Media3 still has it", 0, vlc.films.size)
        on.fault = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        untilVlc()
        assertTrue(vlc.film.start.atMs >= 11_000)
    }

    @Test
    fun `a wide m2ts begins in VLC, and a broken drive is no reason to change`() {
        unit(RealPlayer.film(1, FilmKinds.ts(LENGTH, time = true), LENGTH, name = "Disc.m2ts"), RealPlayer.film(2, TestMedia.mkv(LENGTH), LENGTH))
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        on.graph.navigator.go(Destination.Player(2))
        on.until("Media3 plays") { on.film.visible }
        on.fault = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        on.until("the second try plays") { on.fault == null && on.player!!.isPlaying }
        on.fault = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        on.until("it says so") { on.page is Destination.CantPlay }
        assertEquals(1, vlc.films.size)
    }

    @Test
    fun `a wmv begins in VLC, ends, and closes before its drive goes`() {
        unit(RealPlayer.film(1, FilmKinds.asf(), LENGTH, name = "Old.wmv"))
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        assertEquals(0, on.made.size)
        vlc.film.begins(LENGTH)
        on.run(200)
        on.session.pause()
        on.until("VLC pauses") { vlc.film.calls.last() == "pause" }
        on.session.toBack()
        on.until("it is closed") { vlc.film.closed == 1 }
        on.session.toFront()
        untilVlc(2)
        assertTrue("it stays paused", vlc.film.start.paused)
        on.session.releaseVolume(Samples.USB)
        assertEquals("before it returns", 1, vlc.film.closed)
        assertEquals(Destination.Home, on.page)
    }

    // ---- The screen

    private val view by lazy { TextureView(on.context).apply { setSurfaceTexture(SurfaceTexture(false)) } }
    private fun wmv(id: Long = 1) = RealPlayer.film(id, FilmKinds.asf(), LENGTH, name = "Old$id.wmv")
    private fun near(expected: Long, actual: Long, by: Long = 500) = assertTrue("$actual is not near $expected", actual in expected - by..expected + by)

    /** Opens it, and VLC begins. */
    private fun playing(atMs: Long = 12_000, film: Video = wmv()) {
        unit(film)
        on.graph.navigator.go(Destination.Player(1, atMs))
        gently("there is a player") { on.session.player.value is VlcPlayer }
        on.session.player.value!!.setVideoTextureView(view)
        untilVlc()
        begins()
    }

    private fun begins() {
        vlc.film.begins(LENGTH)
        on.run(500)
        view.surfaceTextureListener!!.onSurfaceTextureUpdated(view.surfaceTexture!!)
        on.run(20)
        assertTrue("it plays: ${on.film}", on.film.visible && on.player!!.isPlaying)
    }

    /** VLC says four times a second where it is. */
    private fun goOn(ms: Long) {
        val from = on.place
        for (gone in 250..ms step 250) {
            on.run(240)
            vlc.film.say(VlcEvent.Time(from + gone))
        }
        on.run(20)
    }

    private fun screenGoesFor(ms: Long) {
        playing()
        goOn(3_000)
        val at = on.place
        view.surfaceTextureListener!!.onSurfaceTextureDestroyed(view.surfaceTexture!!)
        if (ms > 0) goOn(ms)
        view.surfaceTextureListener!!.onSurfaceTextureAvailable(SurfaceTexture(false), 300, 200)
        on.run(500)
        // Without a film that is opened again there is nothing to begin.
        if (vlc.films.size == 2) {
            near(at + ms, vlc.film.start.atMs)
            begins()
        }
        goOn(12_000)
        assertEquals("a healthy film goes on", Destination.Player(1, 12_000), on.page)
        assertTrue("with its picture", vlc.film.showsPicture)
        assertTrue(on.player!!.isPlaying)
        near(at + ms + 12_500, on.place, by = 1_500)
        assertEquals("VLC was asked once more, and Media3 never", 2 to 0, vlc.films.size to on.made.size)
    }

    @Test
    fun `a screen that is gone for a moment gets its picture back at the same place`() = screenGoesFor(0)

    @Test
    fun `and one that is gone for longer`() = screenGoesFor(2_000)

    // ---- The drive

    /** Android's time stands still meanwhile, so that the first look at the film is not given up. */
    private fun asksForTheFile() {
        repeat(5_000) {
            if (on.drive.asked.get() == 1) return
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        throw AssertionError("VLC never asked for the file: ${on.film}, ${on.made.size}")
    }

    private fun driveIsOut() = on.change(1) { it.copy(available = false) }

    private fun saysUnplugged(atMs: Long) {
        on.until("it says so", 10_000) { on.page !is Destination.Player }
        assertTrue("${on.page}", on.page is Destination.Unplugged)
        near(atMs, (on.page as Destination.Unplugged).positionMs, by = 1_500)
        assertFalse(on.stored(1).watched)
        assertNull(on.player)
    }

    @Test
    fun `a drive that goes while VLC plays`() {
        playing()
        goOn(3_000)
        on.drive.unknown = true
        vlc.film.say(VlcEvent.Ended)
        // Android tells it later.
        on.run(1_000)
        assertTrue("it waits for news: ${on.page}", on.page is Destination.Player)
        assertEquals(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, on.player?.playerError?.errorCode)
        driveIsOut()
        saysUnplugged(15_500)
        // And back.
        on.drive.unknown = false
        on.change(1) { it.copy(available = true) }
        val at = (on.page as Destination.Unplugged).positionMs
        on.graph.navigator.replace(Destination.Player(1, at))
        untilVlc(2)
        assertEquals(VlcStart(atMs = at), vlc.film.start)
    }

    /** What happens at the first sign, on the thread that hears it. */
    private fun cut() = Thread { on.graph.driveFiles.cut(setOf(Samples.USB)) }.run { start(); join() }

    @Test
    fun `VLC's file is shut at the first sign, and ours is closed only after VLC is done`() {
        playing()
        goOn(3_000)
        val closes = CountDownLatch(1)
        vlc.film.closesWhen = closes
        gently("its copy is known beforehand") { on.looks.get() == 1 }
        cut()
        assertEquals("with its copies, and without waiting for VLC", 1, on.shut.size)
        assertEquals(0, on.graph.driveFiles.count)
        on.until("it says so", mostMs = 500) { on.page is Destination.Unplugged }
        near(15_500, (on.page as Destination.Unplugged).positionMs, by = 1_500)
        assertTrue("its number stays taken", on.shut.single().fileDescriptor.valid())
        closes.countDown()
        on.until("VLC is done") { vlc.film.closed == 1 && !on.shut.single().fileDescriptor.valid() }
        assertTrue(vlc.film.late.isEmpty())
        // And back.
        val at = (on.page as Destination.Unplugged).positionMs
        on.graph.driveFiles.back(Samples.USB)
        on.graph.navigator.replace(Destination.Player(1, at))
        untilVlc(2)
        assertEquals(at, vlc.film.start.atMs)
    }

    @Test
    fun `a film cut off in its last seconds has not ended`() {
        on = RealPlayer(listOf(wmv()), told = false, vlc = vlc)
        on.begin()
        on.graph.navigator.go(Destination.Player(1, LENGTH - 6_000))
        gently("there is a player") { on.session.player.value is VlcPlayer }
        on.session.player.value!!.setVideoTextureView(view)
        untilVlc()
        begins()
        cut()
        // VLC takes it for the end.
        vlc.film.say(VlcEvent.Ended)
        on.until("it says so") { on.page !is Destination.Player }
        assertTrue("${on.page}", on.page is Destination.Unplugged)
        assertFalse(on.stored(1).watched)
    }

    @Test
    fun `a drive that goes while VLC opens`() {
        unit(wmv())
        on.drive.hangs = true
        on.graph.navigator.go(Destination.Player(1, 12_000))
        asksForTheFile()
        on.drive.unknown = true
        on.drive.hangs = false
        gently("VLC could not open it") { on.session.player.value?.playerError != null }
        on.run(500)
        driveIsOut()
        saysUnplugged(12_000)
        assertEquals(0 to 0, vlc.films.size to on.made.size)
    }

    @Test
    fun `a drive Android says is out while VLC still waits for it`() {
        unit(wmv())
        on.drive.hangs = true
        on.graph.navigator.go(Destination.Player(1, 12_000))
        asksForTheFile()
        driveIsOut()
        saysUnplugged(12_000)
        on.drive.unknown = true
        on.drive.hangs = false
        on.run(2_000)
        assertTrue(on.page is Destination.Unplugged)
        assertEquals(0, vlc.films.size)
    }

    @Test
    fun `a drive nobody says anything about is a film that is gone`() {
        playing()
        on.drive.unknown = true
        vlc.film.say(VlcEvent.Failed)
        on.until("it is given up") { on.page !is Destination.Player }
        assertEquals(Destination.CantPlay(1, CantPlayReason.GONE), on.page)
        assertEquals("the drive is no reason to ask Media3", 0, on.made.size)
    }

    @Test
    fun `a drive that hangs when VLC opens the file does not load for ever`() {
        unit(wmv())
        on.drive.hangs = true
        on.graph.navigator.go(Destination.Player(1, 12_000))
        asksForTheFile()
        on.run(20_000)
        assertEquals("a slow one gets its time", Destination.Player(1, 12_000), on.page)
        on.until("it is given up", 60_000) { on.page is Destination.CantPlay }
        assertNotEquals(Destination.CantPlay(1, CantPlayReason.UNKNOWN_KIND), on.page)
        assertEquals(0, on.made.size)
        on.drive.hangs = false
    }

    @Test
    fun `a drive that is only just back gives its wmv to VLC all the same`() {
        unit(wmv().copy(available = false))
        on.graph.navigator.go(Destination.Player(1, 12_000))
        on.until("it waits for the drive") { on.page is Destination.Unplugged }
        on.drive.unknown = true
        on.change(1) { it.copy(available = true) }
        on.graph.navigator.replace(Destination.Player(1, 12_000))
        on.run(10_000)
        assertEquals("nobody complains yet", Destination.Player(1, 12_000), on.page)
        on.drive.unknown = false
        untilVlc()
        assertEquals(12_000, vlc.film.start.atMs)
    }

    // ---- The end

    @Test
    fun `a jump to the last seconds and back again is not the end`() {
        playing()
        val old = vlc.film
        on.session.seekTo(LENGTH - 1_000)
        on.session.seekTo(5_000)
        old.say(VlcEvent.Buffering(0f), VlcEvent.Ended)
        untilVlc(2)
        assertEquals(5_000, vlc.film.start.atMs)
        begins()
        goOn(6_000)
        assertFalse(on.stored(1).watched)
        assertEquals(Destination.Player(1, 12_000), on.page)
        near(11_500, on.place)
    }

    // ---- What does nothing is not shown

    @Test
    fun `a film VLC cannot jump in has no bar and no chapters`() {
        unit(wmv())
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        vlc.film.inside = vlc.film.inside.copy(chapters = listOf(VlcChapter(0, "Start"), VlcChapter(20_000, "Middle")))
        vlc.film.begins(LENGTH)
        vlc.film.say(VlcEvent.Seekable(false))
        on.run(500)
        assertTrue(on.player!!.isPlaying)
        assertEquals(LENGTH, on.film.durationMs)
        assertFalse(on.film.canJump)
        assertFalse(on.film.hasSeekBar)
        assertTrue(on.film.chapters.isEmpty)
        vlc.film.say(VlcEvent.Seekable(true), VlcEvent.Buffering(50f), VlcEvent.Buffering(100f))
        on.run(100)
        assertTrue(on.film.hasSeekBar)
        assertEquals(2, on.film.chapters.list.size)
    }

    @Test
    fun `a film VLC cannot jump in does not start over for ever at a bad spot`() {
        unit(wmv())
        on.graph.navigator.go(Destination.Player(1))
        fun fromItsStart(count: Int) {
            untilVlc(count)
            vlc.film.begins(LENGTH, atMs = 0)
            vlc.film.say(VlcEvent.Seekable(false))
            on.run(500)
            assertTrue(on.player!!.isPlaying)
            near(300, on.place)
            goOn(12_000)
        }
        fun fails() {
            on.drive.out = true
            vlc.film.say(VlcEvent.Failed)
            on.until("the fault") { on.player?.playerError != null }
            on.drive.out = false
        }
        fromItsStart(1)
        fails()
        fromItsStart(2)
        goOn(1_000)
        fails()
        on.until("it gives up", 5_000) { on.page is Destination.CantPlay }
        on.run(2_000)
        assertEquals(2, vlc.films.size)
    }

    @Test
    fun `a film VLC cannot jump in is opened again to start again`() {
        playing()
        vlc.film.say(VlcEvent.Seekable(false))
        on.run(100)
        val before = on.player
        on.graph.navigator.replace(Destination.Player(1, 0))
        gently("there is another player") { on.player != null && on.player !== before }
        on.player!!.setVideoTextureView(view)
        untilVlc(2)
        assertEquals(VlcStart(), vlc.film.start)
        begins()
        near(500, on.place)
    }

    @Test
    fun `a jump made before there is a player counts`() {
        unit(wmv())
        on.drive.stuck = true
        on.graph.navigator.go(Destination.Player(1, 12_000))
        gently("the film is known") { on.film.video != null }
        assertNull(on.player)
        on.session.seekTo(5_000)
        on.drive.stuck = false
        untilVlc()
        assertEquals(5_000, vlc.film.start.atMs)
    }

    @Test
    fun `without a session of its own there are no switches for the sound`() {
        vlc.session = 0
        playing()
        assertFalse(on.film.soundEffects)
        on.end()
        vlc.films.clear()
        vlc.session = 77
        playing()
        assertTrue(on.film.soundEffects)
    }

    // ---- Whether it can jump

    private val marks = listOf(VlcChapter(0, "Start"), VlcChapter(20_000, "Middle"))
    private fun jumpsAsked() = vlc.film.calls.filter { it.startsWith("seek") }
    private fun flv(durationMs: Long = LENGTH) = RealPlayer.film(1, FilmKinds.flv(LENGTH), LENGTH, name = "Old.flv").copy(durationMs = durationMs)

    /** What VLC says when it begins, and whether it can jump only when asked to say so. */
    private fun says(vararg first: VlcEvent) =
        vlc.film.say(VlcEvent.Buffering(0f), *first, VlcEvent.Playing, VlcEvent.Pictures(1), VlcEvent.Buffering(100f), VlcEvent.Time(vlc.film.start.atMs))

    private fun canJump(chapters: Int) {
        assertTrue("${on.film}", on.film.canJump && on.film.hasSeekBar)
        assertEquals(chapters, on.film.chapters.list.size)
        val before = jumpsAsked().size
        on.session.seekTo(25_000)
        // It is asked on a thread of its own.
        on.until("VLC is asked", 5_000) { jumpsAsked().size > before }
        assertEquals("seek 25000", jumpsAsked().drop(before).single())
        vlc.film.jumps()
        vlc.film.say(VlcEvent.Time(25_000))
        on.run(300)
        near(25_200, on.session.positionMs.value)
    }

    private fun cannotJump() {
        assertFalse("${on.film}", on.film.canJump || on.film.hasSeekBar)
        assertTrue(on.film.chapters.isEmpty)
        val before = jumpsAsked().size
        val at = on.place
        on.session.seekTo(25_000)
        // At once, as the clock puts it right a moment later.
        near(at, on.session.positionMs.value)
        on.run(100)
        assertEquals(before, jumpsAsked().size)
        near(at, on.session.positionMs.value)
    }

    /** Media3 plays it for a while, and then its decoder fails. */
    private fun changes(film: Video, startMs: Long? = null, before: () -> Unit) {
        unit(film)
        on.overheard = mutableListOf()
        on.open(1, startMs)
        val from = on.place
        on.until("it has played") { on.place > from + 3_000 }
        before()
        on.fault = PlaybackException.ERROR_CODE_DECODING_FAILED
        gently("VLC takes over") { on.session.player.value is VlcPlayer }
    }

    @Test
    fun `VLC says at any moment whether it can jump, and it counts from then on`() {
        unit(wmv())
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        vlc.film.inside = vlc.film.inside.copy(chapters = marks)
        // Before it plays.
        says(VlcEvent.Length(LENGTH), VlcEvent.Seekable(false))
        on.run(500)
        assertTrue(on.player!!.isPlaying)
        cannotJump()
        // While it plays, and it goes on playing.
        vlc.film.say(VlcEvent.Seekable(true))
        on.run(20)
        canJump(chapters = 2)
        vlc.film.say(VlcEvent.Seekable(false))
        on.run(20)
        cannotJump()
    }

    @Test
    fun `a length VLC only says while it plays brings the bar and the chapters`() {
        unit(wmv().copy(durationMs = 0))
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        vlc.film.inside = vlc.film.inside.copy(chapters = marks)
        says(VlcEvent.Seekable(true))
        on.run(500)
        assertTrue(on.player!!.isPlaying)
        assertFalse(on.film.hasSeekBar)
        vlc.film.say(VlcEvent.Length(LENGTH))
        on.run(20)
        assertEquals(LENGTH, on.film.durationMs)
        canJump(chapters = 2)
    }

    @Test
    fun `a length only VLC knows is saved at once, for the lists, and put right later`() {
        unit(wmv().copy(durationMs = 0, positionMs = 12_000), wmv(2))
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        says(VlcEvent.Seekable(true))
        on.run(500)
        assertEquals("nothing is known yet", emptyList<Any>(), on.graph.videos.lengths)
        vlc.film.say(VlcEvent.Length(LENGTH))
        on.run(20)
        assertEquals(LENGTH, on.stored(1).durationMs)
        assertEquals("the place stays", 12_000, on.stored(1).positionMs)
        // It says it again, a little different, and plays on.
        vlc.film.say(VlcEvent.Length(LENGTH + 20), VlcEvent.Seekable(false), VlcEvent.Length(LENGTH + 40), VlcEvent.Seekable(true))
        on.run(20)
        assertEquals("not for every word", listOf(1L to LENGTH), on.graph.videos.lengths)
        on.run(12_000)
        val saved = listOf(1L to LENGTH, 1L to LENGTH + 40)
        assertEquals(saved, on.graph.videos.lengths)
        // The next one has its length, and the one before gets nothing more.
        on.graph.navigator.go(Destination.Player(2))
        untilVlc(2)
        vlc.film.begins(LENGTH + 5_000)
        on.run(500)
        assertEquals(saved, on.graph.videos.lengths)
        assertEquals(LENGTH, on.stored(2).durationMs)
    }

    /** VLC first takes the film for a quarter as long as it is. */
    private fun guessed() {
        unit(wmv().copy(durationMs = 0))
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        says(VlcEvent.Length(LENGTH / 4), VlcEvent.Seekable(true))
        on.run(500)
        assertEquals(LENGTH / 4, on.stored(1).durationMs)
    }

    @Test
    fun `a length that was guessed is put right on pause, and when the film is left`() {
        guessed()
        vlc.film.say(VlcEvent.Length(LENGTH / 2))
        on.run(20)
        on.session.pause()
        on.run(20)
        assertEquals(LENGTH / 2, on.stored(1).durationMs)
        vlc.film.say(VlcEvent.Length(LENGTH))
        on.run(20)
        on.graph.navigator.back()
        on.run(20)
        assertEquals(LENGTH, on.stored(1).durationMs)
    }

    @Test
    fun `also after the app was away`() {
        guessed()
        on.session.toBack()
        on.session.toFront()
        untilVlc(2)
        says(VlcEvent.Length(LENGTH), VlcEvent.Seekable(true))
        on.run(500)
        on.session.pause()
        on.run(20)
        assertEquals(LENGTH, on.stored(1).durationMs)
    }

    @Test
    fun `a length the library finds meanwhile stays`() {
        guessed()
        on.change(1) { it.copy(durationMs = LENGTH + 1_000) }
        for (ms in listOf(LENGTH + 1_000, LENGTH)) {
            vlc.film.say(VlcEvent.Length(ms))
            on.run(20)
            on.session.pause()
            on.run(20)
        }
        assertEquals(LENGTH + 1_000, on.stored(1).durationMs)
    }

    @Test
    fun `a length Media3 guessed is put right by VLC`() {
        changes(RealPlayer.film(1, TestMedia.mkv(LENGTH), LENGTH).copy(durationMs = 0)) { assertEquals(LENGTH, on.stored(1).durationMs) }
        untilVlc()
        says(VlcEvent.Length(LENGTH - 4_000), VlcEvent.Seekable(true))
        on.run(500)
        on.session.pause()
        on.run(20)
        assertEquals(LENGTH - 4_000, on.stored(1).durationMs)
    }

    @Test
    fun `a film that has left the library meanwhile plays on without its length being saved`() {
        unit(wmv().copy(durationMs = 0))
        on.graph.navigator.go(Destination.Player(1))
        untilVlc()
        says(VlcEvent.Seekable(true))
        on.run(500)
        on.graph.videos.films.value = emptyList()
        vlc.film.say(VlcEvent.Length(LENGTH))
        on.run(500)
        assertTrue(on.player!!.isPlaying)
        assertEquals(LENGTH, on.film.durationMs)
        assertEquals(emptyList<Video>(), on.graph.videos.films.value)
    }

    @Test
    fun `a film that should go on at a place VLC cannot jump to plays from its start`() {
        unit(wmv())
        on.graph.navigator.go(Destination.Player(1, 12_000))
        untilVlc()
        assertEquals(12_000, vlc.film.start.atMs)
        vlc.film.say(VlcEvent.Length(LENGTH), VlcEvent.Seekable(false), VlcEvent.Playing, VlcEvent.Pictures(1), VlcEvent.Buffering(100f), VlcEvent.Time(0))
        on.run(500)
        near(400, on.session.positionMs.value)
        cannotJump()
        // The app leaves the front and comes back.
        on.session.toBack()
        on.session.toFront()
        untilVlc(2)
        says(VlcEvent.Length(LENGTH), VlcEvent.Seekable(true))
        on.run(500)
        canJump(chapters = 0)
    }

    @Test
    fun `a jump while VLC still opens the film is made once it can`() {
        unit(wmv())
        on.graph.navigator.go(Destination.Player(1, 12_000))
        untilVlc()
        on.session.seekTo(5_000)
        vlc.film.begins(LENGTH)
        on.run(100)
        assertEquals(listOf("seek 5000"), jumpsAsked())
    }

    @Test
    fun `where Media3 could only play from the start, VLC can jump`() {
        changes(flv()) { assertFalse(on.film.canJump) }
        // Nothing is known about it yet, so nothing stands in the way.
        assertTrue("${on.film}", on.film.canJump && on.film.hasSeekBar)
        untilVlc()
        near(3_200, vlc.film.start.atMs)
        vlc.film.inside = vlc.film.inside.copy(chapters = marks)
        on.session.seekTo(15_000)
        vlc.film.begins(36_000)
        on.run(20)
        assertEquals(listOf("seek 15000"), jumpsAsked())
        vlc.film.jumps()
        vlc.film.say(VlcEvent.Time(15_000))
        on.run(500)
        near(15_500, on.session.positionMs.value)
        assertEquals("the length is VLC's", 36_000, on.film.durationMs)
        canJump(chapters = 2)
    }

    @Test
    fun `where Media3 could jump, VLC cannot, and what Media3 still says counts no more`() {
        val data = TestMedia.mkv(LENGTH, TestMedia.chapters(listOf(TestMedia.Mark(0, "Start"), TestMedia.Mark(20_000, "Middle"))))
        changes(RealPlayer.film(1, data, LENGTH), 12_000) { assertEquals(2, on.film.chapters.list.size) }
        untilVlc()
        near(15_200, vlc.film.start.atMs)
        says(VlcEvent.Length(36_000), VlcEvent.Seekable(false))
        on.run(500)
        cannotJump()
        assertEquals(36_000, on.film.durationMs)
        val old = on.made.single()
        assertTrue("it would say otherwise", old.isCurrentMediaItemSeekable)
        for (listener in on.overheard!!) {
            listener.onPlaybackStateChanged(Player.STATE_READY)
            listener.onTimelineChanged(old.currentTimeline, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
            listener.onTracksChanged(old.currentTracks)
        }
        cannotJump()
        assertEquals(36_000, on.film.durationMs)
        // The chapters that are in the file itself are still known.
        vlc.film.say(VlcEvent.Seekable(true))
        on.run(20)
        canJump(chapters = 2)
    }

    @Test
    fun `chapters only Media3 knew make room for those of VLC`() {
        // In an mp4 only the players find them. Our own reader knows mkv.
        val marks = TestMedia.chpl(listOf(TestMedia.Mark(0, "Start"), TestMedia.Mark(20_000, "Middle")))
        val data = FilmKinds.fragmented(LENGTH, listAtMs = 2_000, extra = TestMedia.box("udta", marks))
        changes(RealPlayer.film(1, data, LENGTH, "a.mp4")) { assertEquals(2, on.film.chapters.list.size) }
        assertTrue("${on.film.chapters}", on.film.chapters.isEmpty)
        untilVlc()
        vlc.film.inside = vlc.film.inside.copy(chapters = listOf(VlcChapter(0, "One"), VlcChapter(10_000, "Two"), VlcChapter(30_000, "Three")))
        vlc.film.begins(LENGTH)
        on.run(500)
        assertEquals(listOf(0L, 10_000, 30_000), on.film.chapters.list.map { it.startMs })
    }

    /** Media3 plays a film it cannot jump in, fails, and fails again as it starts anew. */
    private fun failsTwice(first: Int, second: Int) {
        unit(flv())
        on.open(1)
        on.until("it has played") { on.place > 5_000 }
        assertFalse(on.film.canJump)
        on.fault = first
        on.until("it failed") { on.fault == null }
        on.fault = second
        untilVlc()
        near(5_200, vlc.film.start.atMs)
        on.graph.navigator.back()
        on.run(200)
        near(5_200, on.stored(1).positionMs)
    }

    @Test
    fun `a decoder that is refused twice does not cost the place`() =
        failsTwice(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)

    @Test
    fun `nor does any other second try`() {
        failsTwice(PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED, PlaybackException.ERROR_CODE_DECODING_FAILED)
        on.end()
        vlc.films.clear()
        failsTwice(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, PlaybackException.ERROR_CODE_DECODING_FAILED)
    }

    @Test
    fun `a length only Media3 knew is no longer shown`() {
        changes(RealPlayer.film(1, TestMedia.mkv(LENGTH), LENGTH).copy(durationMs = 0)) { assertEquals(LENGTH, on.film.durationMs) }
        untilVlc()
        says(VlcEvent.Seekable(true))
        on.run(500)
        assertTrue(on.player!!.isPlaying)
        assertEquals(0, on.film.durationMs)
        assertFalse(on.film.hasSeekBar)
    }

    @Test
    fun `VLC begins where the film was asked to, also when Media3 would have begun at the start`() {
        // Media3 cannot jump in it, and goes to the start before it finds that it has no decoder.
        unit(flv(), unsupported = setOf("video/avc"))
        on.graph.navigator.go(Destination.Player(1, 12_000))
        untilVlc()
        assertEquals(12_000, vlc.film.start.atMs)
        on.end()
        vlc.films.clear()
        // Or its decoder does not start.
        unit(flv())
        on.fault = PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        on.graph.navigator.go(Destination.Player(1, 12_000))
        untilVlc()
        assertEquals(12_000, vlc.film.start.atMs)
        assertEquals(1, on.made.size)
    }

    // ---- Without VLC

    @Test
    fun `without VLC nothing is read before Media3 opens the film, and its word is the last`() {
        val films = arrayOf(wmv(), dts(2), RealPlayer.film(3, FilmKinds.ts(LENGTH, video = 0xEA, sound = 0x83, clock = false), LENGTH, "a.ts"))
        on = RealPlayer(films.toList())
        on.unsupported = noDts
        on.begin()
        for ((i, film) in films.withIndex()) {
            on.drive.opens.set(0)
            on.graph.navigator.go(Destination.Player(film.id))
            on.run(20)
            assertEquals("its player is there at once", i + 1, on.made.size)
            on.until("it is given up") { on.page is Destination.CantPlay }
            assertEquals(Destination.CantPlay(film.id, CantPlayReason.UNKNOWN_KIND), on.page)
            assertEquals("and there is no second one", i + 1, on.made.size)
        }
        assertEquals(listOf(0, 0, 0), on.readBefore)
        on.end()
        // This is how it looks with VLC.
        unit(dts())
        on.graph.navigator.go(Destination.Player(1))
        gently("Media3 has it") { on.made.size == 1 }
        assertEquals(listOf(1), on.readBefore)
    }
}
