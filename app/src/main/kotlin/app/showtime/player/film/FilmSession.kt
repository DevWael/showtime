@file:OptIn(UnstableApi::class)

package app.showtime.player.film

import android.database.SQLException
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import app.showtime.core.device.PlayerSession
import app.showtime.core.model.AppSettings
import app.showtime.core.model.PlayerState
import app.showtime.core.model.RepeatMode
import app.showtime.core.model.ScanState
import app.showtime.core.model.TrackChoice
import app.showtime.core.model.Video
import app.showtime.core.model.WhenCarStarts
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.core.nav.StackEntry
import app.showtime.player.chapters.ChapterReader
import app.showtime.player.chapters.Chapters
import app.showtime.player.chapters.Chapter
import app.showtime.player.chapters.chaptersIn
import app.showtime.player.sound.FilmSound
import app.showtime.player.subtitles.CueStore
import app.showtime.player.subtitles.EarlierLines
import app.showtime.player.subtitles.SubtitleFiles
import app.showtime.player.subtitles.Track
import app.showtime.player.subtitles.soundTracks
import app.showtime.player.subtitles.subtitleToShow
import app.showtime.player.subtitles.subtitleTracks
import app.showtime.player.subtitles.trackOf
import app.showtime.player.vlc.Engine
import app.showtime.player.vlc.EngineTurn
import app.showtime.player.vlc.Verdict
import app.showtime.player.vlc.VlcPlayers
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The film that plays. It lives with the app and follows the navigator: while the player is the page on top its film is
 * open, and otherwise nothing is. Everything here runs on the main thread.
 *
 * There is one player: ExoPlayer, or VLC for what that cannot play. It is made when a film opens and let go when the film
 * is closed or the app leaves the front, so the unit's decoders are free for a reversing camera or another app.
 */
