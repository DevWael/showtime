@file:OptIn(UnstableApi::class)

package app.showtime.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.showtime.core.model.RepeatMode
import app.showtime.core.model.SubtitlesOn
import app.showtime.core.model.TrackChoice
import app.showtime.core.model.Video
import app.showtime.core.model.WhenCarStarts
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.player.TestMedia.Mark
import app.showtime.player.TestMedia.Spoken
import app.showtime.testing.Samples
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val LENGTH = 40_000L

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [29, 33, 36])
class FilmSessionTest {
    private val one = RealPlayer.film(1, TestMedia.mkv(LENGTH, TestMedia.chapters(listOf(Mark(0, "Start"), Mark(20_000, "Middle")))), LENGTH)
    private val two = RealPlayer.film(2, TestMedia.mkv(LENGTH), LENGTH)
    private val three = RealPlayer.film(3, TestMedia.mkv(LENGTH), LENGTH, volume = Samples.SD)

    /** Too long to be read in one go, so its file is open while it plays. */
    private val long by lazy { RealPlayer.film(4, TestMedia.mkv(300_000), 300_000) }
    private lateinit var on: RealPlayer

    private fun openLong() {
        on.drive.closeMs = 200
        on.open(4, 10_000)
        assertEquals(1, on.files.count)
    }

    private fun unit(vararg waiting: Video, films: List<Video> = listOf(one, two, three)) = RealPlayer(films, waiting.toList()).also { on = it }

    @After
    fun end() = on.end()

    private fun near(expected: Long, actual: Long, by: Long = 400) = assertTrue("$actual is not near $expected", actual in expected - by..expected + by)

    private fun settings(f: (app.showtime.core.model.AppSettings) -> app.showtime.core.model.AppSettings) = runBlocking { on.graph.settings.update(f) }

    // ---- Opening, and where it starts

    @Test
    fun `there is no player until a film opens, and one while it plays`() {
        unit().begin()
        on.run(500)
        assertEquals(0, on.made.size)
        on.open(1)
        assertEquals(1, on.made.size)
        assertTrue(on.player!!.isPlaying)
        assertEquals(listOf("Start", "Middle"), on.film.chapters.list.map { it.title })
        assertEquals(LENGTH, on.film.durationMs)
    }

    @Test
    fun `carries on from the saved place`() {
        unit(films = listOf(one.copy(positionMs = 12_000))).begin()
        on.open(1)
        near(12_000, on.place)
    }

    @Test
    fun `a place asked for wins over the saved one`() {
        unit(films = listOf(one.copy(positionMs = 12_000))).begin()
        on.open(1, 25_000)
        near(25_000, on.place)
    }

    @Test
    fun `a film left at its very end starts again`() {
        unit(films = listOf(one.copy(positionMs = LENGTH - 1_000))).begin()
        on.open(1)
        near(0, on.place)
    }

    @Test
    fun `another place in the same film jumps without opening it again`() {
        unit().begin()
        on.open(1)
        on.session.pause()
        on.graph.navigator.replace(Destination.Player(1, 30_000))
        on.until("it plays there") { on.place >= 30_000 && on.player!!.isPlaying }
        assertEquals(1, on.made.size)
    }

    @Test
    fun `a film that is no longer in the list goes back`() {
        unit().begin()
        on.graph.navigator.go(Destination.Player(99))
        on.run(200)
        assertEquals(Destination.Home, on.page)
        assertEquals(0, on.made.size)
    }

    // ---- Saving the place

    @Test
    fun `saves the place when paused, jumping, leaving, and by itself`() {
        unit().begin()
        on.open(1)
        on.until("it has played") { on.place > 2_000 }
        on.session.pause()
        on.run(40)
        near(on.place, on.stored(1).positionMs)
        on.session.seekTo(15_000)
        on.run(40)
        near(15_000, on.stored(1).positionMs)
        on.session.play()
        on.run(10_500)
        // Every five seconds.
        assertTrue("saved ${on.stored(1).positionMs}", on.stored(1).positionMs > 19_500)
        val before = on.place
        on.graph.navigator.back()
        on.run(40)
        near(before, on.stored(1).positionMs)
    }

    @Test
    fun `leaving at the very end counts as watched`() {
        unit().begin()
        on.open(1, LENGTH - 2_500)
        on.graph.navigator.back()
        on.run(40)
        assertTrue(on.stored(1).watched)
        assertEquals(0, on.stored(1).positionMs)
    }

    // ---- Letting go

    @Test
    fun `leaving closes the player and the file`() {
        unit(films = listOf(long)).begin()
        openLong()
        val player = on.player!!
        on.graph.navigator.back()
        on.until("the file is closed") { on.files.count == 0 }
        assertNull(on.player)
        assertTrue((player as ExoPlayer).isReleased)
        assertNull(on.session.state.value.videoId)
    }

    @Test
    fun `taking a drive out saves, closes the file before it returns, and leaves the film`() {
        unit(films = listOf(long, two)).begin()
        openLong()
        on.session.releaseVolume(Samples.USB)
        // No waiting in between: the drive is unmounted right after this call.
        assertEquals(0, on.files.count)
        assertNull(on.player)
        on.run(40)
        near(10_000, on.stored(4).positionMs)
        assertEquals(Destination.Home, on.page)
        on.open(2)
        assertTrue(on.player!!.isPlaying)
    }

    @Test
    fun `another drive does not concern the film`() {
        unit().begin()
        on.open(1)
        on.session.releaseVolume(Samples.SD)
        on.run(100)
        assertTrue(on.player!!.isPlaying)
    }

