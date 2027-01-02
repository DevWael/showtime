package app.showtime.player

import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.player.film.isForeign
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val LENGTH = 40_000L

/** Which kinds of file play, and what is said about the others. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class FilmKindTest {
    private var on: RealPlayer? = null

    @After
    fun end() {
        on?.end()
    }

    /** Opens, finds the tracks, plays, and jumps on and back. Without [jumps] it plays on where it is, and never starts again. */
    private fun plays(name: String, data: ByteArray, sound: Boolean, jumps: Boolean = true) {
        val unit = RealPlayer(listOf(RealPlayer.film(1, data, LENGTH, name))).begin().also { on = it }
        unit.open(1)
        val kinds = unit.player!!.currentTracks.groups.map { it.type }.toSet()
        assertEquals(name, if (sound) setOf(1, 2) else setOf(2), kinds)
        assertTrue("$name is ${unit.film.durationMs} long", unit.film.durationMs in LENGTH - 700..LENGTH + 700)
        unit.until("$name plays") { unit.place > 1_000 }
        assertEquals("$name can jump", jumps, unit.film.canJump)
        if (!jumps) {
            unit.session.seekTo(25_000)
            unit.run(400)
            assertTrue("$name starts again", unit.place in 1_000L..5_000L)
        } else for (ms in listOf(25_000L, 5_000, 33_000)) {
            unit.session.seekTo(ms)
            unit.until("$name plays from $ms") {
                // It would get there too by playing on from the start.
                assertTrue("$name went to ${unit.place} and not to $ms", unit.place >= ms)
                unit.player!!.isPlaying && unit.place in ms + 500..ms + 3_000
            }
        }
        unit.until("$name ends") { unit.page == Destination.QueueEnd(1) }
        unit.end()
        on = null
    }

    private fun refused(name: String, data: ByteArray, mostMs: Long = 20_000): CantPlayReason {
        val unit = RealPlayer(listOf(RealPlayer.film(1, data, LENGTH, name))).begin().also { on = it }
        unit.graph.navigator.go(Destination.Player(1))
        unit.until("$name is given up", mostMs) { unit.page is Destination.CantPlay }
        unit.until("$name is closed") { unit.files.count == 0 }
        val reason = (unit.page as Destination.CantPlay).reason
        unit.end()
        on = null
        return reason
    }

    private fun unknown(name: String, data: ByteArray, mostMs: Long = 20_000) = assertEquals(name, CantPlayReason.UNKNOWN_KIND, refused(name, data, mostMs))

    // ---- Real files of each kind

    @Test
    fun `mp4 and its relatives`() {
        for ((name, brand) in listOf(
            "a.mp4" to "isom", "a.m4v" to "M4V ", "a.mov" to "qt  ", "a.qt" to "qt  ", "a.3gp" to "3gp5", "a.3g2" to "3g2a", "a.f4v" to "f4v ",
        )) plays(name, FilmKinds.mp4(LENGTH, brand), sound = false)
    }

    @Test
    fun `a mov from before films said what they are`() = plays("old.mov", FilmKinds.mp4(LENGTH, null), sound = false)

    @Test
    fun `mkv and its relatives`() {
        for (name in listOf("a.mkv", "a.mk3d", "a.webm")) plays(name, TestMedia.mkv(LENGTH), sound = true)
    }

    @Test
    fun `avi and divx`() {
        for (name in listOf("a.avi", "a.divx")) plays(name, FilmKinds.avi(LENGTH), sound = true)
    }

    @Test
    fun `ts and its relatives with ordinary packets`() {
        for (name in listOf("a.ts", "a.m2t", "a.m2ts", "a.mts", "a.tp", "a.trp", "a.tod")) plays(name, FilmKinds.ts(LENGTH), sound = true)
    }

    @Test
    fun `mpg and its relatives`() {
        for (name in listOf("a.mpg", "a.mpeg", "a.mpe", "a.m2p", "a.vob", "a.mod")) plays(name, FilmKinds.ps(LENGTH), sound = true)
    }

    @Test
    fun flv() = plays("a.flv", FilmKinds.flv(LENGTH), sound = false, jumps = false) // Nothing in it says where anything is.

    @Test
    fun `the ending does not matter`() {
        for (name in listOf("a", "a.txt", "a.mp3", "a.ogg", "a.jpg", "a.wmv")) {
            plays(name, TestMedia.mkv(LENGTH), sound = true)
            plays(name, FilmKinds.ps(LENGTH), sound = true)
        }
    }

    // ---- Kinds nothing here reads

    @Test
    fun `kinds from elsewhere are not called damaged`() {
        for (name in listOf("a.wmv", "a.asf")) unknown(name, FilmKinds.asf())
        for (name in listOf("a.rm", "a.rmvb")) unknown(name, FilmKinds.rm())
        unknown("a.ogv", FilmKinds.ogv())
        unknown("a.ogm", FilmKinds.ogm())
        unknown("a.m2v", FilmKinds.m2v(LENGTH))
        unknown("a.mpg", FilmKinds.mpeg1())
        unknown("camera.mts", FilmKinds.ts(LENGTH, time = true))
        unknown("disc.m2ts", FilmKinds.ts(LENGTH, time = true))
        unknown("The content counts: a.mkv", FilmKinds.asf())
    }

    @Test
    fun `the sound alone is not a film`() {
        unknown("a.ogv", FilmKinds.ogv(soundFirst = true))
        unknown("a.m2v", FilmKinds.m2vLikeMusic())
        // VC-1, as on some discs. The reader leaves it out without a word.
        unknown("a.m2ts", FilmKinds.ts(LENGTH, video = 0xEA))
        unknown("a.avi", FilmKinds.avi(LENGTH, codec = "WMV3"))
    }

    @Test
    fun `old flv, and a file with nothing in it that plays`() {
        unknown("a.flv", FilmKinds.flv(LENGTH, codec = 4))
        unknown("a.ts", FilmKinds.ts(LENGTH, video = 0xEA, sound = 0x83))
        unknown("a.mp4", FilmKinds.mp4(LENGTH, "zzzz"))
    }

    @Test
    fun `broken files of our own kinds are damaged`() {
        for (name in listOf("a.mp4", "a.mts", "a.vob", "a.avi")) assertEquals(name, CantPlayReason.DAMAGED, refused(name, ByteArray(100_000)))
        assertEquals(CantPlayReason.DAMAGED, refused("a.mp4", FilmKinds.mp4(LENGTH, "isom").copyOf(600)))
        assertEquals(CantPlayReason.DAMAGED, refused("empty.mkv", ByteArray(0)))
    }

    @Test
    fun `a file that breaks off after its first word is damaged, and no crash`() {
        for (size in 0..11) assertFalse("$size bytes", isForeign("RIFF\u0000\u0001\u0000\u0000WAVE".toByteArray().copyOf(size)))
        assertTrue(isForeign("RIFF\u0000\u0001\u0000\u0000WAVE".toByteArray()))
        assertFalse(isForeign("RIFF\u0000\u0001\u0000\u0000AVI ".toByteArray()))
        for (size in listOf(4, 6, 7, 8, 11)) {
            assertEquals("$size bytes", CantPlayReason.DAMAGED, refused("a.avi", "RIFF\u0000\u0001\u0000\u0000AVI ".toByteArray().copyOf(size)))
        }
    }

    @Test
    fun `a track that is promised and never comes`() = unknown("a.ts", FilmKinds.ts(LENGTH, silentTrack = true))

    @Test
    fun `opening does not take for ever`() {
        val unit = RealPlayer(listOf(RealPlayer.film(1, FilmKinds.ts(LENGTH), LENGTH, "a.ts"))).begin().also { on = it }
        unit.drive.stuck = true
        unit.graph.navigator.go(Destination.Player(1))
        unit.run(25_000)
        assertEquals("A slow drive gets its time", Destination.Player(1), unit.page)
        unit.run(6_000)
        assertEquals(Destination.CantPlay(1, CantPlayReason.UNKNOWN_KIND), unit.page)
        unit.until("it is closed") { unit.files.count == 0 }
    }
}
