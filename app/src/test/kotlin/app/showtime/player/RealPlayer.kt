@file:OptIn(UnstableApi::class)

package app.showtime.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeVideoRenderer
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.NothingGoing
import app.showtime.core.model.Video
import app.showtime.core.nav.Destination
import app.showtime.player.film.DriveSource
import app.showtime.player.film.FilmExtractors
import app.showtime.player.film.FilmSession
import app.showtime.player.film.OpenFiles
import app.showtime.player.film.Players
import app.showtime.player.sound.Effect
import app.showtime.player.sound.Effects
import app.showtime.player.sound.FilmSound
import app.showtime.player.subtitles.CueRenderer
import app.showtime.player.subtitles.CueStore
import app.showtime.player.vlc.Copies
import app.showtime.player.vlc.HeldFiles
import app.showtime.player.vlc.VlcLibrary
import app.showtime.player.vlc.VlcPlayers
import app.showtime.player.vlc.VlcSource
import app.showtime.testing.FakeAppGraph
import app.showtime.testing.FakeQueue
import app.showtime.testing.FakeVideoStore
import app.showtime.testing.Samples
import app.showtime.core.model.QueueEntry
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/**
 * The session with a real ExoPlayer on films made on the spot. Only the decoders are pretend, as there are none here:
 * files, readers, seeking, track choice and time are Media3's own.
 */