    @Test
    fun `going away lets go of everything, coming back stays paused at the same place`() {
        unit(films = listOf(long)).begin()
        openLong()
        on.session.toBack()
        on.until("the file is closed") { on.files.count == 0 }
        assertNull(on.player)
        near(10_000, on.stored(4).positionMs)
        on.run(5_000)
        on.session.toFront()
        on.until("it is back") { on.film.visible }
        on.run(500)
        assertFalse(on.player!!.isPlaying)
        assertFalse(on.film.playing)
        near(10_000, on.place)
        assertEquals(2, on.made.size)
    }

    @Test
    fun `coming back plays on when the settings say so`() {
        unit().begin()
        settings { it.copy(whenCarStarts = WhenCarStarts.START_PLAYING) }
        on.open(1, 10_000)
        on.session.toBack()
        on.session.toFront()
        on.until("it plays") { on.player?.isPlaying == true }
        near(10_000, on.place)
    }

    @Test
    fun `but not a film the viewer had paused`() {
        unit().begin()
        settings { it.copy(whenCarStarts = WhenCarStarts.START_PLAYING) }
        on.open(1, 10_000)
        on.session.pause()
        on.session.toBack()
        on.session.toFront()
        on.until("it is back") { on.film.visible }
        on.run(500)
        assertFalse(on.player!!.isPlaying)
    }

    @Test
    fun `a film that was open when the unit was switched off waits, paused`() {
        unit(films = listOf(one.copy(positionMs = 8_000)))
        on.graph.navigator.go(Destination.Player(1))
        on.session.start()
        on.run(100)
        assertEquals("Nothing opens before the app is in front", 0, on.made.size)
        on.session.toFront()
        on.until("it is there") { on.film.visible }
        on.run(300)
        assertFalse(on.player!!.isPlaying)
        near(8_000, on.place)
    }

    // ---- The end

    private fun toTheEnd() {
        on.open(1, LENGTH - 1_500)
    }

    @Test
    fun `at the end it is watched, counts down and plays the next film in place`() {
        unit(two).begin()
        toTheEnd()
        on.until("the end") { on.film.ending != null }
        assertEquals(10, on.film.ending!!.seconds)
        assertEquals(2L, on.film.ending!!.next.id)
        assertTrue(on.stored(1).watched)
        on.run(3_000)
        assertEquals(7, on.film.ending!!.seconds)
        on.until("the next film plays", 10_000) { on.film.video?.id == 2L && on.film.visible }
        assertEquals(Destination.Player(2), on.page)
        assertTrue(on.graph.queue.entries.value.isEmpty())
        assertTrue("Watched stays watched", on.stored(1).watched)
        on.graph.navigator.back()
        on.run(40)
        assertEquals(Destination.Home, on.page)
    }

    @Test
    fun `stopping during the countdown takes nothing from the list`() {
        unit(two).begin()
        toTheEnd()
        on.until("the end") { on.film.ending != null }
        on.session.stopHere()
        on.run(12_000)
        assertEquals(Destination.Home, on.page)
        assertEquals(1, on.graph.queue.entries.value.size)
        assertEquals(0, on.files.count)
    }

    @Test
    fun `one film at a time waits for a tap`() {
        unit(two).begin()
        settings { it.copy(playOneAfterAnother = false) }
        toTheEnd()
        on.until("the end") { on.film.ending != null }
        on.run(15_000)
        assertNull(on.film.ending!!.seconds)
        on.session.playNext()
        on.until("the next film plays") { on.film.video?.id == 2L && on.film.visible }
    }

    @Test
    fun `with nothing waiting it says so`() {
        unit().begin()
        toTheEnd()
        on.until("the last page") { on.page == Destination.QueueEnd(1) }
        assertNull(on.player)
        assertTrue(on.stored(1).watched)
    }

    @Test
    fun `repeat one starts the same film again and leaves the list alone`() {
        unit(two).begin()
        settings { it.copy(repeat = RepeatMode.ONE) }
        toTheEnd()
        on.until("it starts again") { on.place < 5_000 && on.player?.isPlaying == true }
        assertEquals(1L, on.film.video!!.id)
        assertEquals(1, on.graph.queue.entries.value.size)
    }

    @Test
    fun `repeat all puts the film at the end of the list`() {
        unit(two).begin()
        settings { it.copy(repeat = RepeatMode.ALL) }
        toTheEnd()
        on.until("the next film plays") { on.film.video?.id == 2L && on.film.visible }
        assertEquals(listOf(1L), on.graph.queue.entries.value.map { it.video.id })
    }

    @Test
    fun `repeat all with one film plays that again`() {
        unit().begin()
        settings { it.copy(repeat = RepeatMode.ALL) }
        toTheEnd()
        on.until("the end") { on.film.ending != null }
        on.until("it starts again") { on.film.ending == null && on.player?.isPlaying == true && on.place < 5_000 }
        assertEquals(1L, on.film.video!!.id)
        assertTrue(on.graph.queue.entries.value.isEmpty())
    }

    @Test
    fun `the countdown goes on after the app was away`() {
        unit(two).begin()
        settings { it.copy(whenCarStarts = WhenCarStarts.START_PLAYING) }
        toTheEnd()
        on.until("the end") { on.film.ending != null }
        on.run(2_000)
        on.session.toBack()
        on.run(20_000)
        assertEquals(1L, on.film.video!!.id)
        on.session.toFront()
        on.until("the next film plays") { on.film.video?.id == 2L && on.film.visible }
    }

    @Test
    fun `the countdown follows a list that changes, and ends with it`() {
        unit(two, three).begin()
        toTheEnd()
        on.until("the end") { on.film.ending != null }
        runBlocking { on.graph.queue.remove(1) }
        on.run(1_100)
        assertEquals(3L, on.film.ending!!.next.id)
        runBlocking { on.graph.queue.clear() }
        on.run(1_100)
        assertEquals(Destination.QueueEnd(1), on.page)
    }

