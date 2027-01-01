package app.showtime.player.vlc

import android.content.Context
import android.os.ParcelFileDescriptor
import android.view.Surface

/** Where VLC comes from. Some builds have none: see docs/DEVELOPING.md. */
interface VlcSource {
    /** Whether this build has VLC at all. Asking loads nothing. */
    val there: Boolean

    /** Loads VLC the first time. Null when it cannot run on this unit. Slow, so never on the main thread. */
    fun load(context: Context): VlcLibrary?
}

/** What the app uses of libVLC. Only the real one knows VLC's own classes, and tests put in one that pretends. */
interface VlcLibrary {
    /** The Android audio session VLC plays on, or 0 when it is not known. Sound effects need it. */
    val audioSession: Int

    /** Gets a film ready; [VlcFilm.play] starts it. The caller closes [file], but only after [VlcFilm.close]. */
    fun open(file: ParcelFileDescriptor, start: VlcStart): VlcFilm
}

data class VlcStart(
    val atMs: Long = 0,
    val paused: Boolean = false,
    /** The language to hear, such as "en". Null leaves it to the film. */
    val language: String? = null,
    /** Leave the unit's own decoders alone. */
    val software: Boolean = false,
)

/**
 * One film, played once. To play it again, open it again.
 *
 * [listen], [show], [resize] and [hide] belong to the main thread and return at once. Everything else can wait for the
 * drive, and is called from one other thread, in order.
 */
interface VlcFilm {
    /** What happens is told on the main thread. Null: nothing more, not even what was already on its way. */
    fun listen(to: ((VlcEvent) -> Unit)?)
    fun show(surface: Surface, width: Int, height: Int)
    fun resize(width: Int, height: Int)
    fun hide()

    fun play()

    /** Only once it plays: VLC would stop a film that is still opening. */
    fun pause()
    fun seekTo(ms: Long)

    /** The pitch of voices stays as it is. */
    fun speed(rate: Float)

    /** 0 to 1. */
    fun volume(level: Float)
    fun pickSound(id: Int)
    fun inside(): VlcInside

    /** Stops and lets go of everything. Waits until VLC has closed the file. */
    fun close()
}

sealed interface VlcEvent {
    data object Playing : VlcEvent
    data object Paused : VlcEvent

    /** 0 to 100. Starts again at 0 with every jump. */
    data class Buffering(val percent: Float) : VlcEvent
    data class Time(val ms: Long) : VlcEvent
    data class Length(val ms: Long) : VlcEvent
    data class Seekable(val can: Boolean) : VlcEvent

    /** How many pictures VLC draws on. 0 means nothing can be seen. */
    data class Pictures(val count: Int) : VlcEvent

    /** [pixelShape] is the width of one pixel over its height. */
    data class Size(val width: Int, val height: Int, val pixelShape: Float) : VlcEvent
    data object TracksChanged : VlcEvent
    data object Ended : VlcEvent
    data object Failed : VlcEvent
}

/** What VLC found in a film. Its subtitles are not here: see [FilmLines]. */
data class VlcInside(
    val picture: VlcPicture? = null,
    val sounds: List<VlcSound> = emptyList(),
    /** The [VlcSound.id] that is heard, or null. */
    val heard: Int? = null,
    val chapters: List<VlcChapter> = emptyList(),
)

data class VlcPicture(val width: Int, val height: Int, val pixelShape: Float)
data class VlcSound(val id: Int, val language: String?, val label: String?)
data class VlcChapter(val startMs: Long, val title: String?)
