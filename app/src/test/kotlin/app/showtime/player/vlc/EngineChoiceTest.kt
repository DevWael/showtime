@file:OptIn(UnstableApi::class)

package app.showtime.player.vlc

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.CantPlayReason.DAMAGED
import app.showtime.core.nav.CantPlayReason.GONE
import app.showtime.core.nav.CantPlayReason.TOO_LARGE
import app.showtime.core.nav.CantPlayReason.UNKNOWN_KIND
import app.showtime.player.vlc.Verdict.CantPlay
import app.showtime.player.vlc.Verdict.OtherEngine
import app.showtime.testing.Samples
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class EngineChoiceTest {
    private val film = Samples.lake.copy(fileName = "Lake.mkv", width = 1920, height = 1080)

    private fun error(code: Int) = PlaybackException("", null, code)
    private fun inPicture(code: Int, format: Format) =
        ExoPlaybackException.createForRenderer(RuntimeException(), "video", 0, format, C.FORMAT_HANDLED, null, false, code)

    private fun turn(first: Engine = Engine.MEDIA3, vlc: Boolean = true) = EngineTurn(first, vlc)

    // ---- The first one

    @Test
    fun `kinds Media3 has no reader for begin in VLC`() {
        for (name in listOf("a.wmv", "a.ASF", "a.rm", "a.rmvb", "a.ogv", "a.ogm", "a.m2v")) {
            assertEquals(name, Engine.VLC, firstEngine(name, widePackets = false, vlcThere = true))
        }
        for (name in listOf("a.mkv", "a.mp4", "a.avi", "a.mpg", "a.ts", "wmv", "a.wmv.mp4", "")) {
            assertEquals(name, Engine.MEDIA3, firstEngine(name, widePackets = true, vlcThere = true))
        }
    }

    @Test
    fun `camera files begin in VLC only with wide packets`() {
        for (name in listOf("a.m2ts", "a.MTS", "a.m2t")) {
            assertTrue(needsPacketLook(name))
            assertEquals(Engine.VLC, firstEngine(name, widePackets = true, vlcThere = true))
            assertEquals(Engine.MEDIA3, firstEngine(name, widePackets = false, vlcThere = true))
        }
        assertFalse(needsPacketLook("a.ts"))
        assertFalse(needsPacketLook("a.wmv"))
    }

    @Test
    fun `without VLC everything is as before`() {
        assertEquals(Engine.MEDIA3, firstEngine("a.wmv", widePackets = false, vlcThere = false))
        assertEquals(Engine.MEDIA3, firstEngine("a.m2ts", widePackets = true, vlcThere = false))
        for (reason in CantPlayReason.entries) {
            val turn = turn(vlc = false)
            assertEquals(CantPlay(reason), turn.after(error(PlaybackException.ERROR_CODE_DECODING_FAILED), reason, film))
            assertEquals(Engine.MEDIA3, turn.engine)
        }
        assertNull(turn(vlc = false).after(tracks(sound("dts", "en", false), sound("aac", "fr", true)), null, film))
    }

    private fun packets(size: Int, first: Int, count: Int = 12) = ByteArray(first + size * count) { i -> if (i >= first && (i - first) % size == 0) 0x47 else (i % 64).toByte() }

    @Test
    fun `wide packets are told from plain ones by their sync bytes`() {
        assertTrue(hasWidePackets(packets(192, 4)))
        assertTrue(hasWidePackets(packets(192, 4).copyOf(PACKET_LOOK_BYTES)))
        assertFalse(hasWidePackets(packets(188, 0)))
        assertFalse(hasWidePackets(packets(188, 0).copyOf(PACKET_LOOK_BYTES)))
        assertFalse(hasWidePackets(ByteArray(0)))
        assertFalse(hasWidePackets(ByteArray(5_000)))
        assertFalse("too short to tell", hasWidePackets(packets(192, 4, count = 3)))
        // Nothing but 0x47 fits both. Media3 gets it, as it does when in doubt.
        assertFalse(hasWidePackets(ByteArray(5_000) { 0x47 }))
    }

    // ---- From one to the other

    @Test
    fun `what Media3 cannot play goes to VLC once`() {
        for (reason in listOf(UNKNOWN_KIND, DAMAGED, TOO_LARGE)) {
            val turn = turn()
            assertEquals(OtherEngine, turn.after(error(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED), reason, film))
            assertEquals(Engine.VLC, turn.engine)
            assertTrue(turn.after(error(PlaybackException.ERROR_CODE_DECODING_FAILED), DAMAGED, film) is CantPlay)
            assertEquals("no way back", Engine.VLC, turn.engine)
        }
    }

    @Test
    fun `a drive that does not give the file is no reason to change`() {
        for (code in listOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
        )) {
            val turn = turn()
            assertEquals(CantPlay(DAMAGED), turn.after(error(code), DAMAGED, film))
            assertEquals(Engine.MEDIA3, turn.engine)
        }
        assertEquals(CantPlay(GONE), turn().after(error(PlaybackException.ERROR_CODE_UNSPECIFIED), GONE, film))
    }

    @Test
    fun `a film far too large for any unit does not go to VLC`() {
        val huge = film.copy(width = 7680, height = 4320)
        assertEquals(CantPlay(TOO_LARGE), turn().after(error(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED), TOO_LARGE, huge))
        // Damaged is something else, and VLC forgives more.
        assertEquals(OtherEngine, turn().after(error(PlaybackException.ERROR_CODE_DECODING_FAILED), DAMAGED, huge))
    }

    @Test
    fun `VLC leaves the unit's decoder alone only when that failed on the picture`() {
        val picture = Format.Builder().setSampleMimeType("video/avc").setWidth(1920).setHeight(1080).build()
        val sound = Format.Builder().setSampleMimeType("audio/ac3").build()
        val a = turn()
        a.after(inPicture(PlaybackException.ERROR_CODE_DECODING_FAILED, picture), DAMAGED, film)
        assertTrue(a.software)
        val b = turn()
        b.after(inPicture(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, sound), UNKNOWN_KIND, film)
        assertFalse(b.software)
        val c = turn()
        c.after(error(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED), DAMAGED, film)
        assertFalse(c.software)
    }

    @Test
    fun `when VLC cannot start, the film is Media3's, and what Media3 said stands`() {
        val late = turn()
        late.after(error(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED), TOO_LARGE, film)
        assertEquals(CantPlay(TOO_LARGE), late.after(error(VlcPlayer.CANNOT_START), DAMAGED, film))

        val first = turn(Engine.VLC)
        assertEquals(OtherEngine, first.after(error(VlcPlayer.CANNOT_START), DAMAGED, film))
        assertEquals(Engine.MEDIA3, first.engine)
        assertEquals(CantPlay(UNKNOWN_KIND), first.after(error(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED), UNKNOWN_KIND, film))
        assertNull("and not back for a sound track", first.after(tracks(sound("dts", "en", false), sound("aac", "fr", true)), null, film))
    }

    // ---- What it says in the end

    private fun afterBoth(media3: CantPlayReason, vlc: Int, of: app.showtime.core.model.Video = film): CantPlayReason {
        val turn = turn()
        assertEquals(OtherEngine, turn.after(error(PlaybackException.ERROR_CODE_DECODING_FAILED), media3, of))
        return (turn.after(error(vlc), DAMAGED, of) as CantPlay).reason
    }

    @Test
    fun `the reason is the one that explains both failures`() {
        assertEquals(UNKNOWN_KIND, afterBoth(UNKNOWN_KIND, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertEquals(DAMAGED, afterBoth(DAMAGED, PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(DAMAGED, afterBoth(UNKNOWN_KIND, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertEquals(UNKNOWN_KIND, afterBoth(UNKNOWN_KIND, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, film.copy(fileName = "notes.xyz")))
        assertEquals(TOO_LARGE, afterBoth(TOO_LARGE, PlaybackException.ERROR_CODE_DECODING_FAILED, film.copy(width = 3840, height = 2160)))
        // Ten-bit colour in an ordinary size: the size is not what is wrong.
        assertEquals(UNKNOWN_KIND, afterBoth(TOO_LARGE, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
    }

    @Test
    fun `a broken wmv is damaged, not unknown`() {
        val turn = turn(Engine.VLC)
        val verdict = turn.after(error(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED), UNKNOWN_KIND, film.copy(fileName = "Old.wmv"))
        assertEquals(CantPlay(DAMAGED), verdict)
        assertEquals("Media3 cannot read it either, so it is not asked", Engine.VLC, turn.engine)
    }

    // ---- Tracks Media3 would leave out

    private fun sound(id: String, language: String?, plays: Boolean, label: String? = null, flags: Int = 0) =
        one(Format.Builder().setId(id).setSampleMimeType("audio/$id").setLanguage(language).setLabel(label).setSelectionFlags(flags).build(), plays)
    private fun picture(plays: Boolean) = one(Format.Builder().setId("p").setSampleMimeType("video/x").build(), plays)
    private fun one(format: Format, plays: Boolean) =
        Tracks.Group(TrackGroup(format), false, intArrayOf(if (plays) C.FORMAT_HANDLED else C.FORMAT_UNSUPPORTED_SUBTYPE), booleanArrayOf(plays))
    private fun tracks(vararg groups: Tracks.Group) = Tracks(groups.toList())

    @Test
    fun `no decoder for the only sound or the picture means VLC`() {
        assertEquals(OtherEngine, turn().after(tracks(picture(true), sound("dts", "en", false)), null, film))
        assertEquals(OtherEngine, turn().after(tracks(picture(false), sound("aac", "en", true)), null, film))
        assertNull(turn().after(tracks(picture(true), sound("aac", "en", true)), null, film))
        assertNull(turn().after(tracks(picture(true)), null, film))
        assertNull(turn().after(Tracks.EMPTY, null, film))
        assertEquals(CantPlay(DAMAGED), turn(Engine.VLC).after(tracks(one(Format.Builder().setSampleMimeType("text/x").build(), true)), null, film))
    }

    @Test
    fun `the main sound counts, not just any`() {
        assertTrue("only a commentary is left", leavesSoundOut(tracks(sound("dts", "en", false), sound("aac", "en", true, "Director’s commentary")), null))
        assertTrue("another language", leavesSoundOut(tracks(sound("dts", "en", false), sound("aac", "fr", true)), null))
        assertFalse("the same again in AAC", leavesSoundOut(tracks(sound("dts", "en", false), sound("aac", "en", true)), null))
        assertFalse("the main one is not the first", leavesSoundOut(tracks(sound("dts", "fr", false), sound("aac", "en", true, flags = C.SELECTION_FLAG_DEFAULT)), null))
        assertFalse(leavesSoundOut(tracks(picture(true)), null))
    }

    @Test
    fun `the track picked last time decides`() {
        val both = tracks(sound("aac", "en", true), sound("dts", "fr", false))
        assertFalse(leavesSoundOut(both, null))
        assertTrue(leavesSoundOut(both, "in:dts"))
        assertFalse(leavesSoundOut(tracks(sound("dts", "en", false), sound("aac", "fr", true)), "in:aac"))
        assertFalse("a track that is no longer there", leavesSoundOut(both, "in:9"))
    }
}