    @Test
    fun `next in the middle of a film keeps its place`() {
        unit(two).begin()
        on.open(1, 15_000)
        on.session.playNext()
        on.until("the next film plays") { on.film.video?.id == 2L && on.film.visible }
        near(15_000, on.stored(1).positionMs)
        assertFalse(on.stored(1).watched)
    }

    // ---- When something is wrong

    private fun broken(name: String, data: ByteArray) = RealPlayer.film(1, data, LENGTH, name)

    private fun gaveUp(film: Video): CantPlayReason {
        unit(films = listOf(film)).begin()
        on.graph.navigator.go(Destination.Player(1))
        on.until("it gives up") { on.page is Destination.CantPlay }
        val reason = (on.page as Destination.CantPlay).reason
        assertNull(on.player)
        on.until("the file is closed") { on.files.count == 0 }
        on.graph.navigator.back()
        on.run(40)
        assertEquals("The film is not below the message", Destination.Home, on.page)
        return reason
    }

    @Test
    fun `a film full of nonsense is damaged`() = assertEquals(CantPlayReason.DAMAGED, gaveUp(broken("a.mkv", ByteArray(50_000) { (it * 7).toByte() })))

    @Test
    fun `a file of another kind is not`() = assertEquals(CantPlayReason.UNKNOWN_KIND, gaveUp(broken("a.rmvb", ByteArray(50_000) { (it * 7).toByte() })))

    @Test
    fun `a file that is not there any more`() {
        val film = broken("a.mkv", ByteArray(1))
        File(android.net.Uri.parse(film.uri).path!!).delete()
        assertEquals(CantPlayReason.GONE, gaveUp(film))
    }

    @Test
    fun `no picture or no sound is said, not played`() {
        for (kind in listOf("video/x-vnd.on2.vp8", "audio/ac3")) {
            unit().unsupported = setOf(kind)
            on.begin()
            on.graph.navigator.go(Destination.Player(1))
            on.until("it gives up") { on.page is Destination.CantPlay }
            assertEquals(Destination.CantPlay(1, CantPlayReason.UNKNOWN_KIND), on.page)
            on.end()
        }
    }

    @Test
    fun `a drive pulled out keeps the place, and the film carries on when it is back`() {
        unit().begin()
        on.open(1, 10_000)
        on.drive.out = true
        on.change(1) { it.copy(available = false) }
        on.until("it says so") { on.page is Destination.Unplugged }
        near(10_000, (on.page as Destination.Unplugged).positionMs)
        assertNull(on.player)
        near(10_000, on.stored(1).positionMs)
        on.drive.out = false
        on.change(1) { it.copy(available = true) }
        // What the page does when the film is back.
        on.graph.navigator.replace(Destination.Player(1, (on.page as Destination.Unplugged).positionMs))
        on.until("it plays on") { on.player?.isPlaying == true }
        near(10_000, on.place)
    }

    @Test
    fun `reading fails first and Android tells later that the drive is out`() {
        unit().begin()
        on.drive.out = true
        on.graph.navigator.go(Destination.Player(1, 10_000))
        on.until("reading failed") { on.made.lastOrNull()?.playerError != null }
        on.run(1_000)
        assertTrue("It waits for news: ${on.page}", on.page is Destination.Player)
        on.change(1) { it.copy(available = false) }
        on.until("it says so") { on.page is Destination.Unplugged }
        near(10_000, (on.page as Destination.Unplugged).positionMs)
    }

    @Test
    fun `a short hiccup of the drive passes by itself`() {
        unit().begin()
        on.drive.out = true
        on.graph.navigator.go(Destination.Player(1, 10_000))
        on.until("reading failed") { on.made.lastOrNull()?.playerError != null }
        on.drive.out = false
        on.until("it plays") { on.player?.isPlaying == true }
        near(10_000, on.place)
        assertEquals(1, on.made.size)
    }

    @Test
    fun `a film that is not plugged in does not open`() {
        unit(films = listOf(one.copy(available = false, positionMs = 9_000))).begin()
        on.graph.navigator.go(Destination.Player(1))
        on.run(200)
        assertEquals(Destination.Unplugged(1, 9_000), on.page)
        assertEquals(0, on.made.size)
    }

    // ---- Files that are shut under it

    /** What happens at the first sign, on the thread that hears it. */
    private fun cut() = Thread { on.graph.driveFiles.cut(setOf(Samples.USB)) }.run { start(); join() }

    @Test
    fun `the film's file is shut under it, and the place is kept`() {
        unit(films = listOf(long, two)).begin()
        on.open(4, 10_000)
        assertEquals("it is being read", 1, on.graph.driveFiles.count)
        on.run(1_000)
        val at = on.place
        cut()
        assertEquals(0, on.graph.driveFiles.count)
        on.until("it says so", mostMs = 500) { on.page is Destination.Unplugged }
        near(at, (on.page as Destination.Unplugged).positionMs)
        near(at, on.stored(4).positionMs)
        assertFalse("it did not end", on.stored(4).watched)
        assertNull(on.player)
        // It stayed after all.
        on.graph.driveFiles.back(Samples.USB)
        on.graph.navigator.replace(Destination.Player(4, (on.page as Destination.Unplugged).positionMs))
        on.until("it plays on") { on.player?.isPlaying == true }
        near(at, on.place)
    }

