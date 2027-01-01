@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.showtime.player.vlc

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Surface
import app.showtime.player.subtitles.CueStore
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.common.Format
import androidx.media3.common.text.Cue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** A VLC that only remembers what was asked of it. The test says what it answers. */
class FakeVlc : VlcSource {
    override var there = true
    val films = CopyOnWriteArrayList<FakeVlcFilm>()
    var starts = true
    var opens = true
    var loads = 0
    var session = 77
    var onOpen: (FakeVlcFilm) -> Unit = {}
    val film get() = films.last()

    override fun load(context: Context): VlcLibrary? {
        loads++
        if (!starts) return null
        return object : VlcLibrary {
            override val audioSession = session
            override fun open(file: ParcelFileDescriptor, start: VlcStart): VlcFilm {
                check(opens) { "can't create MediaPlayer instance" }
                return FakeVlcFilm(file, start).also {
                    films += it
                    onOpen(it)
                }
            }
        }
    }
}

class FakeVlcFilm(private val file: ParcelFileDescriptor, val start: VlcStart) : VlcFilm {
    val calls = CopyOnWriteArrayList<String>()
    var surface: Surface? = null
    var inside = VlcInside(VlcPicture(720, 576, 16f / 15), listOf(VlcSound(1, "eng", null), VlcSound(2, "ita", "Italiano")), heard = 1)
    @Volatile var closed = 0

    /** What was asked after it was closed. VLC would crash. */
    val late = mutableListOf<String>()

    /** False if the file was gone before VLC had let go of it. */
    var fileWasOpen = false
    private var listener: ((VlcEvent) -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    /** As VLC does: from its own threads by way of the main thread. Silence counts also for what is on its way. */
    fun say(vararg events: VlcEvent) = events.forEach { sayIn(0, it) }

    private fun sayIn(ms: Long, e: VlcEvent) {
        val to = listener
        main.postDelayed({
            if (e is VlcEvent.Pictures) pictures = e.count
            if (listener === to) to?.invoke(e)
        }, ms)
    }

    /**
     * How many pictures it draws on, as libVLC's MediaPlayer keeps it: it hears of a change only when the event gets there,
     * and turns the picture back on only when it knows of none. Then the picture waits for the next whole one in the film.
     */
    private var pictures = 0
    private var off = false
    val showsPicture get() = surface != null && !off && pictures > 0

    /** What VLC says when a film of this length begins. Opened paused it shows nothing before a jump, and tells no time. */
    fun begins(lengthMs: Long = 60_000, atMs: Long = start.atMs) {
        say(VlcEvent.Buffering(0f), VlcEvent.Length(lengthMs), VlcEvent.Seekable(true), VlcEvent.Playing, VlcEvent.Buffering(50f))
        if (start.paused) say(VlcEvent.Buffering(100f)) else say(VlcEvent.Pictures(1), VlcEvent.Buffering(100f), VlcEvent.Time(atMs))
    }

    /** What VLC says to a jump. */
    fun jumps() = say(VlcEvent.Buffering(0f), VlcEvent.Buffering(100f), VlcEvent.Pictures(1))

    override fun listen(to: ((VlcEvent) -> Unit)?) {
        listener = to
    }

    override fun show(surface: Surface, width: Int, height: Int) {
        calls += "show"
        this.surface = surface
        if (off && pictures == 0) {
            off = false
            sayIn(WHOLE_PICTURE_MS, VlcEvent.Pictures(1))
        }
    }

    override fun resize(width: Int, height: Int) {
        calls += "resize $width $height"
    }

    override fun hide() {
        calls += "hide"
        surface = null
        if (pictures > 0) {
            off = true
            say(VlcEvent.Pictures(0))
        }
    }

    override fun play() = add("play")
    override fun pause() = add("pause")
    override fun seekTo(ms: Long) = add("seek $ms")
    override fun speed(rate: Float) = add("speed $rate")
    override fun volume(level: Float) = add("volume $level")
    override fun pickSound(id: Int) = add("sound $id")
    override fun inside() = inside

    /** The call that fails, as VLC's own classes do when something is wrong inside. */
    var throwsAt: String? = null

    private fun add(call: String) {
        if (closed > 0) late += call
        check(call != throwsAt) { "can't get VLCObject instance" }
        calls += call
    }

    /** Waits in [close], as with a decoder that takes its time. */
    @Volatile var closesWhen: java.util.concurrent.CountDownLatch? = null

    override fun close() {
        closesWhen?.await()
        check(surface == null) { "Closed with a surface" }
        fileWasOpen = file.fileDescriptor.valid()
        closed++
        check(!closeThrows) { "can't get VLCObject instance" }
    }

    var closeThrows = false

    private companion object {
        const val WHOLE_PICTURE_MS = 10_000L
    }
}

/** VLC's thread, standing still until the test lets it go on. */
class Worker : Executor {
    private val waiting = ArrayDeque<Runnable>()
    var byItself = true

    override fun execute(task: Runnable) {
        if (byItself) task.run() else waiting += task
    }

    fun work() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
    }
}

class FakeLines(var seen: SeenTracks = SeenTracks()) : FilmLines {
    var takesMs = 0L
    val followed = mutableListOf<Int>()
    var following = 0
    override suspend fun tracks(uri: Uri): SeenTracks {
        if (takesMs > 0) delay(takesMs)
        return seen
    }

    override suspend fun follow(uri: Uri, track: Int, format: Format, into: CueStore, placeMs: () -> Long) {
        followed += track
        following++
        into.add(CuesWithTiming(listOf(Cue.Builder().setText("Line of $track").build()), 0, 1_000_000), format)
        try {
            awaitCancellation()
        } finally {
            following--
        }
    }
}
