package app.showtime.player.vlc

import android.content.Context
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.interfaces.IVLCVout

/** The real VLC. Every name from `org.videolan` that the app knows is in this file. */
object BuiltInVlc : VlcSource {
    override val there = true
    private var tried = false
    private var library: VlcLibrary? = null

    /** VLC is meant to be made once, and stays as long as the app. */
    @Synchronized
    override fun load(context: Context): VlcLibrary? {
        if (!tried) {
            tried = true
            library = try {
                loadNative()
                RealLibrary(context.applicationContext)
            } catch (e: LinkageError) {
                cannot(e)
            } catch (e: RuntimeException) {
                cannot(e)
            }
        }
        return library
    }

    /** LibVLC loads these by itself as well, but ends the whole app when that fails. So here first, where it can be caught. */
    private fun loadNative() {
        try {
            System.loadLibrary("c++_shared")
        } catch (_: UnsatisfiedLinkError) {
            // Some builds of VLC have it inside. If not, the next one fails.
        }
        System.loadLibrary("vlc")
        System.loadLibrary("vlcjni")
    }

    private fun cannot(why: Throwable): VlcLibrary? {
        Log.w("Showtime", "VLC cannot start on this unit", why)
        return null
    }
}

private class RealLibrary(context: Context) : VlcLibrary {
    // VLC takes this number only when it starts, so all its films share one session.
    override val audioSession = context.getSystemService(AudioManager::class.java).generateAudioSessionId().coerceAtLeast(0)

    private val vlc = LibVLC(
        context,
        arrayListOf(
            "--aout=android_audiotrack",
            "--audiotrack-session-id=$audioSession",
            "--audio-time-stretch",
            // The film's name over the picture, and subtitle files next to it: the app does both itself.
            "--no-video-title-show",
            "--no-sub-autodetect-file",
            // The app writes every word itself. VLC would read all the fonts of the unit before the first picture it ever
            // shows: that took longer than the app waits for a picture, and the film was given up.
            "--text-renderer=none",
        ),
    )

    override fun open(file: ParcelFileDescriptor, start: VlcStart): VlcFilm {
        val media = Media(vlc, file.fileDescriptor)
        try {
            media.setHWDecoderEnabled(!start.software, false)
            if (start.atMs > 0) media.addOption(":start-time=${start.atMs / 1_000}.${(start.atMs % 1_000).toString().padStart(3, '0')}")
            if (start.paused) media.addOption(":start-paused")
            if (start.language != null) media.addOption(":audio-language=${start.language}")
            // VLC would draw them into the picture, where the app's size, place and timing have no say.
            media.addOption(":no-spu")
            return RealFilm(MediaPlayer(vlc), media)
        } catch (e: RuntimeException) {
            media.release()
            throw e
        }
    }
}

private class RealFilm(private val player: MediaPlayer, private val media: Media) : VlcFilm {
    private val window: IVLCVout get() = player.vlcVout
    private var listener: ((VlcEvent) -> Unit)? = null

    init {
        try {
            player.media = media
        } catch (e: RuntimeException) {
            player.release()
            throw e
        }
    }

    // VLC hands its events to the main thread, and drops those still waiting when the listener goes.
    override fun listen(to: ((VlcEvent) -> Unit)?) {
        listener = to
        player.setEventListener(if (to == null) null else MediaPlayer.EventListener { e -> eventOf(e)?.let(to) })
    }

    override fun show(surface: Surface, width: Int, height: Int) {
        if (!surface.isValid) return
        window.detachViews()
        window.setVideoSurface(surface, null)
        resize(width, height)
        window.attachViews(
            IVLCVout.OnNewVideoLayoutListener { _, w, h, seenW, seenH, across, up ->
                val width2 = if (seenW > 0) seenW else w
                val height2 = if (seenH > 0) seenH else h
                // All zero when the picture goes away.
                if (width2 > 0 && height2 > 0) listener?.invoke(VlcEvent.Size(width2, height2, shape(across, up)))
            },
        )
    }

    override fun resize(width: Int, height: Int) {
        if (width > 0 && height > 0) window.setWindowSize(width, height)
    }

    override fun hide() = window.detachViews()
    override fun play() = player.play()
    override fun pause() = player.pause()

    override fun seekTo(ms: Long) {
        player.time = ms
    }

    override fun speed(rate: Float) {
        player.rate = rate
    }

    override fun volume(level: Float) {
        player.volume = (level * 100).toInt().coerceIn(0, 100)
    }

    override fun pickSound(id: Int) {
        player.setAudioTrack(id)
    }

    /** The player has the newest list. Languages and sizes are in the other one, which Media reads only once. */
    override fun inside(): VlcInside {
        val known = (0 until media.trackCount).mapNotNull { media.getTrack(it) }
        val seen = player.videoTracks.orEmpty().filter { it.id >= 0 }
        val picture = known.filterIsInstance<IMedia.VideoTrack>().let { all -> all.find { v -> seen.any { it.id == v.id } } ?: all.firstOrNull() }
        return VlcInside(
            picture = when {
                picture != null -> {
                    val onItsSide = picture.orientation >= IMedia.VideoTrack.Orientation.LeftTop
                    val pixels = shape(picture.sarNum, picture.sarDen)
                    if (onItsSide) VlcPicture(picture.height, picture.width, 1 / pixels) else VlcPicture(picture.width, picture.height, pixels)
                }
                seen.isNotEmpty() -> VlcPicture(0, 0, 1f)
                else -> null
            },
            sounds = player.audioTracks.orEmpty().filter { it.id >= 0 }.map { t ->
                val more = known.find { it.type == IMedia.Track.Type.Audio && it.id == t.id }
                if (more == null) VlcSound(t.id, null, t.name) else VlcSound(t.id, more.language, more.description)
            },
            heard = player.audioTrack.takeIf { it >= 0 },
            // -1 asks for the title that plays. Most films have only one.
            chapters = player.getChapters(-1).orEmpty().filterNotNull().map { VlcChapter(it.timeOffset, it.name) },
        )
    }

    override fun close() {
        // Stop first: it waits for VLC's own threads, and after it nothing can come from them while the rest goes.
        player.stop()
        player.release()
        media.release()
    }

    private fun eventOf(e: MediaPlayer.Event): VlcEvent? = when (e.type) {
        MediaPlayer.Event.Playing -> VlcEvent.Playing
        MediaPlayer.Event.Paused -> VlcEvent.Paused
        MediaPlayer.Event.Buffering -> VlcEvent.Buffering(e.buffering)
        MediaPlayer.Event.TimeChanged -> VlcEvent.Time(e.timeChanged)
        MediaPlayer.Event.LengthChanged -> VlcEvent.Length(e.lengthChanged)
        MediaPlayer.Event.SeekableChanged -> VlcEvent.Seekable(e.seekable)
        MediaPlayer.Event.Vout -> VlcEvent.Pictures(e.voutCount)
        MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected -> VlcEvent.TracksChanged
        MediaPlayer.Event.EndReached -> VlcEvent.Ended
        MediaPlayer.Event.EncounteredError -> VlcEvent.Failed
        else -> null
    }

    private fun shape(across: Int, up: Int) = if (across > 0 && up > 0) across.toFloat() / up else 1f
}