    @Test
    fun `also with a finger on the bar, and then the time is where the film was`() {
        unit(films = listOf(long)).begin()
        on.open(4, 10_000)
        on.session.hold()
        on.run(300)
        val at = on.place
        cut()
        on.until("it says so", mostMs = 500) { on.page is Destination.Unplugged }
        near(at, (on.page as Destination.Unplugged).positionMs, 50)
        near(at, on.stored(4).positionMs, 50)
    }

    @Test
    fun `a fault after the cut is never the film's`() {
        for (fault in listOf(null, PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED)) {
            on = RealPlayer(listOf(long), told = false).begin()
            on.open(4, 10_000)
            cut()
            on.fault = fault
            // Without a fault the player reads on, and is refused.
            if (fault == null) on.session.seekTo(200_000)
            on.until("$fault: it says so") { on.page !is Destination.Player }
            assertTrue("$fault: ${on.page}", on.page is Destination.Unplugged)
            near(if (fault == null) 200_000 else 10_000, (on.page as Destination.Unplugged).positionMs, 1_000)
            assertFalse(on.stored(4).watched)
            on.end()
        }
    }

    @Test
    fun `a file that is shut in the middle of a read is a fault, not the end of the film`() {
        on = RealPlayer(listOf(long), told = false).begin()
        on.open(4, 10_000)
        on.drive.readMs = 50
        on.session.seekTo(200_000)
        on.run(100)
        cut()
        on.until("reading failed") { on.page !is Destination.Player }
        assertTrue("${on.page}", on.page is Destination.Unplugged)
        assertFalse(on.stored(4).watched)
        near(200_000, on.stored(4).positionMs, 1_000)
    }

    // ---- Speed and sound

    @Test
    fun `speed changes while it plays, and voices keep their pitch`() {
        unit().begin()
        on.open(1)
        settings { it.copy(speed = 1.5f) }
        on.run(40)
        assertEquals(1.5f, on.player!!.playbackParameters.speed)
        assertEquals(1f, on.player!!.playbackParameters.pitch)
        assertEquals(1.5f, on.session.state.value.speed)
        on.graph.navigator.go(Destination.Player(2))
        on.until("the next film plays") { on.film.video?.id == 2L && on.film.visible }
        assertEquals(1.5f, on.player!!.playbackParameters.speed)
    }

    @Test
    fun `holding the film still is not pausing it`() {
        unit().begin()
        on.open(1)
        on.session.hold()
        on.run(100)
        assertFalse(on.player!!.isPlaying)
        assertTrue(on.film.playing)
        on.session.letGo()
        on.run(100)
        assertTrue(on.player!!.isPlaying)
    }

    // ---- Subtitles

    private val spoken = mapOf(
        "eng" to listOf(Spoken(5_000, 1_000, "Hello"), Spoken(10_000, 1_000, "Goodbye")),
        "ita" to listOf(Spoken(5_000, 1_000, "Ciao")),
    )

    private fun talking(sidecar: String? = null): Video {
        val film = RealPlayer.film(1, TestMedia.mkv(LENGTH, subtitles = if (sidecar == null) spoken else emptyMap()), LENGTH)
        if (sidecar != null) File(android.net.Uri.parse(film.uri).path!!).resolveSibling("Film_1.en.srt").writeText(sidecar)
        return film
    }

    private fun at(ms: Long): List<String> {
        on.session.seekTo(ms)
        on.run(1_500)
        return on.lines
    }

    /** What is read from the drive meanwhile takes as long as it takes. */
    private fun soon(line: String, ms: Long) {
        on.session.seekTo(ms)
        on.until("$line at $ms", 20_000) { on.lines == listOf(line) }
    }

    private fun opened(film: Video, offset: Long = 0, startMs: Long = 0) {
        unit(films = listOf(film))
        on.graph.videos.choices[1] = TrackChoice(1, subtitleOffsetMs = offset)
        on.begin()
        on.open(1, startMs)
        on.session.pause()
        on.until("there are subtitles") { on.film.subtitle != null }
        on.run(1_500)
    }

    private val srt = "1\n00:00:05,000 --> 00:00:06,000\nHello\n\n2\n00:00:10,000 --> 00:00:11,000\nGoodbye\n"

    @Test
    fun `lines inside the film and beside it move both ways`() {
        for (film in listOf(talking(), talking(srt))) {
            opened(film)
            assertEquals(emptyList<String>(), at(4_500))
            soon("Hello", 5_500)
            on.session.moveSubtitles(2_000)
            assertEquals("2 s later", emptyList<String>(), at(5_500))
            soon("Hello", 7_500)
            on.session.moveSubtitles(-2_000)
            soon("Hello", 3_500)
            soon("Goodbye", 8_500)
            assertEquals(-2_000, on.graph.videos.choices.getValue(1).subtitleOffsetMs)
            on.end()
        }
    }

    @Test
    fun `later lines from before the place where the film starts are there too`() {
        for (film in listOf(talking(), talking(srt))) {
            opened(film, offset = 9_000, startMs = 14_500)
            on.until("the line came") { on.lines == listOf("Hello") }
            on.end()
        }
    }

    @Test
    fun `picks another language, remembers it, and turns them off`() {
        opened(talking())
        assertEquals(listOf("en", "it"), on.film.subtitles.map { it.language })
        on.session.pickSubtitle(on.film.subtitles[1])
        on.run(40)
        assertEquals("it", on.graph.settings.settings.value.subtitleLanguage)
        // A jump straight after it, while the film is still changing tracks.
        soon("Ciao", 5_500)
        on.session.pickSubtitle(null)
        assertEquals(emptyList<String>(), at(5_500))
        assertTrue(on.graph.videos.choices.getValue(1).subtitlesOff)
        on.graph.navigator.back()
        on.run(100)
        on.open(1)
        on.run(500)
        assertNull(on.film.subtitle)
    }