class FilmSession(
    private val graph: AppGraph,
    private val sound: FilmSound,
    private val files: OpenFiles = OpenFiles(graph.context, graph.driveFiles),
    private val players: Players = RealPlayers,
    private val chapterReader: ChapterReader = ChapterReader(graph.context, files),
    private val subtitleFiles: SubtitleFiles = SubtitleFiles(graph.context, files),
    private val earlierLines: EarlierLines = EarlierLines(files),
    private val vlc: VlcPlayers = VlcPlayers(graph.context, files),
) : PlayerSession, FilmControl {
    override val state = MutableStateFlow(PlayerState())
    override val film = MutableStateFlow(FilmState())
    override val positionMs = MutableStateFlow(0L)
    override val lines = MutableStateFlow<List<Cue>>(emptyList())
    override val player = MutableStateFlow<Player?>(null)

    private val scope = CoroutineScope(graph.scope.coroutineContext + SupervisorJob(graph.scope.coroutineContext[Job]))

    /**
     * What the player says of the length of one film, and what the library has of that. Only a length that was written
     * from here is put right: the library can have a better one by then.
     */
    private class ToldLength {
        /** The library knew none when the film was opened. */
        var missing = false
        var told = 0L
        var asked = 0L
        var saved = 0L
        val turn = Mutex()
    }

    /** As long as the film is open, whichever engine plays it, also while the app is away. */
    private var length = ToldLength()

    /** Everything that belongs to one open film, and stops with it. */
    private val work = SupervisorJob(scope.coroutineContext[Job])
    private val filmScope = CoroutineScope(scope.coroutineContext + work)

    private val settings: AppSettings get() = graph.settings.settings.value
    private var inFront = false
    private var shown: StackEntry? = null

    /** Films that were opened and are still on the stack. Coming back to one carries on, wherever it was once asked to start. */
    private val opened = mutableSetOf<StackEntry>()

    /** The viewer wants it to play. Stays true while it is held, in the background, or stopped by a broken drive. */
    private var wanted = true
    private var held = false

    /** The page that waits for a drive, and whether its film plays on by itself when the drive is back. */
    private var comesBack: Pair<Destination.Unplugged, Boolean>? = null

    /** This film was opened the moment its drive came in, before Android can have read it. */
    private var driveCameBack = false
    private var tries = 0
    private var choice = TrackChoice(0)
    private var retried = false

    /** Where it failed before its second try, and whether that try began at the start of the film, as it cannot jump. */
    private var failedAt = 0L
    private var startsOver = false

    /** Which engine plays this film, and what has been tried. */
    private var turn: EngineTurn? = null
    private val inVlc get() = turn?.engine == Engine.VLC
    private var leaving = false

    /** The player has been ready to play since it was last prepared. */
    private var begun = false

    /** What Media3 or our own reader found, before the length of the film was known. */
    private var foundChapters: List<Chapter> = emptyList()
    private val inside = CueStore()
    private var fromFile: CueStore? = null
    private var fromFiles: List<Track> = emptyList()
    private var gap: Job? = null
    private var gapDue = false
    private var ticks = 0
    private var goodSaves = 0

    /** Once, when the app starts. */
    fun start() {
        scope.launch {
            // A film opened with settings nobody has read yet would play when it should not, or in the wrong language.
            graph.settings.loaded.first { it }
            launch { graph.settings.settings.collect(::applySettings) }
            // Nobody can have opened a film before that, so one that is there already was open when the app was last killed.
            var fromBefore = true
            graph.navigator.stack.collect {
                opened.retainAll(it.toSet())
                show(it.last(), fromBefore)
                fromBefore = false
            }
        }
    }

    fun toFront() {
        if (inFront) return
        inFront = true
        if (settings.whenCarStarts == WhenCarStarts.STAY_PAUSED) comesBack = comesBack?.copy(second = false)
        val video = film.value.video ?: return
        if (film.value.ending != null) {
            if (settings.whenCarStarts == WhenCarStarts.STAY_PAUSED) film.update { it.copy(ending = it.ending?.copy(seconds = null)) }
            return waitForNext()
        }
        // The car was started, or the viewer came back from another app.
        if (settings.whenCarStarts == WhenCarStarts.STAY_PAUSED) wanted = false
        if (player.value == null) open(video.id, positionMs.value)
    }

    fun toBack() {
        if (!inFront) return
        inFront = false
        savePlace()
        closePlayer()
    }

    private fun show(entry: StackEntry, fromBefore: Boolean) {
        val before = shown
        val d = entry.destination as? Destination.Player
        // The entry, as the same film may be asked for from its start twice in a row.
        shown = entry.takeIf { d != null }
        if (d == null) {
            val out = entry.destination as? Destination.Unplugged
            if (fromBefore && out != null) comesBack = out to (settings.whenCarStarts == WhenCarStarts.START_PLAYING)
            if (comesBack?.first != out) comesBack = null
            if (before != null) close()
            return
        }
        if (entry == before) return
        val same = film.value.video?.id == d.videoId && film.value.ending == null
        if (same && d.startMs == null) return
        if (same && d.startMs != null && player.value != null) {
            opened += entry
            seekTo(d.startMs)
            return play()
        }
        close()
        val back = comesBack?.takeIf { (page, _) -> page.videoId == d.videoId && page.positionMs == d.startMs }
        comesBack = null
        driveCameBack = back != null
        // Opened before the app is in front means the same: it was there when the unit was switched off.
        wanted = back?.second ?: ((inFront && !fromBefore) || settings.whenCarStarts == WhenCarStarts.START_PLAYING)
        open(d.videoId, d.startMs.takeIf { opened.add(entry) })
    }

    // ---- Opening and closing

    private fun open(videoId: Long, startMs: Long?) {
        work.cancelChildren()
        leaving = false
        filmScope.launch {
            val video = graph.videos.find(videoId)
            if (video == null) {
                leave { graph.navigator.back() }
                return@launch
            }
            val at = Places.start(startMs, video)
            choice = graph.videos.trackChoice(videoId)
            positionMs.value = at
            film.update { old ->
                // Coming back to the same film keeps what is known about it, so nothing flickers.
                val known = old.takeIf { it.video?.id == videoId && it.ending == null }
                (known ?: FilmState(durationMs = video.durationMs, shape = shapeOf(video))).copy(
                    video = video,
                    playing = wanted,
                    visible = false,
                    subtitleOffsetMs = choice.subtitleOffsetMs,
                    ending = null,
                )
            }
            report()
            if (!video.available) return@launch unplugged()
            val turn = turn ?: vlc.turnFor(video).also { turn = it }
            // Looking at the file took a moment, in which the viewer may have jumped.
            if (inFront) load(video, positionMs.value, turn)
        }
    }

    private fun load(video: Video, at: Long, turn: EngineTurn) {
        closePlayer()
        // The one place where the player for a film is made. Everything after this line sees only a Player.
        val p: Player = if (turn.engine == Engine.VLC) vlc.make(inside, turn) else players.make(graph.context, files, inside)
        sound.follow(p)
        player.value = p
        begun = false
        p.addListener(Events(p))
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(settings.audioLanguage)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        p.playbackParameters = speedOf(settings)
        p.setMediaItem(MediaItem.fromUri(video.uri), at)
        p.playWhenReady = wanted
        p.prepare()

        filmScope.launch { watchDrive(video.id) }
        // VLC gives up by itself, and knows whether it is the drive.
        if (turn.engine == Engine.MEDIA3) filmScope.launch { watchOpening(p) }
        filmScope.launch { tick() }
        if (foundChapters.isEmpty()) filmScope.launch {
            val found = chapterReader.read(video.uri)
            if (found.isNotEmpty()) chapters(found)
        }
        filmScope.launch {
            fromFiles = subtitleFiles.find(video.uri, video.fileName).map { trackOf(video.fileName, it) }
            tracks(p.currentTracks)
        }
    }

    /** Stops, closes the file and forgets the film. */
    private fun close() {
        savePlace()
        work.cancelChildren()
        closePlayer()
        foundChapters = emptyList()
        fromFiles = emptyList()
        retried = false
        turn = null
        length = ToldLength()
        driveCameBack = false
        tries = 0
        film.value = FilmState()
        positionMs.value = 0
        report()
    }

    private fun closePlayer() {
        val p = player.value ?: return
        positionMs.value = placeIn(p)
        player.value = null
        held = false
        gap?.cancel()
        gapDue = false
        work.cancelChildren()
        files.cutOff()
        sound.letGo()
        p.release()
        inside.follow(null)
        fromFile = null
        lines.value = emptyList()
        film.update { it.copy(visible = false) }
        report()
    }

    override fun releaseVolume(volumeId: String) {
        if (film.value.video?.volumeId != volumeId) {
            // A film that was left a moment ago may still be closing, and nothing says any more which drive it is on.
            if (!vlc.awaitClosed(VLC_CLOSE_MS)) Log.w(TAG, "The drive goes while VLC still has a film open")
            return
        }
        close()
        // Every reader has been cut off, so this takes no longer than one read. A drive that does not even answer that is
        // stuck, and waiting on would only freeze the app with it: the drive is then taken out with a file still open, and
        // it is for the ejector to say that it did not work.
        if (!files.awaitClosed(CLOSE_MS)) Log.w(TAG, "The drive goes with ${files.count} files still open")
        // VLC stops its decoders and the sound before it closes the film.
        if (!vlc.awaitClosed(VLC_CLOSE_MS)) Log.w(TAG, "The drive goes while VLC still has it open")
        // Nothing may ask for the film again while its drive is on the way out.
        if (shown != null) leave { graph.navigator.back() }
    }

    /** One way out only, whatever else happens at the same moment, and never from a page that was opened meanwhile. */
    private inline fun leave(go: () -> Unit) {
        val top = graph.navigator.stack.value.last()
        // Before the settings are read there is a page on screen already, and Back works on it.
        if (leaving || top.destination !is Destination.Player || top != (shown ?: top)) return
        leaving = true
        go()
    }

    // ---- What the viewer does

    override fun play() {
        wanted = true
        held = false
        // After a pause a fault is a new one. Not in a film that started over: it has yet to come to where it failed.
        if (!startsOver) retried = false
        player.value?.play()
        film.update { it.copy(playing = true) }
        report()
    }

    override fun pause() {
        wanted = false
        held = false
        player.value?.pause()
        film.update { it.copy(playing = false) }
        savePlace()
        report()
    }

    override fun hold() {
        held = true
        player.value?.pause()
    }

    override fun letGo() {
        if (!held) return
        held = false
        if (wanted) player.value?.play()
    }

    override fun seekTo(ms: Long) {
        // Media3 would start such a film again, and VLC does nothing.
        if (!film.value.canJump && ms > 0) return
        positionMs.value = ms
        val p = player.value ?: return
        val video = film.value.video
        // Media3 starts a film again when it cannot jump in it. VLC has to open it anew.
        if (ms == 0L && inVlc && video != null && !p.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
            closePlayer()
            positionMs.value = 0
            return load(video, 0, turn ?: return)
        }
        p.seekTo(ms)
        showLines()
        fillGap()
        savePlace()
    }

    override fun playNext() {
        savePlace()
        scope.launch { goOn() }
    }

    override fun stopHere() {
        leave { graph.navigator.back() }
    }

    /** Instead of a film that cannot play. */
    fun playNextInstead() {
        scope.launch {
            val next = graph.queue.takeNext() ?: return@launch
            graph.navigator.replace(Destination.Player(next.video.id))
        }
    }

    // ---- The end

    private fun ended() {
        val video = film.value.video ?: return
        positionMs.value = film.value.durationMs
        saveLength()
        scope.launch {
            graph.videos.markWatched(video.id)
            if (film.value.video?.id != video.id) return@launch
            // The viewer started it again in this very moment.
            if (player.value.let { it != null && it.playbackState != Player.STATE_ENDED }) return@launch
            when (val next = after(video)) {
                WhatNext.Again -> again()
                WhatNext.Nothing -> leave { graph.navigator.replace(Destination.QueueEnd(video.id)) }
                is WhatNext.Film -> {
                    film.update { it.copy(ending = Ending(next.video, if (next.byItself) COUNT_FROM else null)) }
                    graph.tapGuard.viewChanged()
                    waitForNext()
                }
            }
        }
    }

    private fun after(video: Video) =
        whatNext(settings.repeat, settings.playOneAfterAnother, graph.queue.entries.value, video)

    private fun again() {
        film.update { it.copy(ending = null) }
        // It got to its end, so it has passed whatever was wrong.
        retried = false
        seekTo(0)
        play()
    }

    /** Only ever one of these, however often the app comes and goes. */
    private var waiting: Job? = null

    /** Keeps the promise on the end page true while the list and the drives change, and counts the seconds. */
    private fun waitForNext() {
        waiting?.cancel()
        waiting = filmScope.launch {
            launch { graph.queue.entries.collect { checkNext() } }
            film.value.video?.let { video ->
                launch {
                    graph.videos.observeOne(video.id).collect { now ->
                        film.update { f -> if (f.ending != null) f.copy(video = now ?: f.video?.copy(available = false)) else f }
                        checkNext()
                    }
                }
            }
            while (film.value.ending?.seconds != null) {
                delay(1_000)
                // While the app is away nobody sees the seconds go by.
                if (!inFront) return@launch
                val left = (film.value.ending?.seconds ?: return@launch) - 1
                if (left <= 0) {
                    scope.launch { goOn() }
                    return@launch
                }
                film.update { f -> f.copy(ending = f.ending?.copy(seconds = left)) }
            }
        }
    }

    private fun checkNext() {
        val video = film.value.video ?: return
        if (film.value.ending == null) return
        when (val next = after(video)) {
            is WhatNext.Film -> film.update { f -> f.copy(ending = f.ending?.copy(next = next.video)) }
            else -> leave { graph.navigator.replace(Destination.QueueEnd(video.id)) }
        }
    }

    private var goingOn = false

    private suspend fun goOn() {
        val video = film.value.video ?: return
        if (goingOn) return
        goingOn = true
        // From here on the list changes because of us.
        waiting?.cancel()
        try {
            if (settings.repeat == RepeatMode.ALL) graph.queue.add(video.id)
            val next = graph.queue.takeNext()
            when {
                next == null -> if (film.value.ending != null) leave { graph.navigator.replace(Destination.QueueEnd(video.id)) }
                next.video.id == video.id -> if (player.value != null) again() else {
                    // As in [again]: it got to its end.
                    retried = false
                    open(video.id, 0)
                }
                else -> graph.navigator.go(Destination.Player(next.video.id))
            }
        } finally {
            goingOn = false
        }
    }

    // ---- When something is wrong

    /** An engine has given up on this film. The other one gets it, or nobody does. */
    private fun givenUp(reason: CantPlayReason, error: PlaybackException? = null) {
        val video = film.value.video ?: return
        val turn = turn ?: return cantPlay(reason)
        follow(if (error == null) turn.after(reason, video) else turn.after(error, reason, video))
    }

    private fun follow(verdict: Verdict) {
        when (verdict) {
            is Verdict.CantPlay -> cantPlay(verdict.reason)
            // The place, the wish to play and the picked tracks are all kept here, not in the player.
            Verdict.OtherEngine -> {
                val video = film.value.video ?: return
                val p = player.value ?: return
                retried = false
                // A film in which Media3 finds nothing to play is at its end at once. It goes on where it was asked to.
                val at = if (p.playbackState == Player.STATE_ENDED) positionMs.value else placeIn(p)
                closePlayer()
                positionMs.value = at
                // What the first engine knew does not hold for the other one, which says it anew once it plays.
                foundChapters = emptyList()
                film.update { it.copy(durationMs = video.durationMs, canJump = true, chapters = Chapters.None) }
                load(video, at, turn ?: return)
            }
        }
    }

    /** Its files were shut under it, so whatever goes wrong now says nothing about the film. */
    private val driveGoes get() = film.value.video?.volumeId in graph.driveFiles.going.value

    /** Every film that will not play ends up here, and nowhere else. */
    private fun cantPlay(reason: CantPlayReason) {
        val video = film.value.video ?: return
        if (driveGoes) return unplugged()
        savePlace()
        closePlayer()
        leave { graph.navigator.replace(Destination.CantPlay(video.id, reason)) }
    }

    /** The drive is gone. The place is kept, and the film carries on from there when it is back. */
    private fun unplugged() {
        val video = film.value.video ?: return
        savePlace()
        closePlayer()
        val page = Destination.Unplugged(video.id, positionMs.value)
        comesBack = page to wanted
        leave { graph.navigator.replace(page) }
    }

    private suspend fun watchDrive(videoId: Long) {
        graph.videos.observeOne(videoId).first { it != null && !it.available }
        // Once it is over, what counts is the drive of the next one.
        if (film.value.ending == null) unplugged()
    }

    /** Some files are read to the end, or for ever, in search of something to play. */
    private suspend fun watchOpening(p: Player) {
        waitAwake(OPENING_MS)
        if (player.value === p && p.currentTracks.isEmpty) givenUp(CantPlayReason.UNKNOWN_KIND)
    }

    private fun failed(p: Player, error: PlaybackException) {
        val video = film.value.video ?: return
        if (film.value.ending != null) return
        if (driveGoes) return unplugged()
        positionMs.value = placeIn(p)
        if (!error.isAboutTheFile()) return failed(p, error, video, null)
        filmScope.launch { failed(p, error, video, files.head(video.uri, HEAD_BYTES)) }
    }

    private fun failed(p: Player, error: PlaybackException, video: Video, head: ByteArray?) {
        when (val problem = problemOf(error, video, head)) {
            is Problem.Hopeless -> givenUp(problem.reason, error)
            // Only when it is refused a second time is it the film, and not a camera that had the decoder.
            is Problem.Taken -> if (retried) givenUp(problem.reason, error) else filmScope.launch {
                delay(TAKEN_MS)
                again(p)
            }
            Problem.Passing -> if (retried) cantPlay(CantPlayReason.DAMAGED) else again(p)
            Problem.Unreadable -> filmScope.launch {
                // Android tells us that a drive is out a moment after the file can no longer be read. When it has just
                // come back, its films get new addresses, and it takes a while until any of them can be opened.
                val news = withinAwake(DRIVE_NEWS_MS) {
                    graph.videos.observeOne(video.id).first { it == null || !it.available || it.uri != video.uri }
                }
                val justIn = driveCameBack || graph.library.scan.value is ScanState.Reading
                when {
                    news != null && !news.available -> unplugged()
                    news != null -> open(video.id, positionMs.value)
                    justIn && ++tries <= MOST_TRIES -> prepareAgain(p)
                    retried -> cantPlay(
                        if (error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) CantPlayReason.GONE else CantPlayReason.DAMAGED,
                    )
                    else -> again(p)
                }
            }
        }
    }

    private fun again(p: Player) {
        retried = true
        goodSaves = 0
        // Before it has begun, the place is only where it was asked to start. It has not been there.
        failedAt = if (begun) positionMs.value else 0
        startsOver = !film.value.canJump
        prepareAgain(p)
    }

    private fun prepareAgain(p: Player) {
        if (player.value !== p) return
        // It may go to the start of the film and fail there, and the place must not be lost.
        begun = false
        p.prepare()
    }

    // ---- What the player says

    private inner class Events(private val p: Player) : Player.Listener {
        private val current get() = player.value === p

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!current) return
            val started = playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED
            // It was recognised, but nothing in it is of a kind we know.
            if (started && p.currentTracks.isEmpty) return givenUp(CantPlayReason.UNKNOWN_KIND)
            if (playbackState == Player.STATE_READY) {
                begun = true
                measured()
            }
            if (playbackState == Player.STATE_ENDED && film.value.ending == null) ended()
        }

        // Some films only say where anything is after they have begun.
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (current && p.playbackState == Player.STATE_READY) measured()
        }

        private fun measured() {
            film.update { it.copy(canJump = p.isCurrentMediaItemSeekable) }
            // Some films can only jump once they have played for a while, and not after they are opened anew.
            if (!film.value.canJump) startsOver = true
            val length = p.duration
            if (length != C.TIME_UNSET && length != film.value.durationMs) {
                film.update { it.copy(durationMs = length) }
            }
            if (length > 0) told(length)
            chapters(foundChapters)
            effects()
            report()
        }

        /** Android could not tell the library how long some films are, and the player can. The first answer may be a guess. */
        private fun told(ms: Long) {
            val l = this@FilmSession.length
            if ((film.value.video ?: return).durationMs <= 0) l.missing = true
            l.told = ms
            // At once, for the lists. What it says later can wait for the place to be saved.
            if (l.asked == 0L) saveLength()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!current || held || reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) return
            // Another app took the sound for good, or the headphones came out.
            wanted = playWhenReady
            film.update { it.copy(playing = playWhenReady) }
            if (!playWhenReady) savePlace()
            report()
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!current) return
            turn?.after(tracks, choice.audioTrack, film.value.video ?: return)?.let { return follow(it) }
            if (foundChapters.isEmpty()) chapters(chaptersIn(tracks.groups.map { it.getTrackFormat(0) }))
            tracks(tracks)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (!current || videoSize.height == 0 || videoSize.width == 0) return
            film.update { it.copy(shape = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height) }
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            if (current) effects()
        }

        private fun effects() {
            if (inVlc) film.update { it.copy(soundEffects = p.audioSessionId > 0) }
        }

        override fun onRenderedFirstFrame() {
            if (current) film.update { it.copy(visible = true) }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (current) failed(p, error)
        }
    }

    private fun chapters(found: List<Chapter>) {
        foundChapters = found
        film.update { it.copy(chapters = if (it.canJump) Chapters.of(found, it.durationMs) else Chapters.None) }
    }

    private fun tracks(tracks: Tracks) {
        if (tracks.isEmpty) return
        val subtitles = subtitleTracks(tracks) + fromFiles
        val sounds = soundTracks(tracks)
        film.update { it.copy(subtitles = subtitles, sounds = sounds) }
        useSound(sounds.find { it.id == choice.audioTrack }, tracks)
        useSubtitle(subtitleToShow(subtitles, choice, settings, Locale.getDefault()))
    }

    // ---- Sound and subtitle tracks

    override fun pickSound(track: Track) {
        remember(choice.copy(audioTrack = track.id))
        useSound(track, player.value?.currentTracks ?: return)
    }

    private fun useSound(picked: Track?, tracks: Tracks) {
        val p = player.value ?: return
        val group = picked?.inside
        if (group != null && p.trackSelectionParameters.overrides[group] == null) {
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(group, 0)).build()
        }
        val heard = tracks.groups.find { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }?.mediaTrackGroup
        film.update { f -> f.copy(sound = picked ?: f.sounds.find { it.inside == heard }) }
    }

    override fun pickSubtitle(track: Track?) {
        remember(choice.copy(subtitleTrack = track?.id, subtitlesOff = track == null))
        if (track?.language != null) scope.launch { graph.settings.update { it.copy(subtitleLanguage = track.language) } }
        useSubtitle(track)
    }

    private fun useSubtitle(track: Track?) {
        val p = player.value ?: return
        val before = film.value.subtitle
        if (track == before && (track?.file == null || fromFile != null)) {
            val on = track?.inside == null || p.trackSelectionParameters.overrides[track.inside] != null
            if (on) return
        }
        film.update { it.copy(subtitle = track) }
        fromFile = null
        inside.follow(track?.inside?.getFormat(0))
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, track?.inside == null)
            .apply { if (track?.inside != null) setOverrideForType(TrackSelectionOverride(track.inside, 0)) }
            .build()
        showLines()
        if (track?.file != null) filmScope.launch {
            val read = subtitleFiles.read(track.file)
            if (film.value.subtitle != track) return@launch
            if (read != null) {
                fromFile = read
                showLines()
            } else {
                // Nothing in it can be read, so it is not offered either.
                fromFiles = fromFiles - track
                tracks(p.currentTracks)
            }
        }
        fillGap(always = true)
    }

    override fun moveSubtitles(offsetMs: Long) {
        val to = offsetMs.coerceIn(-AppSettings.SUBTITLE_LIMIT_MS, AppSettings.SUBTITLE_LIMIT_MS)
        remember(choice.copy(subtitleOffsetMs = to))
        film.update { it.copy(subtitleOffsetMs = to) }
        showLines()
        fillGap()
    }

    private fun remember(new: TrackChoice) {
        choice = new
        scope.launch {
            try {
                graph.videos.saveTrackChoice(new)
            } catch (_: SQLException) {
                // The film has left the library while it plays. Then there is nothing to remember it for.
            }
        }
    }

    /** See [EarlierLines]. */
    private fun fillGap(always: Boolean = false) {
        gap?.cancel()
        // A jump right after another language was picked must not lose what the pick asked for.
        gapDue = gapDue || always
        val f = film.value
        val track = f.subtitle ?: return
        val format = track.inside?.getFormat(0) ?: return
        if (f.subtitleOffsetMs <= 0 && !gapDue) return
        val uri = f.video?.uri ?: return
        val index = f.subtitles.indexOf(track)
        gap = filmScope.launch {
            delay(GAP_REST_MS)
            val toUs = (player.value ?: return@launch).currentPosition * 1_000
            val fromUs = toUs - f.subtitleOffsetMs.coerceAtLeast(0) * 1_000 - LONG_LINE_US
            earlierLines.fetch(uri, index, fromUs, toUs) { inside.add(it, format) }
            gapDue = false
        }
    }

    // ---- Time

    private suspend fun tick() {
        while (true) {
            val p = player.value ?: return
            if (++ticks % 4 == 0 && !held && film.value.ending == null && p.playbackState == Player.STATE_READY) {
                positionMs.value = placeIn(p)
            }
            if (ticks % 20 == 0) report()
            if (ticks % 100 == 0 && p.isPlaying) {
                savePlace()
                // It got past whatever was wrong, so a later fault gets its own second try.
                if (++goodSaves > 1 && (!startsOver || placeIn(p) > failedAt + CLEARLY_PAST_MS)) retried = false
            }
            showLines()
            delay(TICK_MS)
        }
    }

    private fun showLines() {
        val p = player.value ?: return
        val from = if (film.value.subtitle?.file != null) fromFile else inside
        val now = when {
            film.value.subtitle == null || from == null -> emptyList()
            else -> from.at((p.currentPosition - film.value.subtitleOffsetMs) * 1_000)
        }
        if (now != lines.value) lines.value = now
    }

    private fun placeIn(p: Player) = when {
        film.value.ending != null -> positionMs.value
        p.playbackState == Player.STATE_ENDED -> film.value.durationMs
        // Media3 goes to the start of a film it cannot jump in, and may then find that it cannot play it.
        !begun -> positionMs.value
        else -> p.currentPosition.coerceAtLeast(0)
    }

    private fun saveLength() {
        val video = film.value.video ?: return
        val l = length
        val ms = l.told
        if (!l.missing || ms == l.asked) return
        l.asked = ms
        // One after the other, as each has to know what the one before has written.
        scope.launch { l.turn.withLock { if (graph.videos.saveLength(video.id, ms, instead = l.saved)) l.saved = ms } }
    }

    private fun savePlace() {
        saveLength()
        val video = film.value.video ?: return
        val p = player.value ?: return
        // Once it has ended it is marked as watched, and that must not be undone.
        if (film.value.ending != null || p.playbackState == Player.STATE_ENDED) return
        val at = placeIn(p)
        val length = film.value.durationMs
        scope.launch {
            if (Places.nearEnd(at, length)) graph.videos.markWatched(video.id) else graph.videos.savePosition(video.id, at)
        }
    }

    private fun report() {
        val f = film.value
        state.value = if (f.video == null) {
            PlayerState()
        } else {
            PlayerState(f.video.id, f.playing && player.value != null, positionMs.value, f.durationMs, settings.speed, f.video.volumeId)
        }
    }

    private fun applySettings(s: AppSettings) {
        sound.apply(s)
        val p = player.value ?: return
        if (p.playbackParameters != speedOf(s)) p.playbackParameters = speedOf(s)
        report()
    }

    private companion object {
        const val TICK_MS = 50L
        const val COUNT_FROM = 10
        const val TAG = "FilmSession"
        const val CLOSE_MS = 400L
        const val VLC_CLOSE_MS = 1_500L
        const val TAKEN_MS = 1_500L
        const val DRIVE_NEWS_MS = 3_000L

        /** With the time between them about half a minute. */
        const val MOST_TRIES = 10

        /** A film does not fail at quite the same place each time, and VLC's clock can run on for a while before it does. */
        const val CLEARLY_PAST_MS = 30_000L

        /** Far longer than a slow drive needs to wake up and a large film to open. */
        const val OPENING_MS = 30_000L
        const val GAP_REST_MS = 300L
        const val LONG_LINE_US = 10_000_000L

        /** The pitch stays 1, so voices keep their own sound. */
        fun speedOf(s: AppSettings) = PlaybackParameters(s.speed, 1f)
        fun shapeOf(v: Video) = if (v.width > 0 && v.height > 0) v.width.toFloat() / v.height else 16f / 9f
    }
}
