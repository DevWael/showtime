@file:OptIn(UnstableApi::class)

package app.showtime.player.vlc

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import app.showtime.player.film.withinAwake
import app.showtime.player.subtitles.CueStore
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * VLC as a Media3 player, so the rest of the app need not know which of the two plays. Used from the main thread, like
 * ExoPlayer.
 *
 * VLC can make its caller wait for the drive, so it is only spoken to from a thread of its own: one for each player, as a
 * drive that hangs must not hold up the next film. Each time a film is opened it gets a new [VlcFilm]. An old one is told
 * to be silent before it is closed, so nothing it still says can reach the new one.
 */
class VlcPlayer(
    private val context: Context,
    private val vlc: VlcSource,
    private val files: HeldFiles,
    private val lines: FilmLines,
    private val store: CueStore,
    /** Do not use the unit's own decoders for the picture: they have failed on this film. */
    private val software: Boolean = false,
    private val focus: SoundFocus = SoundFocus(context),
    private val thread: Executor = Executors.newSingleThreadExecutor { Thread(it, "vlc") },
) : SimpleBasePlayer(Looper.getMainLooper()), VlcScreen.Listener, SoundFocus.Listener {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val clock = VlcClock(SystemClock::elapsedRealtime)

    private var item: MediaItem? = null
    private var now = STATE_IDLE
    private var error: PlaybackException? = null
    private var wish = false
    private var wishReason = PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
    private var hushed = false
    private var quiet = false
    private var volume = 1f
    private var speed = PlaybackParameters.DEFAULT
    private var chosen = TrackSelectionParameters.DEFAULT
    private var canSeek = true
    private var session = C.AUDIO_SESSION_ID_UNSET
    private var size = VideoSize.UNKNOWN
    private var firstPicture = false
    private var over = false

    private var screen: VlcScreen? = null
    private var plain: Surface? = null
    private val surface get() = screen?.surface ?: plain

    private var current: Opening? = null

    /** VLC itself has loaded, so what takes long after that is the drive. */
    @Volatile private var runs = false

    /** What Media3 sees in the film. Null until it is known. */
    private var seen: SeenTracks? = null
    private var listing: Job? = null

    /** Media3 takes long. The film begins without its list, which comes later. */
    private var goAhead = false
    private var found = VlcInside()
    private var tracks = FilmTracks.None
    private var reading: Job? = null
    private var readingTrack: Int? = null

    /** What was picked by hand, in VLC's numbers, as the tracks can get other names while it plays. */
    private var pickedSound: Int? = null

    /** The place, for the thread that reads the lines. */
    @Volatile private var spot: () -> Long = { 0 }

    /**
     * The time in which the app was awake to watch a film, and the clock for everything that is given up after a while. A
     * busy unit can stop the whole app for half a minute, and that says nothing about the film or its drive.
     */
    private var awake = 0L

    private val watch = object : Runnable {
        override fun run() {
            awake += WATCH_MS
            current?.let(::look)
            if (current != null) main.postDelayed(this, WATCH_MS)
        }
    }

    /** One film in VLC, from asking for it until it is closed. */
    private inner class Opening(val file: HeldFiles.HeldFile) {
        @Volatile var gone = false
        var film: VlcFilm? = null

        /** VLC is done with it, or stuck, and the drive is being asked. Nothing more is asked of VLC. */
        var checking = false

        /** What VLC was last asked to do. */
        var running = false
        var asked = false

        /** It has a screen, or has waited for one long enough. */
        var mayBegin = false
        var started = false
        var full = false
        var pictures = 0
        var drawn = false

        /** Something was drawn since the last jump, and counts once VLC has filled up. */
        var waits = false

        /** It was asked for a picture of its own accord. */
        var woken = false

        /** VLC fills up after it opens and after a jump, and gets the next jump only when it is done with that. */
        var busy = true

        /** It has begun with the jump it was asked for. What it told before that is old. */
        var jumped = true
        var next: Long? = null
        var busySince = 0L

        /** When it began. */
        var since = 0L

        /** When something last happened, on the clock of [awake], and how long it has played without a picture. */
        var alive = awake
        var blind = 0L

        /** From the main thread to VLC's. */
        fun tell(what: (VlcFilm) -> Unit) {
            val f = film ?: return
            thread.execute {
                try {
                    if (!gone) what(f)
                } catch (e: RuntimeException) {
                    main.post { if (this === current) threw(e) }
                }
            }
        }
    }

    // ---- What the app asks

    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> = done {
        closeFilm()
        forgetTracks()
        item = mediaItems.firstOrNull()
        clock.lengthMs = 0
        clock.set(if (startPositionMs == C.TIME_UNSET) 0 else startPositionMs)
        canSeek = true
        if (item == null) now = STATE_IDLE
        if (now != STATE_IDLE) open()
    }

    override fun handlePrepare(): ListenableFuture<*> = done {
        if (now != STATE_IDLE || item == null) return@done
        error = null
        focus.follow(this)
        open()
    }

    override fun handleStop(): ListenableFuture<*> = done {
        closeFilm()
        now = STATE_IDLE
        focus.drop()
    }

    override fun handleRelease(): ListenableFuture<*> = done {
        over = true
        screen?.keepPicture()
        closeFilm()
        readingTrack = null
        scope.cancel()
        focus.end()
        screen?.letGo()
        screen = null
        plain = null
        (thread as? ExecutorService)?.shutdown()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> = done { wish(playWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> = done {
        val to = if (positionMs == C.TIME_UNSET) 0 else positionMs
        val o = current
        when {
            // Over, or not begun: VLC cannot jump then. It opens the film there.
            o == null -> {
                clock.set(to)
                if (now == STATE_ENDED) open()
            }
            else -> jump(o, to)
        }
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> = done {
        speed = PlaybackParameters(playbackParameters.speed.coerceIn(0.25f, 4f), 1f)
        clock.speed(speed.speed)
        val rate = speed.speed
        current?.tell { it.speed(rate) }
    }

    override fun handleSetVolume(volume: Float, volumeOperationType: Int): ListenableFuture<*> = done {
        this.volume = volume
        setVolume()
    }

    override fun handleSetTrackSelectionParameters(trackSelectionParameters: TrackSelectionParameters): ListenableFuture<*> = done {
        chosen = trackSelectionParameters
        pickSound()
        pickLines()
    }

    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> = done {
        if (videoOutput is TextureView && videoOutput === screen?.view) return@done
        clearScreen()
        when (videoOutput) {
            is TextureView -> screen = VlcScreen(videoOutput, this).also { it.follow() }
            is Surface -> {
                plain = videoOutput
                screenCame(videoOutput, 0, 0)
            }
            // The app has only the two above.
            else -> throw IllegalArgumentException("VLC draws on a TextureView or a Surface")
        }
    }

    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> = done {
        if (videoOutput == null || videoOutput === screen?.view || videoOutput === plain) clearScreen()
    }

    private fun clearScreen() {
        if (plain != null) screenWent()
        plain = null
        screen?.letGo()
        screen = null
    }

    private inline fun done(what: () -> Unit): ListenableFuture<*> {
        what()
        return Futures.immediateVoidFuture()
    }

    // ---- Opening and closing

    private fun open() {
        val uri = item?.localConfiguration?.uri ?: return fail(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, null)
        closeFilm()
        now = STATE_BUFFERING
        if (wish) wish(true, wishReason)
        val o = Opening(files.hold(uri))
        current = o
        o.running = moves
        val start = VlcStart(clock.place(), !o.running, chosen.preferredAudioLanguages.firstOrNull(), software)
        thread.execute { openOnItsThread(o, start) }
        watchOn()
        if (seen == null && listing == null) listing = scope.launch { list(uri) }
    }

    private fun watchOn() {
        main.removeCallbacks(watch)
        main.postDelayed(watch, WATCH_MS)
    }

    /**
     * The film waits a moment for Media3's list. Until the app knows the tracks it says that the film is loading, and the
     * sound that was remembered would only come after another one.
     */
    private suspend fun list(uri: Uri) = coroutineScope {
        val tracks = async { lines.tracks(uri) }
        seen = withTimeoutOrNull(SHORT_LOOK_MS) { tracks.await() }
        if (seen == null) {
            goAhead = true
            listed()
            seen = withTimeoutOrNull(LOOK_MS) { tracks.await() } ?: SeenTracks()
            tracks.cancel()
        }
        listed()
    }

    private fun listed() {
        showTracks()
        current?.let {
            begin(it)
            settle(it)
        }
        invalidateState()
    }

    private fun openOnItsThread(o: Opening, start: VlcStart) {
        var film: VlcFilm? = null
        val trouble = try {
            val library = if (o.gone) null else vlc.load(context)
            if (library != null) runs = true
            if (library != null) files.awaitEarlier(o.file, EARLIER_MS) { !o.gone }
            when {
                o.gone -> null
                library == null -> CANNOT_START to null
                else -> {
                    film = library.open(o.file.open(), start)
                    val session = library.audioSession
                    main.post { if (!over) session(session) }
                    null
                }
            }
        } catch (e: FileNotFoundException) {
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND to e
        } catch (e: IOException) {
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED to e
        } catch (e: SecurityException) {
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION to e
        } catch (e: RuntimeException) {
            CANNOT_START to e
        } catch (e: LinkageError) {
            CANNOT_START to e
        }
        // Closed meanwhile: the main thread found nothing to close then, and may be waiting for the file right now.
        val late = synchronized(o) {
            if (!o.gone) o.film = film
            o.gone
        }
        if (late || film == null) closeOnItsThread(film, o.file)
        if (!late) main.post { opened(o, trouble) }
    }

    private fun opened(o: Opening, trouble: Pair<Int, Throwable?>?) {
        if (o !== current) return
        // It was given up too soon: here is the answer that was waited for.
        if (o.checking) {
            o.checking = false
            watchOn()
        }
        o.alive = awake
        val film = o.film
        if (film == null) {
            fail(trouble?.first ?: CANNOT_START, trouble?.second)
            return invalidateState()
        }
        film.listen { if (o === current) happened(o, it) }
        val s = surface
        if (s != null) film.show(s, screen?.width ?: 0, screen?.height ?: 0)
        setVolume()
        val rate = speed.speed
        if (rate != 1f) o.tell { it.speed(rate) }
        // VLC leaves the picture out when it has nowhere to draw as it begins.
        if (s != null) mayBegin(o) else main.postDelayed({ if (o === current) mayBegin(o) }, SCREEN_MS)
    }

    private fun mayBegin(o: Opening) {
        o.mayBegin = true
        begin(o)
    }

    private fun begin(o: Opening) {
        if (o.asked || !o.mayBegin || (seen == null && !goAhead)) return
        o.asked = true
        o.alive = awake
        o.tell { it.play() }
    }

    /** Returns at once. The file is closed a moment later; [HeldFiles] knows when. */
    private fun closeFilm() {
        val o = current ?: return
        current = null
        main.removeCallbacks(watch)
        clock.set(clock.place())
        clock.run(false)
        o.file.leave()
        val film = synchronized(o) {
            o.gone = true
            o.film
        } ?: return // It has not opened yet, and closes itself.
        film.listen(null)
        film.hide()
        thread.execute { closeOnItsThread(film, o.file) }
    }

    private fun closeOnItsThread(film: VlcFilm?, file: HeldFiles.HeldFile) {
        try {
            film?.close()
        } catch (e: RuntimeException) {
            // Nobody waits for this film any more.
            Log.w("Showtime", "VLC did not close a film as it should", e)
        } finally {
            file.close()
        }
    }

    private fun fail(code: Int, why: Throwable?) {
        closeFilm()
        now = STATE_IDLE
        focus.drop()
        error = PlaybackException("VLC: ${PlaybackException.getErrorCodeName(code)}", why, code)
    }

    private fun threw(e: RuntimeException) {
        fail(PlaybackException.ERROR_CODE_DECODING_FAILED, e)
        invalidateState()
    }

    // ---- What VLC says

    private fun happened(o: Opening, e: VlcEvent) {
        o.alive = awake
        when (e) {
            VlcEvent.Playing -> if (!o.started) started(o)
            VlcEvent.Paused -> Unit
            is VlcEvent.Buffering -> filling(o, e.percent)
            is VlcEvent.Time -> if (o.jumped && o.next == null) {
                // VLC tells no time while it fills up.
                clock.told(e.ms)
                filled(o)
            }
            is VlcEvent.Length -> if (e.ms > 0) clock.lengthMs = e.ms
            is VlcEvent.Seekable -> canSeek = e.can
            is VlcEvent.Pictures -> {
                o.pictures = e.count
                if (o.started && tracks.all.isEmpty) askTracks(o)
                if (e.count > 0 && screen == null) drew(o)
            }
            is VlcEvent.Size -> size = VideoSize(e.width, e.height, e.pixelShape)
            VlcEvent.TracksChanged -> if (o.started) askTracks(o)
            VlcEvent.Ended -> return ended(o)
            VlcEvent.Failed -> return broken(o)
        }
        settle(o)
        invalidateState()
    }

    private fun started(o: Opening) {
        o.started = true
        o.since = awake
        o.busySince = o.since
        scope.launch(Dispatchers.IO) { o.file.lookForCopies() }
        // At once, or the first moments are heard in another language.
        pickedSound?.let { id -> o.tell { it.pickSound(id) } }
        askTracks(o)
    }

    private fun jump(o: Opening, to: Long) {
        o.full = false
        o.alive = awake
        clock.jump(to)
        o.next = to
        if (!o.busy && !o.checking) ask(o)
        settle(o)
    }

    /**
     * One jump at a time. VLC begins each with a Buffering of 0, also while paused and also when it cannot jump (see
     * INPUT_CONTROL_SET_TIME in its input.c, and EsOutChangePosition). So what comes after that is of this jump.
     */
    private fun ask(o: Opening) {
        val to = o.next ?: return
        o.next = null
        o.busy = true
        o.jumped = false
        o.busySince = awake
        o.tell { it.seekTo(to) }
    }

    private fun filling(o: Opening, percent: Float) {
        if (percent <= 0) {
            o.jumped = true
            o.waits = false
        }
        if (percent < 100) o.full = false else if (o.jumped) filled(o)
    }

    private fun filled(o: Opening) {
        o.busy = false
        // VLC decodes nothing in a film that is paused before its first picture, except after a jump: there it gives out one.
        if (o.next == null && !moves && o.pictures == 0 && canSeek && !o.woken) {
            o.woken = true
            o.next = clock.place()
        }
        if (o.next != null) return ask(o)
        o.full = true
        if (o.waits) drew(o)
    }

    /** VLC does not do what it always does. Better a wrong time for a moment than a film that stands still. */
    private fun waitNoLonger(o: Opening) {
        val waited = awake - o.busySince
        if (!o.busy || waited < SLOW_JUMP_MS) return
        if (o.next != null) return ask(o)
        if (waited < LONGEST_JUMP_MS) return
        o.jumped = true
        if (!moves) filled(o)
    }

    /** Whether the film should be running right now. */
    private val moves get() = wish && !hushed

    /** Brings VLC to what is wanted, once it can be told. */
    private fun settle(o: Opening) {
        if (o !== current || o.checking) return
        // A film that is ready has tracks: that is how the app knows there is something to play.
        now = if (o.started && o.full && !tracks.all.isEmpty) STATE_READY else STATE_BUFFERING
        clock.run(now == STATE_READY && moves)
        if (!o.started || o.running == moves) return
        o.running = moves
        o.alive = awake
        if (moves) o.tell(VlcFilm::play) else o.tell(VlcFilm::pause)
    }

    private fun ended(o: Opening) {
        // Its drive is going. To VLC every read that fails is the end.
        if (o.file.isCut) {
            fail(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null)
            return invalidateState()
        }
        // VLC was at the end before it heard of the jump.
        if (o.next != null || !o.jumped) return openAgain()
        val length = clock.lengthMs
        val place = clock.place()
        // A drive that is pulled out looks like the end of the film to VLC.
        val early = length <= 0 || place < length - maxOf(END_MS, length / 50)
        if (!early) return atEnd()
        askDrive(o) { readable ->
            when {
                !readable || o.file.isCut -> fail(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null)
                o.next != null -> openAgain()
                else -> atEnd()
            }
        }
    }

    /** At the same place. VLC cannot go on with a film that has ended or has lost its screen. */
    private fun openAgain() {
        open()
        invalidateState()
    }

    private fun atEnd() {
        closeFilm()
        if (clock.lengthMs > 0) clock.set(clock.lengthMs)
        now = STATE_ENDED
        invalidateState()
    }

    private fun broken(o: Opening) = askDrive(o) { readable ->
        fail(
            when {
                !readable -> PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                o.started -> PlaybackException.ERROR_CODE_DECODING_FAILED
                else -> PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
            },
            null,
        )
    }

    /** VLC does not say what was wrong, so this looks whether the drive still gives the file. A drive that hangs counts as gone. */
    private fun askDrive(o: Opening, then: (readable: Boolean) -> Unit) {
        val uri = item?.localConfiguration?.uri ?: return
        val part = if (clock.lengthMs > 0) clock.place().toDouble() / clock.lengthMs else 0.0
        o.checking = true
        clock.run(false)
        // What is still on its way from this film counts no more.
        o.film?.listen(null)
        main.removeCallbacks(watch)
        scope.launch {
            val answer = scope.async(Dispatchers.IO) { files.canRead(uri, part) }
            val readable = withinAwake(ANSWER_MS) { answer.await() } ?: false
            if (o !== current || !o.checking) return@launch
            then(readable)
            invalidateState()
        }
    }

    /** Twice a second: finds what VLC keeps quiet about. */
    private fun look(o: Opening) {
        val quietFor = awake - o.alive
        if (o.checking) return
        // Also when it has not come so far that it can be asked to play: a drive can hang in opening the file.
        if (!o.started && quietFor > OPEN_MS) return stuck(o)
        if (!o.started) return
        if (tracks.all.isEmpty && pictureIsLate) showTracks()
        if (moves && quietFor > STALL_MS) return stuck(o)
        if (tracks.all.isEmpty && awake - o.since > NOTHING_MS) {
            return askDrive(o) { readable ->
                fail(if (readable) PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED else PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null)
            }
        }
        waitNoLonger(o)
        // Without a decoder for the picture VLC simply plays the sound.
        val blind = tracks.hasPicture && o.pictures == 0 && surface != null && now == STATE_READY && moves
        o.blind = if (blind) o.blind + WATCH_MS else 0
        if (o.blind > BLIND_MS) fail(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, null) else settle(o)
        invalidateState()
    }

    private fun stuck(o: Opening) = askDrive(o) { readable ->
        fail(
            when {
                !readable || o.started -> PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                !runs -> CANNOT_START
                // The drive has answered in the end.
                o.film == null -> PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                else -> PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
            },
            null,
        )
    }

    private fun session(id: Int) {
        if (id == 0 || id == session) return
        session = id
        invalidateState()
    }

    // ---- Sound shared with others

    private fun wish(play: Boolean, reason: Int) {
        wish = play
        wishReason = reason
        if (play && now != STATE_IDLE) {
            if (focus.take()) {
                hushed = false
                quiet = false
                setVolume()
            } else {
                wish = false
                wishReason = PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
            }
        }
        current?.let(::settle)
    }

    override fun lost() = byOthers { wish(false, PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) }
    override fun unplugged() = byOthers { if (wish) wish(false, PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) }
    override fun lostForNow() = byOthers { hushed = true }
    override fun quieter() = byOthers { quiet = true }
    override fun back() = byOthers {
        hushed = false
        quiet = false
    }

    private inline fun byOthers(what: () -> Unit) {
        if (over) return
        what()
        setVolume()
        current?.let(::settle)
        invalidateState()
    }

    private fun setVolume() {
        val level = if (quiet) volume * QUIET else volume
        current?.tell { it.volume(level) }
    }

    // ---- Tracks

    private fun askTracks(o: Opening) {
        main.postDelayed({ if (o === current) o.tell { f -> f.inside().let { main.post { inside(o, it) } } } }, TRACKS_MS)
    }

    private fun inside(o: Opening, what: VlcInside) {
        if (o !== current || what == found) return
        found = what
        val p = what.picture
        if (size == VideoSize.UNKNOWN && p != null && p.width > 0 && p.height > 0) size = VideoSize(p.width, p.height, p.pixelShape)
        showTracks()
        settle(o)
        invalidateState()
    }

    private val pictureIsLate get() = current?.let { it.started && awake - it.since > PICTURE_MS } == true

    /**
     * All at once, and with the picture: some films tell of it a moment after the sound, and the app turns a film without
     * one away. When it does not come in [PICTURE_MS] there is none.
     */
    private fun showTracks() {
        if (found.picture == null && (found.sounds.isEmpty() || !pictureIsLate)) return
        tracks = FilmTracks.of(found, seen ?: if (goAhead) SeenTracks() else return)
        pickSound()
        pickLines()
    }

    private fun forgetTracks() {
        listing?.cancel()
        listing = null
        goAhead = false
        seen = null
        pickedSound = null
        found = VlcInside()
        tracks = FilmTracks.None
        size = VideoSize.UNKNOWN
        pickLines()
    }

    private fun pickSound() {
        tracks.pickedSound(chosen)?.let { pickedSound = it }
        val id = pickedSound ?: tracks.soundFor(chosen) ?: return
        if (id == found.heard) return
        found = found.copy(heard = id)
        tracks = tracks.hearing(id)
        current?.tell { it.pickSound(id) }
    }

    private fun pickLines() {
        val track = tracks.subtitleFor(chosen)
        tracks = tracks.showing(track)
        if (track == readingTrack) return
        readingTrack = track
        reading?.cancel()
        val format = track?.let { tracks.subtitles[it].getFormat(0) }
        store.follow(format)
        val uri = item?.localConfiguration?.uri
        if (track == null || format == null || uri == null) return
        spot = clock.snapshot()
        reading = scope.launch { lines.follow(uri, track, format, store) { spot() } }
    }

    // ---- The screen

    override fun screenCame(surface: Surface, width: Int, height: Int) {
        val o = current ?: return
        if (o.film == null) return
        if (o.asked) {
            // VLC turns the picture off when its screen goes. Back on, it waits for the next whole picture, often ten
            // seconds; and when the screen went only for a moment it does not even notice. Opened again it is there at once.
            return openAgain()
        }
        o.film?.show(surface, width, height)
        mayBegin(o)
    }

    override fun screenSized(width: Int, height: Int) {
        current?.film?.resize(width, height)
    }

    override fun screenDrew() {
        val o = current ?: return
        if (o.pictures == 0 || o.drawn) return
        // Opened at a place, VLC may first draw the very beginning. So nothing counts before it has filled up.
        o.waits = !o.full && moves
        if (!o.waits) {
            drew(o)
            invalidateState()
        }
    }

    override fun screenWent() {
        current?.film?.hide()
    }

    private fun drew(o: Opening) {
        if (o.drawn) return
        o.drawn = true
        firstPicture = true
    }

    // ---- What the app sees

    override fun getState(): State {
        val b = State.Builder()
            // A film that is not open is opened at the place asked for, also when VLC cannot jump in it.
            .setAvailableCommands(if (canSeek || current == null) COMMANDS else COMMANDS.buildUpon().remove(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM).build())
            .setPlayWhenReady(wish, wishReason)
            .setPlaybackState(now)
            .setPlaybackSuppressionReason(if (hushed) PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS else PLAYBACK_SUPPRESSION_REASON_NONE)
            .setPlayerError(error)
            .setIsLoading(now == STATE_BUFFERING)
            .setPlaybackParameters(speed)
            .setTrackSelectionParameters(chosen)
            .setAudioAttributes(ATTRIBUTES)
            .setAudioSessionId(session)
            .setVolume(volume)
            .setVideoSize(size)
            .setNewlyRenderedFirstFrame(firstPicture)
        firstPicture = false
        val place = clock.snapshot()
        spot = place
        item?.let {
            b.setPlaylist(
                listOf(
                    MediaItemData.Builder(FILM)
                        .setMediaItem(it)
                        .setTracks(tracks.all)
                        .setIsSeekable(canSeek)
                        .setDurationUs(if (clock.lengthMs > 0) clock.lengthMs * 1_000 else C.TIME_UNSET)
                        .build(),
                ),
            )
            b.setContentPositionMs(PositionSupplier { place() })
        }
        return b.build()
    }

    companion object {
        /** VLC is not in this build, or does not start on this unit. Nothing is known about the film then. */
        const val CANNOT_START = PlaybackException.CUSTOM_ERROR_CODE_BASE + 1

        private const val FILM = "film"
        private const val QUIET = 0.2f
        private const val WATCH_MS = 500L
        private const val TRACKS_MS = 300L
        private const val SHORT_LOOK_MS = 1_000L
        private const val LOOK_MS = 8_000L
        private const val EARLIER_MS = 1_500L
        private const val SLOW_JUMP_MS = 2_000L
        private const val LONGEST_JUMP_MS = 6_000L
        private const val NOTHING_MS = 15_000L
        private const val SCREEN_MS = 2_000L
        private const val ANSWER_MS = 4_000L
        private const val OPEN_MS = 25_000L
        private const val PICTURE_MS = 5_000L
        private const val STALL_MS = 20_000L
        /** Long, as a slow unit can need many seconds for the first picture of a large film. */
        private const val BLIND_MS = 20_000L
        private const val END_MS = 10_000L

        private val ATTRIBUTES = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

        private val COMMANDS = Player.Commands.Builder().addAll(
            COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_RELEASE, COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            COMMAND_SET_SPEED_AND_PITCH, COMMAND_SET_MEDIA_ITEM, COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE,
            COMMAND_GET_AUDIO_ATTRIBUTES, COMMAND_GET_VOLUME, COMMAND_SET_VOLUME, COMMAND_SET_VIDEO_SURFACE,
            COMMAND_GET_TRACKS, COMMAND_SET_TRACK_SELECTION_PARAMETERS,
        ).build()
    }
}