    @Test
    fun `switching the language in the middle of a line shows the new one at once`() {
        opened(talking())
        soon("Hello", 5_500)
        on.session.pickSubtitle(on.film.subtitles[1])
        on.until("the other language", 3_000) { on.lines == listOf("Ciao") }
    }

    @Test
    fun `a subtitle file with nothing in it is not offered`() {
        unit(films = listOf(talking("nothing here"))).begin()
        on.open(1)
        on.run(1_500)
        assertEquals(emptyList<Any>(), on.film.subtitles)
        assertNull(on.film.subtitle)
    }

    // ---- Chosen sound track

    @Test
    fun `the sound track chosen for a film comes back`() {
        unit().begin()
        on.open(1)
        val track = on.film.sounds.single()
        assertEquals("en", track.language)
        assertEquals(track, on.film.sound)
        on.session.pickSound(track)
        on.run(40)
        assertEquals(track.id, on.graph.videos.choices.getValue(1).audioTrack)
        assertNotNull(on.player!!.trackSelectionParameters.overrides[track.inside!!])
        assertTrue(on.player!!.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO))
    }

    @Test
    fun `the next film gets a player of its own and the old one is let go`() {
        unit(two).begin()
        on.open(1)
        val first = on.player!!
        on.session.playNext()
        on.until("the next film plays") { on.film.video?.id == 2L && on.film.visible }
        assertNotSame(first, on.player)
        assertTrue((first as ExoPlayer).isReleased)
        assertSame(on.made.last(), on.player)
        assertTrue(on.film.chapters.isEmpty)
    }

    // ---- After the process was killed

    private fun restored(f: (app.showtime.core.model.AppSettings) -> app.showtime.core.model.AppSettings, film: Video = one) {
        unit(films = listOf(film))
        on.graph.settings.loaded.value = false
        // The app is in front before the settings are read, and the player was the last page.
        on.session.start()
        on.graph.navigator.go(Destination.Player(1))
        on.session.toFront()
        on.run(500)
        assertEquals("Nothing opens with settings nobody has read", 0, on.made.size)
        settings(f)
        on.graph.settings.loaded.value = true
        on.until("it is there") { on.film.visible }
        on.run(500)
    }

    @Test
    fun `after the process was killed it stays paused, if that is the setting`() {
        restored({ it })
        assertFalse(on.player!!.isPlaying)
        assertFalse(on.film.playing)
    }

    @Test
    fun `or plays on, in the chosen language`() {
        restored({ it.copy(whenCarStarts = WhenCarStarts.START_PLAYING, audioLanguage = "it", subtitlesOn = SubtitlesOn.WHEN_I_ASK) }, talking())
        assertTrue(on.player!!.isPlaying)
        assertEquals(listOf("it"), on.player!!.trackSelectionParameters.preferredAudioLanguages)
        assertNull(on.film.subtitle)
    }

    @Test
    fun `a film the viewer opens plays, whatever happens when the car starts`() {
        unit().begin()
        on.open(1)
        assertTrue(on.player!!.isPlaying)
    }

    // ---- Lines fetched from before a place

    /** One line at the start and then nothing, as in a track for the foreign words only. */
    private fun sparse(lengthMs: Long) =
        RealPlayer.film(4, TestMedia.mkv(lengthMs, subtitles = mapOf("eng" to listOf(Spoken(500, 1_000, "Hello")))), lengthMs)

    @Test
    fun `a track with few lines does not make it read the whole film`() {
        val film = sparse(900_000)
        unit(films = listOf(film)).begin()
        on.open(4, 1_000)
        on.session.pause()
        on.run(3_000)
        on.session.seekTo(200_000)
        on.run(3_000)
        val size = File(android.net.Uri.parse(film.uri).path!!).length()
        // The player itself keeps less than a minute ahead, twice.
        assertTrue("${on.drive.bytes.get()} of $size", on.drive.bytes.get() < size / 3)
    }

    @Test
    fun `taking the drive out does not wait for lines that are being fetched`() {
        unit(films = listOf(sparse(600_000)))
        on.begin()
        on.open(4, 300_000)
        on.drive.readMs = 30
        on.session.moveSubtitles(9_000)
        on.session.seekTo(400_000)
        on.run(600)
        val before = System.nanoTime()
        on.session.releaseVolume(Samples.USB)
        val took = (System.nanoTime() - before) / 1_000_000
        assertEquals(0, on.files.count)
        assertTrue("$took ms", took < 500)
    }

    @Test
    fun `a file that will not close does not hold up the app`() {
        unit(films = listOf(long)).begin()
        openLong()
        on.drive.closeMs = 3_000
        val before = System.nanoTime()
        on.session.releaseVolume(Samples.USB)
        val took = (System.nanoTime() - before) / 1_000_000
        assertTrue("$took ms", took < 800)
        on.run(40)
        assertEquals("It leaves the film all the same", Destination.Home, on.page)
    }

    @Test
    fun `old lines are thrown away`() {
        val lines = (0L until 300_000 step 1_000).map { Spoken(it, 900, "$it") }
        unit(films = listOf(RealPlayer.film(4, TestMedia.mkv(300_000, subtitles = mapOf("eng" to lines)), 300_000))).begin()
        on.open(4)
        // The last line before the new place stays, as it may still be on screen. Here that must not be the one looked for.
        on.until("the lines ahead") { on.inside.at(15_500_000).isNotEmpty() }
        assertTrue(on.inside.at(5_500_000).isNotEmpty())
        on.session.seekTo(200_000)
        on.until("the line there") { on.lines == listOf("200000") }
        on.run(1_000)
        assertTrue(on.inside.at(5_500_000).isEmpty())
    }

    // ---- The end page, when things change under it

    private fun atTheEnd(vararg waiting: Video, f: (app.showtime.core.model.AppSettings) -> app.showtime.core.model.AppSettings = { it }) {
        unit(*waiting).begin()
        settings(f)
        toTheEnd()
        on.until("the end") { on.film.ending != null }
    }

    private fun pullOut(volume: String) {
        on.drive.out = volume == Samples.USB
        on.graph.videos.films.value = on.graph.videos.films.value.map { if (it.volumeId == volume) it.copy(available = false) else it }
        val waiting = on.graph.queue.entries
        waiting.value = waiting.value.map { e -> if (e.video.volumeId == volume) e.copy(video = e.video.copy(available = false)) else e }
    }

    @Test
    fun `the drive of the finished film may go, the next one plays from another`() {
        atTheEnd(three)
        pullOut(Samples.USB)
        on.run(3_000)
        assertTrue("${on.page}", on.page is Destination.Player)
        on.until("the next film plays") { on.film.video?.id == 3L }
    }

    @Test
    fun `the drive of the next film goes, and the one after it takes its place`() {
        atTheEnd(three, two) { it.copy(playOneAfterAnother = false) }
        pullOut(Samples.SD)
        on.run(200)
        assertEquals(2L, on.film.ending!!.next.id)
        assertNull("It still waits for a tap", on.film.ending!!.seconds)
        pullOut(Samples.USB)
        on.run(200)
        assertEquals("Nothing is left", Destination.QueueEnd(1), on.page)
    }

    @Test
    fun `repeat all does not promise a film that is out`() {
        atTheEnd { it.copy(repeat = RepeatMode.ALL) }
        assertEquals(1L, on.film.ending!!.next.id)
        pullOut(Samples.USB)
        on.run(1_200)
        assertEquals(Destination.QueueEnd(1), on.page)
    }

    @Test
    fun `coming back to the end page with Stay paused waits for a tap`() {
        atTheEnd(two)
        on.run(2_000)
        on.session.toBack()
        on.run(1_000)
        on.session.toFront()
        on.run(20_000)
        assertEquals(1L, on.film.video!!.id)
        assertNull(on.film.ending!!.seconds)
        on.session.playNext()
        on.until("the next film plays") { on.film.video?.id == 2L && on.film.visible }
    }

    @Test
    fun `going away and back twice at once does not make the seconds run`() {
        atTheEnd(two) { it.copy(whenCarStarts = WhenCarStarts.START_PLAYING) }
        on.run(100)
        repeat(3) {
            on.session.toBack()
            on.run(40)
            on.session.toFront()
            on.run(40)
        }
        val before = on.film.ending!!.seconds!!
        on.run(3_100)
        assertEquals(before - 3, on.film.ending!!.seconds)
    }

    // ---- Faults

    @Test
    fun `a fault from outside passes, a second one at once does not, a later one does again`() {
        unit().begin()
        on.open(1)
        on.fault = PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
        on.until("the fault") { on.fault == null }
        on.run(100)
        on.until("it plays again") { on.player?.isPlaying == true }
        on.run(11_000)
        on.fault = PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
        on.until("the fault") { on.fault == null }
        on.run(100)
        on.until("it plays again") { on.player?.isPlaying == true }
        on.run(1_000)
        on.fault = PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
        on.until("it gives up") { on.page is Destination.CantPlay }
    }

    /** A film that can only play from its start, with a fault at a certain place in it. */
    private fun cannotJump() {
        unit(films = listOf(RealPlayer.film(4, TestMedia.mkv(120_000, places = false), 120_000))).begin()
        on.open(4)
        assertFalse(on.film.canJump)
    }

    private fun failsAt(ms: Long) {
        on.until("it gets to $ms", ms + 5_000) { on.place >= ms && on.player!!.isPlaying }
        on.fault = PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
        on.until("the fault") { on.fault == null }
        on.run(100)
    }

    private fun startsOver() = on.until("it starts over") { on.player!!.isPlaying && on.place < 2_000 }

    @Test
    fun `a film that cannot jump does not start over for ever at a bad spot`() {
        cannotJump()
        failsAt(13_000)
        startsOver()
        // A little later than before.
        failsAt(14_500)
        on.until("it gives up", 2_000) { on.page is Destination.CantPlay }
        assertEquals(Destination.CantPlay(4, CantPlayReason.DAMAGED), on.page)
        on.run(2_000)
        assertEquals(1, on.made.size)
    }

    @Test
    fun `nor when it was paused on the way there`() {
        cannotJump()
        failsAt(6_000)
        startsOver()
        on.until("it has played") { on.place > 3_000 }
        on.session.pause()
        on.run(200)
        on.session.play()
        failsAt(6_000)
        on.until("it gives up", 2_000) { on.page is Destination.CantPlay }
    }

    @Test
    fun `well past the bad spot, such a film gets a second try again`() {
        cannotJump()
        failsAt(5_000)
        startsOver()
        failsAt(42_000)
        startsOver()
    }

    @Test
    fun `a fault before such a film has begun says nothing of the place it was asked for`() {
        unit(films = listOf(RealPlayer.film(4, TestMedia.mkv(120_000, places = false), 120_000).copy(positionMs = 50_000))).begin()
        on.fault = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        on.graph.navigator.go(Destination.Player(4))
        on.until("the fault") { on.player?.playerError != null }
        startsOver()
        failsAt(38_000)
        startsOver()
    }

    @Test
    fun `a film that fails twice before it has begun is given up`() {
        unit(films = listOf(RealPlayer.film(4, TestMedia.mkv(120_000, places = false), 120_000).copy(positionMs = 50_000))).begin()
        on.fault = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        on.graph.navigator.go(Destination.Player(4))
        on.until("the fault") { on.player?.playerError != null }
        on.fault = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        on.until("it gives up", 5_000) { on.page is Destination.CantPlay }
    }

    @Test
    fun `a film that repeats after the app was away gets its second try again`() {
        unit().begin()
        settings { it.copy(repeat = RepeatMode.ALL, whenCarStarts = WhenCarStarts.START_PLAYING) }
        on.open(1, LENGTH - 4_000)
        failsAt(LENGTH - 3_500)
        on.until("the end") { on.film.ending != null }
        on.session.toBack()
        on.session.toFront()
        on.until("it starts again") { on.film.ending == null && on.player?.isPlaying == true && on.place < 5_000 }
        failsAt(2_000)
        on.until("it goes on") { on.player?.isPlaying == true && on.place > 2_500 }
    }

    /** Long, so once is enough. */
    @Test
    @Config(sdk = [36])
    fun `a film that could jump by then, and starts over all the same, does not go round either`() {
        // It only says later where anything is, and the player has to read that far first.
        val data = FilmKinds.fragmented(120_000, listAtMs = 70_000, extra = TestMedia.box("udta", TestMedia.chpl(listOf(Mark(0, "Start")))))
        unit(films = listOf(RealPlayer.film(4, data, 120_000, "a.mp4"))).begin()
        on.open(4)
        on.until("it can jump", 90_000) { on.film.canJump }
        val spot = on.place + 12_000
        failsAt(spot)
        startsOver()
        failsAt(spot)
        on.until("it gives up", 2_000) { on.page is Destination.CantPlay }
    }

    @Test
    fun `a film that can jump gets another try after a pause`() {
        unit().begin()
        on.open(1)
        failsAt(3_000)
        on.until("it goes on") { on.player!!.isPlaying && on.place > 3_500 }
        on.session.pause()
        on.run(200)
        on.session.play()
        failsAt(4_000)
        on.until("it goes on") { on.player!!.isPlaying && on.place > 4_500 }
    }

    @Test
    fun `a decoder that is taken, for a reversing camera, gets a second try a little later`() {
        unit().begin()
        on.fault = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        on.graph.navigator.go(Destination.Player(1))
        on.until("the fault") { on.made.lastOrNull()?.playerError != null }
        on.run(500)
        assertNotNull("Not at once", on.player?.playerError)
        on.until("it plays") { on.player?.isPlaying == true }
        on.fault = PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        on.until("it gives up") { on.page is Destination.CantPlay }
        assertEquals(Destination.CantPlay(1, CantPlayReason.UNKNOWN_KIND), on.page)
    }

    @Test
    fun `time in which the app stood still does not count against a film that opens`() {
        unit()
        on.drive.stuck = true
        on.begin()
        on.graph.navigator.go(Destination.Player(1))
        on.until("it opens") { on.player != null }
        on.standsStill(40_000)
        on.run(2_000)
        assertEquals(Destination.Player(1), on.page)
        on.drive.stuck = false
        on.until("it plays after all") { on.player?.isPlaying == true }
    }

    @Test
    fun `a film that never opens is given up after half a minute`() {
        unit()
        on.drive.stuck = true
        on.begin()
        on.graph.navigator.go(Destination.Player(1))
        on.until("it opens") { on.player != null }
        on.run(28_000)
        assertEquals("a slow drive gets its time", Destination.Player(1), on.page)
        on.until("it is given up", 4_000) { on.page is Destination.CantPlay }
        on.drive.stuck = false
        on.graph.navigator.go(Destination.Player(1))
        on.until("asked for again, it plays") { on.player?.isPlaying == true }
        on.graph.navigator.back()
        assertEquals(Destination.Home, on.page)
    }

    @Test
    fun `a film Android no longer lets us read is not a crash`() {
        unit(films = listOf(talking()))
        on.graph.videos.choices[1] = TrackChoice(1, subtitleOffsetMs = 5_000)
        on.begin()
        on.open(1)
        on.drive.forbidden = true
        on.session.seekTo(30_000)
        on.run(1_500)
        on.graph.navigator.back()
        on.run(100)
        on.graph.navigator.go(Destination.Player(1))
        on.until("it gives up") { on.page is Destination.CantPlay }
        assertNull(runBlocking { on.files.head(one.uri, 10) })
        on.drive.forbidden = false
        assertEquals(0, on.files.count)
    }

    // ---- A film that does not say how long it is

    @Test
    fun `without a length there is no jump back to the start`() {
        // Long, as Media3 works the length out by itself once it has read a film to its end, and it reads less than a minute ahead.
        val film = RealPlayer.film(4, FilmKinds.ts(300_000, clock = false), 0, "a.ts").copy(durationMs = 0)
        unit(films = listOf(film)).begin()
        on.open(4)
        on.until("it has played") { on.place > 3_000 }
        assertEquals(C.TIME_UNSET, on.player!!.duration)
        assertEquals(0, on.film.durationMs)
        staysThere()
    }

    @Test
    fun `nor with a length that is found out while it plays, or before`() {
        for (before in listOf(true, false)) {
            val film = RealPlayer.film(4, FilmKinds.ts(LENGTH, clock = false), 0, "a.ts").copy(durationMs = if (before) LENGTH else 0)
            unit(films = listOf(film)).begin()
            on.open(4)
            on.until("it was read to its end") { on.player!!.duration != C.TIME_UNSET && on.place > 3_000 }
            staysThere()
            assertFalse(on.film.hasSeekBar)
            on.session.seekTo(0)
            on.until("it starts again when asked to") { on.place < 1_000 && on.player!!.isPlaying }
            on.until("its length is seen") { on.film.durationMs == on.player!!.duration }
            assertFalse(on.film.hasSeekBar)
            on.end()
        }
    }

    @Test
    fun `a recording that was cut off says how long it is, and still cannot jump`() {
        val marks = TestMedia.chapters(listOf(Mark(0, "Start"), Mark(20_000, "Middle")))
        unit(films = listOf(RealPlayer.film(4, TestMedia.mkv(LENGTH, marks, places = false), LENGTH))).begin()
        on.open(4)
        on.until("it has played") { on.place > 3_000 }
        assertEquals(LENGTH, on.film.durationMs)
        staysThere()
        assertTrue("A tap on one would start the film again", on.film.chapters.isEmpty)
        assertFalse(on.film.hasSeekBar)
    }

    @Test
    fun `a film that only says later where anything is can jump from then on`() {
        // The player reads less than a minute ahead, so it cannot know before it plays.
        val data = FilmKinds.fragmented(120_000, listAtMs = 70_000, extra = TestMedia.box("udta", TestMedia.chpl(listOf(Mark(0, "Start"), Mark(90_000, "End")))))
        unit(films = listOf(RealPlayer.film(4, data, 120_000, "a.mp4"))).begin()
        on.open(4)
        on.until("it has played") { on.place > 3_000 }
        assertFalse(on.film.canJump)
        assertTrue(on.film.chapters.isEmpty)
        on.until("it can jump") { on.film.canJump }
        assertEquals(2, on.film.chapters.list.size)
        assertTrue(on.film.hasSeekBar)
        on.session.seekTo(90_000)
        on.until("it plays there") {
            assertTrue("${on.place}", on.place >= 90_000)
            on.place > 90_500
        }
    }

    private fun staysThere() {
        assertFalse("Media3 can only start this one again", on.film.canJump)
        on.session.seekTo(20_000)
        on.run(400)
        assertTrue("${on.place}", on.place > 3_000)
        assertTrue("saved ${on.stored(4).positionMs}", on.stored(4).positionMs < 20_000)
    }

    @Test
    fun `back from the library it carries on, also if it was opened at a certain place`() {
        unit().begin()
        on.open(1, 0)
        on.session.seekTo(20_000)
        on.run(200)
        repeat(2) {
            on.graph.navigator.go(Destination.Library())
            on.run(200)
            assertNull(on.player)
            on.graph.navigator.back()
            on.until("it is back") { on.film.visible && on.player!!.isPlaying }
            near(20_000, on.place, by = 2_000)
        }
        tapInUpNext(1)
        playsFromTheStart()
    }

    // ---- A tap in Up next on the film that is already there

    /** What Up next does: the film leaves the list and starts from the beginning. */
    private fun tapInUpNext(id: Long) {
        on.graph.queue.entries.value.find { it.video.id == id }?.let { runBlocking { on.graph.queue.remove(it.entryId) } }
        on.graph.navigator.replace(Destination.Player(id, 0))
    }

    private fun playsFromTheStart() {
        on.until("it starts again") { on.film.ending == null && on.player?.isPlaying == true && on.place < 2_000 }
        on.run(200)
        assertEquals(Destination.Player(1, 0), on.page)
        assertTrue("saved ${on.stored(1).positionMs}", on.stored(1).positionMs < 2_500)
        assertEquals(1L, on.film.video?.id)
    }

    @Test
    fun `the same film tapped in Up next starts again, every time`() {
        unit(one, one, one).begin()
        on.open(1, 10_000)
        repeat(3) {
            tapInUpNext(1)
            playsFromTheStart()
            on.session.seekTo(20_000)
            on.run(100)
            near(20_000, on.stored(1).positionMs)
        }
        assertEquals(0, on.graph.queue.entries.value.size)
        assertEquals("Home and the film", 2, on.graph.navigator.stack.value.size)
    }

    @Test
    fun `also when it is paused`() {
        unit(one, one).begin()
        on.open(1, 0)
        on.session.seekTo(20_000)
        on.session.pause()
        on.run(100)
        tapInUpNext(1)
        playsFromTheStart()
        on.graph.navigator.back()
        on.run(100)
        assertTrue("saved ${on.stored(1).positionMs}", on.stored(1).positionMs < 2_500)
    }

    @Test
    fun `also on the end page, and when nothing else waits`() {
        unit(one).begin()
        on.open(1, 0)
        on.session.seekTo(LENGTH - 500)
        on.until("it is over") { on.film.ending != null }
        tapInUpNext(1)
        playsFromTheStart()
        on.run(12_000)
        assertEquals("No countdown from before", Destination.Player(1, 0), on.page)
        assertTrue(on.player!!.isPlaying)
    }

    @Test
    fun `the end page does not take away what was tapped when the list tells of it late`() {
        unit(one).begin()
        on.open(1, 0)
        on.session.seekTo(LENGTH - 500)
        on.until("it is over") { on.film.ending != null }
        val entry = on.graph.queue.entries.value.single()
        // The page has changed and the session has not been told yet.
        on.graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            on.graph.navigator.replace(Destination.Player(1, 0))
            on.graph.queue.remove(entry.entryId)
        }
        playsFromTheStart()
    }

    @Test
    fun `also in the moment in which it ends`() {
        unit(two).begin()
        on.open(1, 0)
        on.session.seekTo(LENGTH - 500)
        var tapped = false
        on.player!!.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state != ExoPlayer.STATE_ENDED || tapped) return
                tapped = true
                on.graph.navigator.replace(Destination.Player(1, 0))
            }
        })
        on.until("it ended") { tapped }
        playsFromTheStart()
        on.run(1_000)
        assertNull(on.film.ending)
    }
}
