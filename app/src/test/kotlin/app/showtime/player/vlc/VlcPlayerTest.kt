@file:OptIn(UnstableApi::class)

package app.showtime.player.vlc

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import app.showtime.R
import app.showtime.player.chapters.chaptersIn
import app.showtime.player.subtitles.CueStore
import app.showtime.player.subtitles.soundTracks
import app.showtime.player.subtitles.subtitleTracks
import java.io.File
import java.io.FileNotFoundException
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [29, 33, 36])
class VlcPlayerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = File.createTempFile("film", ".wmv").apply { writeBytes(ByteArray(10_000) { 1 }); deleteOnExit() }
    private val vlc = FakeVlc()
    private val worker = Worker()
    private val lines = FakeLines()
    private val store = CueStore()
    private val opened = mutableListOf<ParcelFileDescriptor>()
    private var driveOut = false
    private var opensWith: RuntimeException? = null
    @Volatile private var driveWaits: CountDownLatch? = null
    private val files = HeldFiles { _ ->
        driveWaits?.await()
        opensWith?.let { throw it }
        if (driveOut) throw FileNotFoundException("No drive")
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).also { opened += it }
    }
    private val said = mutableListOf<String>()
    private val player = VlcPlayer(context, vlc, files, lines, store, thread = worker)
    private val film get() = vlc.film
    private val view by lazy { TextureView(context).apply { setSurfaceTexture(SurfaceTexture(false)) } }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                said += listOf("", "idle", "buffering", "ready", "ended")[state]
            }

            override fun onPlayWhenReadyChanged(play: Boolean, reason: Int) {
                said += "${if (play) "play" else "pause"} $reason"
            }

            override fun onRenderedFirstFrame() {
                said += "picture"
            }

            override fun onPlayerError(error: PlaybackException) {
                said += "error ${error.errorCode}"
            }
        })
    }

    @After
    fun end() {
        worker.byItself = true
        player.release()
        worker.work()
        run()
        assertEquals("every file is closed", 0, files.count)
        opened.forEach { assertFalse(it.fileDescriptor.valid()) }
        vlc.films.forEach {
            assertEquals("closed once", 1, it.closed)
            assertEquals(emptyList<String>(), it.late)
            assertTrue("VLC lets go first", it.fileWasOpen)
        }
    }

    private fun run(ms: Long = 20) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    /** Like FilmSession does it. */
    private fun open(atMs: Long = 0, play: Boolean = true) {
        player.setVideoTextureView(view)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)), atMs)
        player.playWhenReady = play
        player.prepare()
        run()
    }

    private fun playing(atMs: Long = 0, lengthMs: Long = 60_000, play: Boolean = true) {
        open(atMs, play)
        film.begins(lengthMs)
        run(500)
    }

    /** Lets time go by while VLC says four times a second where it is. */
    private fun goOn(ms: Long) {
        val from = player.currentPosition
        for (gone in 250..ms step 250) {
            run(250)
            film.say(VlcEvent.Time(from + gone))
        }
        run()
    }

    private fun near(expected: Long, actual: Long) = assertTrue("$actual is not near $expected", actual in expected - 300..expected + 300)

    // ---- Opening

    @Test
    fun `opens, plays and shows the first picture`() {
        open()
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertEquals(listOf("show", "volume 1.0", "play"), film.calls)
        assertFalse(player.isPlaying)
        film.begins(60_000)
        // Ready comes with the tracks, a moment later.
        run(500)
        assertTrue(player.isPlaying)
        assertEquals(60_000, player.duration)
        assertFalse("no picture was drawn yet", "picture" in said)
        view.surfaceTextureListener!!.onSurfaceTextureUpdated(view.surfaceTexture!!)
        view.surfaceTextureListener!!.onSurfaceTextureUpdated(view.surfaceTexture!!)
        assertEquals(1, said.count { it == "picture" })
        run(1_000)
        near(1_000, player.currentPosition)
    }

    @Test
    fun `nothing is loaded before a film needs it`() {
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.playWhenReady = true
        run(1_000)
        assertEquals(0, vlc.loads)
        assertEquals(0, files.count)
        assertEquals(Player.STATE_IDLE, player.playbackState)
    }

    @Test
    fun `begins at the place asked for, paused when that is wished`() {
        playing(atMs = 12_000, play = false)
        assertEquals(VlcStart(atMs = 12_000, paused = true), film.start)
        film.jumps()
        run()
        assertEquals(Player.STATE_READY, player.playbackState)
        assertFalse(player.isPlaying)
        assertEquals(12_000, player.currentPosition)
        run(2_000)
        assertEquals(12_000, player.currentPosition)
        player.play()
        assertEquals("play", film.calls.last())
        assertTrue(player.isPlaying)
    }

    @Test
    fun `a change of mind while it opens is kept until VLC can be told`() {
        open()
        player.pause()
        player.seekTo(30_000)
        player.playbackParameters = PlaybackParameters(1.5f, 2f)
        assertFalse("VLC would stop for good", "pause" in film.calls)
        assertFalse("VLC would not hear it", film.calls.any { it.startsWith("seek") })
        film.begins()
        run()
        assertEquals(1, film.calls.count { it == "pause" })
        assertEquals(1, film.calls.count { it == "seek 30000" })
        assertTrue("speed 1.5" in film.calls)
        assertEquals("the pitch stays", PlaybackParameters(1.5f, 1f), player.playbackParameters)
        assertEquals("the old time does not count", 30_000, player.currentPosition)
        film.say(VlcEvent.Buffering(0f), VlcEvent.Buffering(100f))
        run(500)
        assertEquals(Player.STATE_READY, player.playbackState)
        assertFalse(player.isPlaying)
    }

    @Test
    fun `waits a moment for a screen, as VLC leaves out a picture it cannot draw`() {
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.playWhenReady = true
        player.prepare()
        run(500)
        assertFalse("play" in film.calls)
        player.setVideoTextureView(view)
        assertEquals(listOf("show", "play"), film.calls.takeLast(2))
        run(3_000)
        assertEquals("not twice", 1, film.calls.count { it == "play" })
    }

    @Test
    fun `plays without a screen when none comes`() {
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
        run(2_500)
        assertEquals(1, film.calls.count { it == "play" })
        // A screen that comes later still gets the picture.
        film.begins()
        run()
        val blind = film
        player.setVideoTextureView(view)
        run()
        assertEquals(1, blind.closed)
        assertEquals(listOf("show", "play"), film.calls.filter { it == "show" || it == "play" })
    }

    @Test
    fun `a film whose first picture takes 15 seconds goes on`() {
        open()
        film.say(VlcEvent.Length(60_000), VlcEvent.Playing, VlcEvent.Buffering(100f))
        run()
        goOn(15_000)
        assertNull(player.playerError)
        film.say(VlcEvent.Pictures(1))
        goOn(15_000)
        assertNull(player.playerError)
        assertTrue(player.isPlaying)
    }

    @Test
    fun `a film that is opened paused shows its picture`() {
        open(atMs = 12_000, play = false)
        film.begins()
        run(500)
        assertEquals("VLC gives out a picture only after a jump", listOf("seek 12000"), film.calls.filter { it.startsWith("seek") })
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        film.jumps()
        run(500)
        draws()
        run()
        assertEquals(Player.STATE_READY, player.playbackState)
        assertEquals(12_000, player.currentPosition)
        assertTrue("picture" in said)
        film.say(VlcEvent.Buffering(100f))
        run(1_000)
        assertEquals("once", 1, film.calls.count { it.startsWith("seek") })
        assertFalse(player.isPlaying)
    }

    @Test
    fun `a picture VLC draws while it fills up counts, also when it is paused just then`() {
        open(atMs = 12_000)
        film.say(VlcEvent.Length(60_000), VlcEvent.Seekable(true), VlcEvent.Playing, VlcEvent.Buffering(0f), VlcEvent.Pictures(1))
        run(500)
        draws()
        player.pause()
        run()
        film.say(VlcEvent.Buffering(100f))
        run(500)
        assertTrue("picture" in said)
    }

    @Test
    fun `the beginning that VLC draws before it jumps is not shown`() {
        open(atMs = 12_000)
        film.say(VlcEvent.Length(60_000), VlcEvent.Seekable(true), VlcEvent.Playing, VlcEvent.Pictures(1))
        run(500)
        draws()
        run()
        assertFalse("picture" in said)
        film.say(VlcEvent.Buffering(0f), VlcEvent.Buffering(100f), VlcEvent.Time(12_000))
        run(500)
        draws()
        run()
        assertTrue("picture" in said)
    }

    // ---- Jumping and the end

    @Test
    fun `a jump waits for VLC, and its old times do not count`() {
        playing()
        player.seekTo(40_000)
        assertEquals("seek 40000", film.calls.last())
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        film.say(VlcEvent.Time(700))
        run()
        assertEquals(40_000, player.currentPosition)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        film.say(VlcEvent.Buffering(0f), VlcEvent.Buffering(100f), VlcEvent.Time(39_500))
        run()
        assertTrue(player.isPlaying)
        near(39_500, player.currentPosition)
    }

    @Test
    fun `a step of one second is not confirmed by a time from before it`() {
        playing()
        goOn(5_000)
        val to = player.currentPosition + 1_000
        player.pause()
        player.seekTo(to)
        film.say(VlcEvent.Time(to - 1_000), VlcEvent.Buffering(100f), VlcEvent.Time(to - 750))
        run()
        assertEquals(to, player.currentPosition)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        film.say(VlcEvent.Buffering(0f), VlcEvent.Buffering(60f), VlcEvent.Buffering(100f))
        run()
        assertEquals("also while paused, when VLC tells no time", Player.STATE_READY, player.playbackState)
        assertEquals(to, player.currentPosition)
    }

    @Test
    fun `jumps wait for one another, and only the last counts`() {
        playing()
        player.seekTo(10_000)
        player.seekTo(11_000)
        player.seekTo(12_000)
        fun seeks() = film.calls.filter { it.startsWith("seek") }
        assertEquals(listOf("seek 10000"), seeks())
        film.say(VlcEvent.Buffering(0f), VlcEvent.Buffering(100f), VlcEvent.Time(10_000))
        run()
        assertEquals(listOf("seek 10000", "seek 12000"), seeks())
        assertEquals(12_000, player.currentPosition)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        film.say(VlcEvent.Buffering(0f), VlcEvent.Buffering(100f), VlcEvent.Time(12_000))
        run()
        assertTrue(player.isPlaying)
        near(12_000, player.currentPosition)
    }

    @Test
    fun `a jump VLC says nothing about does not stop the film for ever`() {
        for (paused in listOf(false, true)) {
            playing()
            if (paused) player.pause()
            player.seekTo(40_000)
            player.seekTo(41_000)
            goOn(9_500)
            if (paused) run(1_000)
            assertEquals("seek 41000", film.calls.last { it.startsWith("seek") })
            assertEquals(Player.STATE_READY, player.playbackState)
            assertNull(player.playerError)
        }
    }

    @Test
    fun `ended closes the file, and from the start again opens it anew`() {
        playing(lengthMs = 20_000)
        goOn(19_000)
        val first = film
        first.say(VlcEvent.Ended)
        run()
        assertEquals(Player.STATE_ENDED, player.playbackState)
        assertEquals(20_000, player.currentPosition)
        assertEquals(1, first.closed)
        assertEquals(0, files.count)
        // As FilmSession repeats a film.
        player.seekTo(0)
        player.play()
        run()
        assertNotSame(first, film)
        assertEquals(VlcStart(), film.start)
        first.say(VlcEvent.Failed)
        film.begins(20_000)
        run()
        assertTrue(player.isPlaying)
        assertNull(player.playerError)
    }

    /** VLC has ended before it got to a jump. It begins again there. */
    private fun goesOnAt(ms: Long, old: FakeVlcFilm) {
        waitFor("it is open again") { vlc.films.size == 2 }
        assertFalse("ended" in said)
        assertEquals(1, old.closed)
        assertEquals(VlcStart(atMs = ms), film.start)
        film.begins(60_000)
        run(500)
        assertTrue(player.isPlaying)
        near(ms + 500, player.currentPosition)
    }

    @Test
    fun `a jump back from the last seconds counts, also when VLC ends first`() {
        playing()
        val old = film
        player.seekTo(59_000)
        player.seekTo(10_000)
        // The first jump has come through, and the second still waits for VLC to be done with that.
        old.say(VlcEvent.Buffering(0f), VlcEvent.Ended)
        run()
        goesOnAt(10_000, old)
    }

    @Test
    fun `a jump VLC has not begun when it ends counts as well`() {
        playing()
        goOn(58_000)
        val old = film
        player.seekTo(10_000)
        assertEquals("seek 10000", old.calls.last())
        old.say(VlcEvent.Ended)
        run()
        goesOnAt(10_000, old)
    }

    @Test
    fun `and so does one while it looks whether the drive is still there`() {
        playing()
        goOn(5_000)
        val old = film
        val answers = CountDownLatch(1)
        driveWaits = answers
        old.say(VlcEvent.Ended)
        run()
        player.seekTo(10_000)
        answers.countDown()
        assertFalse("VLC is done and would not hear it", "seek 10000" in old.calls)
        goesOnAt(10_000, old)
    }

    @Test
    fun `a jump to the very end still ends`() {
        playing()
        player.seekTo(59_900)
        film.say(VlcEvent.Buffering(0f), VlcEvent.Ended)
        run()
        assertEquals(Player.STATE_ENDED, player.playbackState)
        assertEquals(1, vlc.films.size)
    }

    @Test
    fun `a film VLC cannot jump in can still be played again`() {
        open()
        film.begins(20_000)
        film.say(VlcEvent.Seekable(false))
        run(500)
        goOn(19_000)
        film.say(VlcEvent.Ended)
        run()
        assertEquals(Player.STATE_ENDED, player.playbackState)
        player.seekTo(0)
        player.play()
        run()
        assertEquals(2, vlc.films.size)
        assertEquals(VlcStart(), film.start)
    }

    @Test
    fun `an end that comes too soon is the drive when the file cannot be read`() {
        playing()
        goOn(5_000)
        driveOut = true
        film.say(VlcEvent.Ended)
        untilSaid("error ${PlaybackException.ERROR_CODE_IO_UNSPECIFIED}")
        assertFalse("ended" in said)
        near(5_500, player.currentPosition)
        // And it can try again from there.
        driveOut = false
        player.prepare()
        run()
        assertNull(player.playerError)
        near(5_500, film.start.atMs)
    }

    @Test
    fun `an end that comes too soon in a file that can be read is the end`() {
        playing()
        film.say(VlcEvent.Ended)
        untilSaid("ended")
        assertNull(player.playerError)
    }

    // ---- What goes wrong

    /** The look at the drive is done by a thread that really runs. */
    private fun untilSaid(what: String) {
        // Little of Android's time and much of the real, or the player gives up on a busy machine first.
        repeat(1_000) {
            if (what in said) return
            run(2)
            Thread.sleep(5)
        }
        throw AssertionError("Waited in vain for $what: $said")
    }

    @Test
    fun `VLC that does not start is an error of its own`() {
        vlc.starts = false
        open()
        assertEquals("error ${VlcPlayer.CANNOT_START}", said.last { it.startsWith("error") })
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertEquals(0, files.count)
    }

    @Test
    fun `VLC that cannot make a player is the same, and closes the file`() {
        vlc.opens = false
        open()
        assertTrue("error ${VlcPlayer.CANNOT_START}" in said)
        assertEquals(0, files.count)
    }

    @Test
    fun `a file that is not there`() {
        driveOut = true
        open(atMs = 7_000)
        assertTrue("error ${PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND}" in said)
        assertEquals(7_000, player.currentPosition)
    }

    @Test
    fun `a drive Android no longer knows is the drive and not VLC`() {
        for ((why, code) in listOf(
            IllegalArgumentException("Volume not found") to PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            IllegalStateException("Unknown volume") to PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        )) {
            said.clear()
            opensWith = why
            open()
            assertTrue("$said", "error $code" in said)
            opensWith = null
        }
        // And while it plays.
        said.clear()
        playing()
        opensWith = IllegalArgumentException("Volume not found")
        film.say(VlcEvent.Failed)
        untilSaid("error ${PlaybackException.ERROR_CODE_IO_UNSPECIFIED}")
    }

    @Test
    fun `a file VLC can make nothing of`() {
        open()
        film.say(VlcEvent.Failed)
        untilSaid("error ${PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED}")
    }

    @Test
    fun `a film that breaks off on the way`() {
        playing()
        film.say(VlcEvent.Failed)
        untilSaid("error ${PlaybackException.ERROR_CODE_DECODING_FAILED}")
    }

    @Test
    fun `VLC that throws ends the film and not the app`() {
        playing()
        film.throwsAt = "pause"
        player.pause()
        run()
        assertEquals(PlaybackException.ERROR_CODE_DECODING_FAILED, player.playerError?.errorCode)
    }

    @Test
    fun `no picture although the film has one`() {
        open()
        film.say(VlcEvent.Length(60_000), VlcEvent.Playing, VlcEvent.Buffering(100f))
        run()
        goOn(19_000)
        assertNull("a slow unit gets time", player.playerError)
        goOn(3_000)
        assertEquals(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, player.playerError?.errorCode)
    }

    @Test
    fun `a film in which VLC finds nothing`() {
        open()
        film.inside = VlcInside()
        film.say(VlcEvent.Length(60_000), VlcEvent.Playing, VlcEvent.Buffering(100f))
        run()
        repeat(64) {
            film.say(VlcEvent.Time(it * 250L))
            run(250)
        }
        untilSaid("error ${PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED}")
    }

    @Test
    fun `a film with only sound needs no picture`() {
        open()
        film.inside = VlcInside(sounds = listOf(VlcSound(1, null, null)), heard = 1)
        film.say(VlcEvent.Length(60_000), VlcEvent.Playing, VlcEvent.Buffering(100f))
        run()
        goOn(20_000)
        assertNull(player.playerError)
    }

    @Test
    fun `a drive that hangs is given up, a pause is not`() {
        playing()
        player.pause()
        run(60_000)
        assertNull(player.playerError)
        player.play()
        run(19_000)
        assertNull(player.playerError)
        run(2_000)
        untilSaid("error ${PlaybackException.ERROR_CODE_IO_UNSPECIFIED}")
    }

    @Test
    fun `a film that never opens is given up`() {
        open()
        run(26_000)
        untilSaid("error ${PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED}")
    }

    /** The whole app stands still, as on a unit that is busy with something else. */
    private fun standsStill(ms: Long) = ShadowSystemClock.advanceBy(Duration.ofMillis(ms))

    @Test
    fun `time in which the app stood still does not count while a film opens`() {
        open()
        standsStill(40_000)
        run(5_000)
        assertNull(player.playerError)
        film.begins()
        run(500)
        assertTrue(player.isPlaying)
    }

    @Test
    fun `nor while it plays, or looks for something to play`() {
        open()
        film.inside = VlcInside()
        film.begins()
        run(1_000)
        standsStill(40_000)
        run(5_000)
        assertNull("its tracks may still come", player.playerError)
        film.inside = FakeVlcFilm(opened.last(), film.start).inside
        film.say(VlcEvent.TracksChanged)
        run(500)
        assertTrue(player.isPlaying)
        standsStill(40_000)
        run(5_000)
        assertNull(player.playerError)
    }

    @Test
    fun `nor while the drive is asked`() {
        val answers = CountDownLatch(1)
        playing()
        driveWaits = answers
        film.say(VlcEvent.Ended)
        run(500)
        standsStill(40_000)
        run(1_000)
        assertNull("the drive gets its time", player.playerError)
        answers.countDown()
        waitFor("it ends") { player.playbackState == Player.STATE_ENDED }
        assertNull(player.playerError)
    }

    /** A player with a thread of its own, on a drive whose files open with [opener]. */
    private fun onItsOwn(vlc: VlcSource = this.vlc, opener: () -> ParcelFileDescriptor, what: (VlcPlayer, HeldFiles) -> Unit) {
        val files = HeldFiles { opener() }
        val player = VlcPlayer(context, vlc, files, lines, store)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)), 7_000)
        player.playWhenReady = true
        player.prepare()
        what(player, files)
        player.release()
        assertTrue(files.awaitClosed(5_000))
    }

    private fun really() = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)

    /** For what other threads do. */
    private fun waitFor(what: String, done: () -> Boolean) {
        repeat(2_000) {
            if (done()) return
            run(1)
            Thread.sleep(2)
        }
        throw AssertionError("Waited in vain until $what")
    }

    @Test
    fun `a drive that hangs in opening the file is given up`() {
        val answers = CountDownLatch(1)
        val asked = AtomicInteger()
        onItsOwn(opener = { asked.incrementAndGet(); answers.await(); really() }) { player, _ ->
            waitFor("it opens the file") { asked.get() == 1 }
            run(23_000)
            assertNull("a slow drive gets its time", player.playerError)
            run(8_000)
            assertEquals(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, player.playerError?.errorCode)
            assertEquals(Player.STATE_IDLE, player.playbackState)
            assertEquals(7_000, player.currentPosition)
            waitFor("the drive was asked") { asked.get() == 2 }
            run(1_000)
            assertEquals("once", 2, asked.get())
            answers.countDown()
        }
        assertTrue(vlc.films.none { "play" in it.calls })
    }

    @Test
    fun `a drive that answers while it is being given up gets its film after all`() {
        val answers = CountDownLatch(1)
        val later = CountDownLatch(1)
        val asked = AtomicInteger()
        onItsOwn(opener = { (if (asked.incrementAndGet() == 1) answers else later).await(); really() }) { player, _ ->
            waitFor("it opens the file") { asked.get() == 1 }
            run(25_500)
            waitFor("it asks the drive") { asked.get() == 2 }
            answers.countDown()
            waitFor("VLC has it") { vlc.films.size == 1 }
            // There is no screen here, which it waits for.
            waitFor("it plays") {
                run(5)
                "play" in film.calls
            }
            film.begins()
            run(6_000)
            // Its tracks come from a thread of its own.
            waitFor("it is ready") { player.playbackState == Player.STATE_READY }
            assertNull(player.playerError)
            later.countDown()
        }
    }

    @Test
    fun `VLC that hangs as it loads is not the film's fault`() {
        val goesOn = CountDownLatch(1)
        val stuck = object : VlcSource {
            override val there = true
            override fun load(context: Context): VlcLibrary? {
                goesOn.await()
                return null
            }
        }
        onItsOwn(stuck, ::really) { player, _ ->
            run(26_000)
            waitFor("it is given up") { player.playerError != null }
            assertEquals(VlcPlayer.CANNOT_START, player.playerError?.errorCode)
            goesOn.countDown()
        }
    }

    // ---- Letting go

    @Test
    fun `released, it says nothing more and does not wait for VLC`() {
        playing()
        val last = film
        worker.byItself = false
        last.say(VlcEvent.Time(5_000), VlcEvent.Ended)
        said.clear()
        player.release()
        assertEquals("the surface goes first", "hide", last.calls.last())
        assertEquals("VLC still has the file", 1, files.count)
        assertFalse(files.awaitClosed(1))
        run(60_000)
        assertEquals(emptyList<String>(), said)
        worker.work()
        assertEquals(1, last.closed)
        assertTrue(files.awaitClosed(0))
    }

    @Test
    fun `the main thread can wait for the file while VLC closes it`() {
        playing()
        worker.byItself = false
        player.release()
        thread { Thread.sleep(50); worker.work() }
        assertTrue(files.awaitClosed(5_000))
        assertEquals(1, film.closed)
    }

    @Test
    fun `released before VLC has opened, the file is never opened`() {
        worker.byItself = false
        open()
        assertEquals("a drive has to wait for it already", 1, files.count)
        player.release()
        worker.work()
        run()
        assertTrue(opened.isEmpty())
        assertEquals(0, files.count)
        assertEquals(0, vlc.films.size)
    }

    @Test
    fun `released while VLC opens, without the main thread's help`() {
        worker.byItself = false
        open()
        // VLC's own thread gets this far, but the main thread has not heard of it.
        val work = thread { worker.work() }
        work.join()
        assertEquals(1, vlc.films.size)
        player.release()
        thread { worker.work() }
        assertTrue(files.awaitClosed(5_000))
        assertEquals(1, film.closed)
        assertFalse("play" in film.calls)
    }

    @Test
    fun `released while VLC opens, a close that fails still closes the file`() {
        worker.byItself = false
        open()
        vlc.onOpen = {
            it.closeThrows = true
            player.release()
        }
        worker.work()
        assertEquals(1, film.closed)
        assertEquals(0, files.count)
    }

    @Test
    fun `the next film waits until VLC has closed the one before`() {
        playing()
        val first = film
        val closes = CountDownLatch(1)
        first.closesWhen = closes
        worker.byItself = false
        player.release()
        val old = thread { worker.work() }
        val next = VlcPlayer(context, vlc, files, lines, store)
        next.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        next.prepare()
        Thread.sleep(200)
        assertEquals("the decoder is still taken", 1, vlc.films.size)
        closes.countDown()
        old.join()
        repeat(200) { if (vlc.films.size < 2) Thread.sleep(5) }
        assertEquals(2, vlc.films.size)
        next.release()
        assertTrue(files.awaitClosed(5_000))
    }

    @Test
    fun `but not for ever`() {
        playing()
        val closes = CountDownLatch(1)
        film.closesWhen = closes
        worker.byItself = false
        player.release()
        val old = thread { worker.work() }
        val next = VlcPlayer(context, vlc, files, lines, store)
        next.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        next.prepare()
        repeat(600) { if (vlc.films.size < 2) Thread.sleep(5) }
        assertEquals(2, vlc.films.size)
        next.release()
        assertFalse("the first one is still there", files.awaitClosed(100))
        closes.countDown()
        old.join()
        assertTrue(files.awaitClosed(5_000))
    }

    @Test
    fun `another film closes the one before`() {
        playing()
        val first = film
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)), 3_000)
        run()
        assertEquals(1, first.closed)
        assertNotSame(first, film)
        assertEquals(3_000, film.start.atMs)
        assertEquals(1, files.count)
    }

    @Test
    fun `stop closes the file and keeps the place`() {
        playing()
        goOn(4_000)
        player.stop()
        assertEquals(0, files.count)
        assertEquals(Player.STATE_IDLE, player.playbackState)
        near(4_500, player.currentPosition)
    }

    // ---- The screen

    private fun screenGoes() = view.surfaceTextureListener!!.onSurfaceTextureDestroyed(view.surfaceTexture!!)
    private fun screenComes() = view.surfaceTextureListener!!.onSurfaceTextureAvailable(SurfaceTexture(false), 300, 200)
    private fun draws() = view.surfaceTextureListener!!.onSurfaceTextureUpdated(view.surfaceTexture!!)

    @Test
    fun `the screen changes its size, and goes`() {
        playing()
        val before = film.surface!!
        view.surfaceTextureListener!!.onSurfaceTextureSizeChanged(view.surfaceTexture!!, 300, 200)
        assertEquals("resize 300 200", film.calls.last())
        assertTrue(screenGoes())
        assertEquals("hide", film.calls.last())
        assertFalse(before.isValid)
        // The sound goes on, for as long as nobody can see the film.
        run(300)
        goOn(20_000)
        assertNull(player.playerError)
        assertEquals(1, vlc.films.size)
    }

    private fun pictureComesBack(awayMs: Long) {
        playing()
        draws()
        goOn(5_000)
        val at = player.currentPosition
        val before = film
        screenGoes()
        if (awayMs > 0) run(awayMs)
        screenComes()
        run()
        assertEquals(1, before.closed)
        assertNotSame(before, film)
        near(at + awayMs, film.start.atMs)
        assertEquals(1, before.calls.count { it == "play" })
        said.clear()
        film.begins()
        run(500)
        draws()
        assertTrue("there is a picture", film.showsPicture)
        assertTrue("and the app knows", "picture" in said)
        goOn(20_000)
        assertNull(player.playerError)
        assertTrue(player.isPlaying)
    }

    @Test
    fun `a screen that is gone for a moment gets its picture back`() = pictureComesBack(0)

    @Test
    fun `a screen that comes back later gets it at once`() = pictureComesBack(1_000)

    @Test
    fun `a screen that comes back to a paused film leaves it paused`() {
        playing()
        player.pause()
        screenGoes()
        screenComes()
        run()
        assertTrue(film.start.paused)
        assertFalse(player.playWhenReady)
    }

    @Test
    fun `the next player gets a texture VLC is not drawing on`() {
        playing()
        val used = view.surfaceTexture
        player.release()
        assertNotSame(used, view.surfaceTexture)
        assertNull(view.surfaceTextureListener)
    }

    /** Hands out what it shows: nothing once it has a texture nobody drew on. */
    private inner class Shown : TextureView(context) {
        val drawnOn = SurfaceTexture(false)
        var closedBefore = -1
        init {
            setSurfaceTexture(drawnOn)
            layout(0, 0, 1920, 1080)
        }
        override fun isAvailable() = true
        override fun getBitmap(width: Int, height: Int): Bitmap {
            closedBefore = film.closed
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        }
        fun kept() = getTag(R.id.film_last_picture) as Bitmap?
    }

    @Test
    fun `its last picture is kept before VLC closes`() {
        val view = Shown()
        player.setVideoTextureView(view)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.playWhenReady = true
        player.prepare()
        run()
        film.begins()
        run(500)
        view.surfaceTextureListener!!.onSurfaceTextureUpdated(view.surfaceTexture!!)
        player.release()
        assertEquals("VLC empties the view as it closes", 0, view.closedBefore)
        assertEquals(1280 to 720, view.kept()?.let { it.width to it.height })
        assertNotSame("and is cut off at once", view.drawnOn, view.surfaceTexture)
    }

    @Test
    fun `a view nothing was drawn on has no last picture`() {
        val view = Shown()
        player.setVideoTextureView(view)
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
        player.prepare()
        run()
        player.release()
        assertNull(view.kept())
    }

    @Test
    fun `a view another player has taken is left alone`() {
        playing()
        val other = VlcScreen(view, player)
        view.surfaceTextureListener = other
        val used = view.surfaceTexture
        player.clearVideoTextureView(view)
        assertEquals(used, view.surfaceTexture)
        assertEquals(other, view.surfaceTextureListener)
        assertEquals("hide", film.calls.last())
    }

    @Test
    fun `the size of the picture counts the shape of its pixels`() {
        playing()
        assertEquals(720, player.videoSize.width)
        assertEquals(16f / 15, player.videoSize.pixelWidthHeightRatio)
        film.say(VlcEvent.Size(720, 560, 1.5f))
        run()
        assertEquals(560, player.videoSize.height)
    }

    // ---- Sharing the sound

    private val audio get() = shadowOf(context.getSystemService(AudioManager::class.java))
    private fun focus(change: Int) {
        audio.lastAudioFocusRequest.audioFocusRequest.let { request ->
            val say = AudioManager.OnAudioFocusChangeListener::class.java
            val listener = request.javaClass.getMethod("getOnAudioFocusChangeListener").invoke(request)
            say.getMethod("onAudioFocusChange", Int::class.java).invoke(listener, change)
        }
        run()
    }

    @Test
    fun `a call stops the film for a while, and it goes on by itself`() {
        playing()
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(player.isPlaying)
        assertTrue("it still wants to", player.playWhenReady)
        assertEquals("pause", film.calls.last())
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(player.isPlaying)
        assertEquals("play", film.calls.last())
    }

    @Test
    fun `a voice that speaks up turns the film down`() {
        playing()
        player.volume = 0.5f
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertEquals("volume 0.1", film.calls.last())
        assertTrue(player.isPlaying)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertEquals("volume 0.5", film.calls.last())
        assertEquals(0.5f, player.volume)
    }

    @Test
    fun `another app that plays pauses the film for good`() {
        playing()
        focus(AudioManager.AUDIOFOCUS_LOSS)
        assertEquals("pause ${Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS}", said.last())
        assertFalse(player.playWhenReady)
        player.play()
        assertTrue(player.isPlaying)
    }

    @Test
    fun `no sound allowed means no film`() {
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        open()
        assertFalse(player.playWhenReady)
        assertTrue(film.start.paused)
    }

    @Test
    fun `headphones that come out pause the film`() {
        playing()
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        run()
        assertEquals("pause ${Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY}", said.last())
        player.release()
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        run()
    }

    // ---- Tracks, subtitles and chapters

    private fun text(id: String, language: String) = Format.Builder().setId(id).setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES).setLanguage(language).build()
    private fun heard(id: String, language: String) = Format.Builder().setId(id).setSampleMimeType(MimeTypes.AUDIO_DTS).setLanguage(language).build()

    @Test
    fun `picks sound by override, and keeps it when the film starts again`() {
        playing()
        val sounds = soundTracks(player.currentTracks)
        assertEquals(listOf("en", "it"), sounds.map { it.language })
        assertEquals(listOf("in:vlc:1", "in:vlc:2"), sounds.map { it.id })
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(sounds[1].inside!!, 0)).build()
        assertEquals("sound 2", film.calls.last())
        assertTrue(player.currentTracks.groups.single { it.mediaTrackGroup == sounds[1].inside }.isSelected)
        player.stop()
        player.prepare()
        run()
        film.begins()
        run(500)
        assertEquals("sound 2", film.calls.last())
    }

    @Test
    fun `takes the language of the settings`() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguage("it").build()
        playing()
        assertEquals("it", film.start.language)
        assertEquals("sound 2", film.calls.last())
    }

    private fun sound(i: Int) {
        val group = soundTracks(player.currentTracks)[i].inside!!
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(group, 0)).build()
    }

    @Test
    fun `nothing is heard until the tracks can be told`() {
        lines.seen = SeenTracks(listOf(heard("7", "en"), heard("8", "it")))
        lines.takesMs = 600
        open()
        assertFalse("play" in film.calls)
        run(700)
        assertEquals("play", film.calls.last())
        film.begins()
        run(500)
        assertEquals(Player.STATE_READY, player.playbackState)
        assertEquals(listOf("in:7", "in:8"), soundTracks(player.currentTracks).map { it.id })
    }

    @Test
    fun `a slow list does not hold up the film, and a pick stays when it comes`() {
        lines.seen = SeenTracks(listOf(heard("7", "en"), heard("8", "it")), listOf(text("3", "en")))
        lines.takesMs = 4_000
        open()
        run(1_100)
        assertEquals("play", film.calls.last())
        film.begins()
        run(500)
        assertEquals(Player.STATE_READY, player.playbackState)
        assertEquals(listOf("in:vlc:1", "in:vlc:2"), soundTracks(player.currentTracks).map { it.id })
        sound(1)
        run(3_000)
        val now = soundTracks(player.currentTracks)
        assertEquals(listOf("in:7", "in:8"), now.map { it.id })
        assertEquals(1, subtitleTracks(player.currentTracks).size)
        assertTrue(player.currentTracks.groups.single { it.mediaTrackGroup == now[1].inside }.isSelected)
        assertEquals("sound 2", film.calls.last { it.startsWith("sound") })
    }

    @Test
    fun `sound tracks keep the names Media3 has for them`() {
        lines.seen = SeenTracks(listOf(heard("7", "en"), heard("8", "it")))
        playing()
        assertEquals(listOf("in:7", "in:8"), soundTracks(player.currentTracks).map { it.id })
    }

    @Test
    fun `subtitles come from Media3, one at a time, and stop with the film`() {
        lines.seen = SeenTracks(subtitles = listOf(text("3", "en"), text("4", "pt")))
        playing()
        val subtitles = subtitleTracks(player.currentTracks)
        assertEquals(listOf("in:3", "in:4"), subtitles.map { it.id })
        assertEquals("none before one is picked", emptyList<Int>(), lines.followed)
        fun pick(i: Int?) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, i == null)
                .apply { if (i != null) setOverrideForType(TrackSelectionOverride(subtitles[i].inside!!, 0)) }.build()
            run()
        }
        pick(1)
        assertEquals(listOf("Line of 1"), store.at(0).map { it.text.toString() })
        pick(0)
        assertEquals(1, lines.following)
        assertEquals(listOf("Line of 0"), store.at(0).map { it.text.toString() })
        pick(null)
        assertEquals(0, lines.following)
        assertTrue(store.at(0).isEmpty())
        pick(0)
        player.release()
        run()
        assertEquals(0, lines.following)
    }

    @Test
    fun `tells of its tracks all at once`() {
        lines.seen = SeenTracks(subtitles = listOf(text("3", "en")))
        open()
        run(5_000)
        assertTrue("only subtitles would look like a damaged film", player.currentTracks.isEmpty)
        film.begins()
        run(500)
        assertEquals(4, player.currentTracks.groups.size)
    }

    @Test
    fun `is ready only with its tracks, and waits for a picture that comes late`() {
        open()
        val picture = film.inside.picture
        film.inside = film.inside.copy(picture = null)
        film.begins()
        run(1_000)
        assertTrue("the app would turn it away", player.currentTracks.isEmpty)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        film.inside = film.inside.copy(picture = picture)
        film.say(VlcEvent.TracksChanged)
        run(500)
        assertEquals(Player.STATE_READY, player.playbackState)
        assertEquals(3, player.currentTracks.groups.size)
    }

    @Test
    fun `VLC's chapters are where the app looks for them`() {
        open()
        film.inside = film.inside.copy(chapters = listOf(VlcChapter(0, "Start"), VlcChapter(20_000, null)))
        film.begins()
        run(500)
        val found = chaptersIn(player.currentTracks.groups.map { it.getTrackFormat(0) })
        assertEquals(listOf(0L to "Start", 20_000L to null), found.map { it.startMs to it.title })
    }

    @Test
    fun `tells which audio session it plays on`() {
        open()
        assertEquals(77, player.audioSessionId)
    }

    @Test
    fun `only offers what works`() {
        playing()
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
        assertFalse(player.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE))
        assertFalse(player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS))
        film.say(VlcEvent.Seekable(false))
        run()
        assertFalse(player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
    }
}