class RealPlayer(
    films: List<Video>,
    waiting: List<Video> = emptyList(),
    /** False: the player learns of a drive that goes from the faults it makes alone. */
    told: Boolean = true,
    vlc: VlcSource = NoVlc,
) {
    val context: Context = ApplicationProvider.getApplicationContext()
    val graph = FakeAppGraph(context)
    val drive = Drive(context, graph.driveFiles)
    val files = OpenFiles(context, graph.driveFiles, drive)
    val made = mutableListOf<ExoPlayer>()

    /** The files of VLC that were shut under it. */
    val shut = CopyOnWriteArrayList<ParcelFileDescriptor>()

    /** How often somebody looked for VLC's copy. */
    val looks = AtomicInteger()

    private inner class Watched(private val file: ParcelFileDescriptor) : Copies {
        override fun look() = looks.incrementAndGet().let { }
        override fun cover() = shut.add(file).let { }
        override fun forget() = Unit
    }

    /** How often the drive had been asked for a film when Media3's player was made, for each of [made]. */
    val readBefore = mutableListOf<Int>()
    val effects = RecordedEffects()

    /** Kinds of film the unit has no decoder for. */
    var unsupported = emptySet<String>()

    /** The next moment of playing fails with this, once. */
    @Volatile var fault: Int? = null

    /** When set, everyone who listens to Media3's player is kept here, to be told something after it was let go. */
    var overheard: MutableList<Player.Listener>? = null

    private fun overhear(player: ExoPlayer, all: MutableList<Player.Listener>) =
        Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            if (method.name == "addListener") all += args[0] as Player.Listener
            method.invoke(player, *(args ?: emptyArray()))
        } as ExoPlayer

    /** Lines of the subtitle inside the film, as the session keeps them. */
    lateinit var inside: CueStore
    private val players = Players { context, files, inside ->
        this.inside = inside
        val renderers = RenderersFactory { handler, video, audio, _, _ ->
            val clock = Clock.DEFAULT.createHandler(handler.looper, null)
            fun can(format: Format, usual: Int) =
                if (format.sampleMimeType in unsupported) RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE) else usual
            arrayOf<Renderer>(
                object : FakeVideoRenderer(clock, video) {
                    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
                        fault?.let {
                            fault = null
                            throw ExoPlaybackException.createForRenderer(IllegalStateException(), name, 0, null, C.FORMAT_HANDLED, null, false, it)
                        }
                        super.render(positionUs, elapsedRealtimeUs)
                    }

                    override fun supportsFormat(format: Format) = can(format, super.supportsFormat(format))
                },
                object : FakeAudioRenderer(clock, audio) {
                    override fun supportsFormat(format: Format) = can(format, super.supportsFormat(format))
                },
                CueRenderer(inside),
            )
        }
        ExoPlayer.Builder(context, renderers, DefaultMediaSourceFactory(files, FilmExtractors())).build().also {
            made += it
            readBefore += drive.opens.get()
            // Without somewhere to draw there is no first picture.
            it.setVideoSurface(android.view.Surface(android.graphics.SurfaceTexture(0)))
        }
            .let { if (overheard == null) it else overhear(it, overheard!!) }
    }

    init {
        graph.videos = FakeVideoStore(films, if (told) graph.driveFiles.going else NothingGoing)
        graph.queue = FakeQueue(waiting.mapIndexed { i, v -> QueueEntry(i + 1L, v) }, films)
    }

    val session by lazy { FilmSession(graph, FilmSound(graph.voiceEffects, effects) { graph.seatAudio }, files, players, vlc = VlcPlayers(context, files, vlc, HeldFiles(graph.driveFiles, ::Watched, drive::file))) }
    val film get() = session.film.value
    val player get() = session.player.value
    val page get() = graph.navigator.stack.value.last().destination
    val place get() = player?.currentPosition ?: session.positionMs.value
    val lines get() = session.lines.value.map { it.text.toString() }

    fun begin() = apply {
        session.start()
        session.toFront()
        run(20)
    }

    fun open(id: Long, startMs: Long? = null) {
        graph.navigator.go(Destination.Player(id, startMs))
        until("the film is there") { film.visible && player?.playbackState == ExoPlayer.STATE_READY }
    }

    fun stored(id: Long) = graph.videos.films.value.single { it.id == id }
    fun change(id: Long, f: (Video) -> Video) = graph.videos.films.update { all -> all.map { if (it.id == id) f(it) else it } }

    /** Lets time go by. The pause is for the player's own threads, which really run. */
    fun run(ms: Long) {
        repeat((ms / STEP).toInt().coerceAtLeast(1)) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP))
            Thread.sleep(1)
        }
    }

    /** The whole app stands still, as on a unit that is busy with something else. */
    fun standsStill(ms: Long) = ShadowSystemClock.advanceBy(Duration.ofMillis(ms))

    fun until(what: String, mostMs: Long = 60_000, done: () -> Boolean) {
        var left = mostMs
        while (!done()) {
            check(left > 0) { "Waited in vain until $what. Film: $film, page: $page, error: ${player?.playerError}" }
            run(STEP)
            left -= STEP
        }
    }

    fun end() {
        session.toBack()
        graph.scope.cancel()
    }

    /** The drive the films are on. Pull it out with [out]. */
    class Drive(context: Context, files: DriveFiles = DriveFiles()) : DataSource.Factory {
        private val usual = DriveSource.Factory(context, files)
        private fun takes(ms: Long) {
            val until = System.nanoTime() + ms * 1_000_000
            while (System.nanoTime() < until) Thread.onSpinWait()
        }

        @Volatile var out = false

        /** What was read from it so far. */
        val bytes = AtomicLong()

        /** How long one read takes, whatever anybody wants meanwhile. */
        @Volatile var readMs = 0L

        /** Android no longer lets us read there. */
        @Volatile var forbidden = false

        /** Android has taken the drive out of its books. It says so in its own way. */
        @Volatile var unknown = false

        /** How often a film was opened, by whomever. */
        val opens = AtomicInteger()

        /** How often VLC asked for its file. */
        val asked = AtomicInteger()

        /** VLC's file does not open, and does not fail either. */
        @Volatile var hangs = false

        /** What VLC reads from. */
        fun file(uri: Uri): ParcelFileDescriptor {
            opens.incrementAndGet()
            asked.incrementAndGet()
            while (hangs) Thread.sleep(5)
            check()
            return ParcelFileDescriptor.open(File(uri.path!!), ParcelFileDescriptor.MODE_READ_ONLY)
        }

        private fun check() {
            if (out) throw IOException("No drive")
            if (forbidden) throw SecurityException("Not allowed")
            if (unknown) throw IllegalArgumentException("Volume 1234-abcd not found")
        }

        /** Reading never comes back. */
        @Volatile var stuck = false

        /** How long it takes to let go of a file. Old drives are slow. */
        @Volatile var closeMs = 0L
        override fun createDataSource(): DataSource {
            val source = usual.createDataSource()
            return object : DataSource by source {
                override fun open(dataSpec: DataSpec): Long {
                    opens.incrementAndGet()
                    check()
                    return source.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (out) throw IOException("No drive")
                    while (stuck) try {
                        Thread.sleep(50)
                    } catch (_: InterruptedException) {
                        throw java.io.InterruptedIOException()
                    }
                    takes(readMs)
                    return source.read(buffer, offset, length).also { if (it > 0) bytes.addAndGet(it.toLong()) }
                }

                override fun close() {
                    // The player interrupts this thread, which a slow drive does not care about.
                    takes(closeMs)
                    source.close()
                }

                override fun getResponseHeaders() = source.responseHeaders
            }
        }
    }

    companion object {
        private const val STEP = 20L

        /** A film of its own in a folder of its own. */
        fun film(id: Long, data: ByteArray, lengthMs: Long, name: String = "Film_$id.mkv", volume: String = Samples.USB): Video {
            val folder = File.createTempFile("films", "").apply { delete(); mkdirs(); deleteOnExit() }
            val file = File(folder, name).apply { writeBytes(data); deleteOnExit() }
            return Samples.lake.copy(
                id = id, title = "Film $id", fileName = name, uri = Uri.fromFile(file).toString(), durationMs = lengthMs,
                volumeId = volume, positionMs = 0, watched = false, width = 1920, height = 804,
            )
        }
    }
}

/** As in a build without VLC. */
object NoVlc : VlcSource {
    override val there = false
    override fun load(context: Context): VlcLibrary? = null
}

class RecordedEffects : Effects {
    data class One(val session: Int, var clearer: Boolean = false, var soften: Boolean = false, var released: Boolean = false)

    val all = mutableListOf<One>()
    var fails = false
    override fun on(session: Int): Effect {
        if (fails) throw UnsupportedOperationException()
        val one = One(session).also { all += it }
        return object : Effect {
            override fun set(clearerVoices: Boolean, softenLoud: Boolean) {
                if (fails) throw IllegalStateException()
                one.clearer = clearerVoices
                one.soften = softenLoud
            }

            override fun release() {
                one.released = true
            }
        }
    }
}
