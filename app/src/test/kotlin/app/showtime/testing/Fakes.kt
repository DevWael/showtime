package app.showtime.testing

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.room.Room
import app.showtime.core.data.AddedToQueue
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.data.LibraryRepository
import app.showtime.core.data.QueueRepository
import app.showtime.core.data.RecentSearches
import app.showtime.core.data.SettingsRepository
import app.showtime.core.data.SpokenLineIndex
import app.showtime.core.data.TakenOff
import app.showtime.core.data.Thumbnails
import app.showtime.core.data.VideoRow
import app.showtime.core.data.VideoStore
import app.showtime.core.data.nextPlayable
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.Ejector
import app.showtime.core.device.LevelBefore
import app.showtime.core.device.NothingGoing
import app.showtime.core.device.PlayerSession
import app.showtime.core.device.SeatAudio
import app.showtime.core.device.VoiceEffects
import app.showtime.core.device.VoiceInput
import app.showtime.core.device.VolumeControl
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.PlayerState
import app.showtime.core.model.QueueEntry
import app.showtime.core.model.ScanState
import app.showtime.core.model.Seats
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.TrackChoice
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.VoiceState
import app.showtime.core.model.Volume
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.Modules
import app.showtime.core.nav.StackNavigator
import app.showtime.core.ui.FilmBounds
import app.showtime.core.ui.LocalFilmFlight
import app.showtime.core.ui.TapGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update

class FakeSettings(start: AppSettings = AppSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(start)
    override val loaded = MutableStateFlow(true)

    /** Saving takes until this is done. */
    var saving: kotlinx.coroutines.Deferred<Unit>? = null

    /** As the real one: the new value is known already, but [update] only comes back when this is done. */
    var saved: kotlinx.coroutines.Deferred<Unit>? = null
    override suspend fun update(f: (AppSettings) -> AppSettings) {
        saving?.await()
        settings.update(f)
        saved?.await()
    }
}

class FakeVideoStore(
    start: List<Video> = Samples.films,
    /** Drives on their way out, as the real one takes them from `DriveFiles`. */
    private val going: kotlinx.coroutines.flow.StateFlow<Set<String>> = NothingGoing,
) : VideoStore {
    val films = MutableStateFlow(start)
    val choices = mutableMapOf<Long, TrackChoice>()
    val upserts = mutableListOf<Pair<String, List<VideoRow>>>()

    override fun observe(volumeId: String?): Flow<List<Video>> =
        combine(films, going) { list, out -> list.filter { volumeId == null || it.volumeId == volumeId }.map { it.without(out) } }

    override fun observeOne(id: Long) = combine(films, going) { list, out -> list.find { it.id == id }?.without(out) }
    override suspend fun find(id: Long) = films.value.find { it.id == id }?.without(going.value)
    private fun Video.without(out: Set<String>) = if (volumeId in out) copy(available = false) else this
    override suspend fun upsert(volumeId: String, rows: List<VideoRow>, removeMissing: Boolean) {
        upserts += volumeId to rows
    }

    override suspend fun savePosition(id: Long, positionMs: Long) =
        change(id) { it.copy(positionMs = positionMs, watched = false, lastPlayedAt = 1) }

    override suspend fun markWatched(id: Long, watched: Boolean) =
        change(id) { it.copy(positionMs = 0, watched = watched) }

    override suspend fun setSubtitleLanguages(id: Long, languages: List<String>) =
        change(id) { it.copy(subtitleLanguages = languages) }

    /** Every length that was saved, also where it changed nothing. */
    val lengths = mutableListOf<Pair<Long, Long>>()
    override suspend fun saveLength(id: Long, ms: Long, instead: Long): Boolean {
        lengths += id to ms
        val old = find(id)?.durationMs ?: return false
        if (ms <= 0 || old > 0 && old != instead) return false
        change(id) { it.copy(durationMs = ms) }
        return true
    }

    override suspend fun remove(id: Long) = films.update { list -> list.filter { it.id != id } }
    override suspend fun trackChoice(videoId: Long) = choices[videoId] ?: TrackChoice(videoId)
    override suspend fun saveTrackChoice(choice: TrackChoice) {
        choices[choice.videoId] = choice
    }

    private fun change(id: Long, f: (Video) -> Video) =
        films.update { list -> list.map { if (it.id == id) f(it) else it } }
}

class FakeQueue(start: List<QueueEntry> = Samples.queue, private val films: List<Video> = Samples.films) :
    QueueRepository {
    private var nextId = 100L
    override val entries = MutableStateFlow(start)

    override suspend fun add(videoId: Long) = addAt(videoId, Int.MAX_VALUE)
    override suspend fun addAt(videoId: Long, index: Int): AddedToQueue {
        val at = index.coerceIn(0, entries.value.size)
        val entry = QueueEntry(nextId++, film(videoId) ?: return AddedToQueue.GONE)
        edit { it.add(at, entry) }
        return AddedToQueue(entry.entryId, at)
    }

    override suspend fun remove(entryId: Long): TakenOff? {
        val at = entries.value.indexOfFirst { it.entryId == entryId }
        if (at < 0) return null
        val entry = entries.value[at]
        edit { it.removeAt(at) }
        return TakenOff(entry.entryId, entry.video.id, at)
    }

    override suspend fun putBack(taken: TakenOff): Boolean {
        val film = film(taken.videoId) ?: return false
        if (entries.value.none { it.entryId == taken.entryId }) {
            edit { it.add(taken.index.coerceIn(0, it.size), QueueEntry(taken.entryId, film)) }
        }
        return true
    }

    override suspend fun move(entryId: Long, toIndex: Int) = edit { list ->
        val from = list.indexOfFirst { it.entryId == entryId }
        if (from >= 0) list.removeAt(from).let { list.add(toIndex.coerceIn(0, list.size), it) }
    }

    override suspend fun replaceAll(videoIds: List<Long>) {
        entries.value = videoIds.mapNotNull { id -> film(id)?.let { QueueEntry(nextId++, it) } }
    }

    override suspend fun playAll(videoIds: List<Long>): Long? {
        val all = videoIds.distinct().mapNotNull(::film).filter { it.available }
        val first = all.firstOrNull() ?: return null
        edit { list ->
            val before = list.associateBy { it.video.id }
            list.removeAll { entry -> all.any { it.id == entry.video.id } }
            list.addAll(0, all.drop(1).map { before[it.id] ?: QueueEntry(nextId++, it) })
        }
        return first.id
    }

    override suspend fun clear() {
        entries.value = emptyList()
    }

    override suspend fun takeNext() = entries.value.nextPlayable?.also { next -> edit { it.remove(next) } }

    private fun film(id: Long) = films.find { it.id == id }
    private fun edit(f: (MutableList<QueueEntry>) -> Unit) = entries.update { it.toMutableList().also(f) }
}

class FakeRecentSearches(start: List<String> = listOf("franck", "sintel", "lake at dusk")) : RecentSearches {
    override val recent = MutableStateFlow(start)
    override suspend fun add(words: String) = recent.update { listOf(words) + (it - words) }
    override suspend fun clear() {
        recent.value = emptyList()
    }
}

class FakeVolumeControl(
    start: Int = 45,
    override val supported: Boolean = true,
    now: () -> Long = SystemClock::uptimeMillis,
) : VolumeControl {
    private val before = LevelBefore(now)
    override val level = MutableStateFlow(start)
    override val muted = MutableStateFlow(false)
    override fun set(level: Int) {
        before.changing(this.level.value)
        this.level.value = level
        muted.value = level == 0
    }

    override fun setMuted(muted: Boolean) {
        this.muted.value = muted
        if (!muted && level.value == 0) level.value = before.orDefault()
    }

    override fun refresh() = Unit
}

class FakeSeatAudio(override val supported: Boolean = true) : SeatAudio {
    var seats: Seats? = null
    override fun playFor(seats: Seats) {
        this.seats = seats
    }
}

class FakeEjector(override val canUnmount: Boolean = true, override val hasStorageSettings: Boolean = true) : Ejector {
    val unmounted = mutableListOf<String>()
    var openedSettings = 0
    override suspend fun unmount(volumeId: String): Boolean {
        if (canUnmount) unmounted += volumeId
        return canUnmount
    }

    override fun openStorageSettings() {
        openedSettings++
    }
}

class FakeLibrary(private val store: FakeVideoStore, start: List<Volume> = Samples.volumes) : LibraryRepository {
    override val volumes = MutableStateFlow(start)
    override val scan = MutableStateFlow<ScanState>(ScanState.Done)
    var deleteResult: DeleteResult = DeleteResult.Deleted
    var rescans = 0

    /** Films Android does not show while only some are chosen. */
    val hidden = MutableStateFlow(emptySet<Long>())
    override fun videos(volumeId: String?) =
        combine(store.observe(volumeId), hidden) { films, away -> films.filter { it.id !in away } }
            .onStart { listWaits?.await() }

    /** Whoever asks for the list from now on gets it when this is done. */
    var listWaits: kotlinx.coroutines.Deferred<Unit>? = null

    /** Drives this unit does not list. */
    val unseen = mutableSetOf<String>()
    override fun canSee(volumeId: String) = volumeId !in unseen
    override suspend fun rescan() {
        rescans++
    }

    /** A delete takes until this is done. */
    var deleteWaits: kotlinx.coroutines.Deferred<Unit>? = null
    override suspend fun delete(id: Long): DeleteResult {
        deleteWaits?.await()
        if (deleteResult == DeleteResult.Deleted) store.remove(id)
        return deleteResult
    }

    val kept = mutableListOf<Long>()
    override fun keep(id: Long) {
        kept += id
    }

    override val access = MutableStateFlow(VideoAccess.ALL)

    /** What Android will say at the next look. Null: as before. */
    var accessNext: VideoAccess? = null
    override fun checkAccess() {
        accessNext?.let { access.value = it }
    }

    var files: Int? = null
    override fun filesSeen(volumeId: String) = files
    var folderPicker: Intent? = null
    override fun folderRequest(volumeId: String) = folderPicker
    override val folders = MutableStateFlow(emptySet<String>())
    var folderAnswer = FolderAnswer.SAVED
    val foldersUsed = mutableListOf<Uri?>()
    override suspend fun useFolder(volumeId: String, folder: Uri?): FolderAnswer {
        foldersUsed += folder
        if (folder == null) return FolderAnswer.CANCELLED
        if (folderAnswer == FolderAnswer.SAVED) folders.update { it + volumeId }
        return folderAnswer
    }
}

/** The pictures in design/img. */
open class FakeThumbnails : Thumbnails {
    /** Other pictures than usual, by film, and by film and moment. */
    val posters = mutableMapOf<Long, String>()
    val frames = mutableMapOf<Pair<Long, Long>, String>()

    override suspend fun poster(v: Video, widthPx: Int): Bitmap? =
        DesignFiles.img(posters[v.id] ?: Samples.picture(v.id))

    override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? =
        frames[v.id to atMs]?.let(DesignFiles::img) ?: poster(v, widthPx)
}

class FakePlayerSession : PlayerSession {
    override val state = MutableStateFlow(PlayerState())
    val released = mutableListOf<String>()
    override fun releaseVolume(volumeId: String) {
        released += volumeId
    }
}

class FakeVoiceEffects(
    override val clearerVoicesSupported: Boolean = true,
    override val softenLoudSupported: Boolean = true,
) : VoiceEffects

class FakeSpokenLines(var lines: List<SpokenLine> = emptyList()) : SpokenLineIndex {
    override val changes = MutableStateFlow(0)
    override suspend fun index(v: Video) = Unit
    override suspend fun find(q: String) = lines.filter { it.text.contains(q, ignoreCase = true) }
}

open class FakeVoiceInput(override val available: Boolean = true) : VoiceInput {
    override val state = MutableStateFlow<VoiceState>(VoiceState.Idle)
    override val loudness = MutableStateFlow(1f)
    override fun start() {
        state.value = VoiceState.Listening()
    }

    override fun cancel() {
        state.value = VoiceState.Idle
    }
}

/** Everything in memory, filled with the films of the design. Change a part before the first screen asks for it. */
class FakeAppGraph(override val context: Context) : AppGraph {
    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** What [tapGuard] takes for the time. A test can set its own. */
    var tapClock: () -> Long = SystemClock::uptimeMillis
    override val tapGuard = TapGuard { tapClock() }
    override val filmBounds = FilmBounds()
    override val navigator = StackNavigator(tapGuard::viewChanged)
    override var settings = FakeSettings()
    override var videos = FakeVideoStore()
    override var queue = FakeQueue()
    override var recentSearches = FakeRecentSearches()
    override val database: ShowtimeDatabase by lazy {
        Room.inMemoryDatabaseBuilder(context, ShowtimeDatabase::class.java).allowMainThreadQueries().build()
    }
    override val driveFiles = DriveFiles()
    override var volume = FakeVolumeControl()
    override var seatAudio = FakeSeatAudio()
    override var ejector = FakeEjector()
    override var library = FakeLibrary(videos)
    override var thumbnails: Thumbnails = FakeThumbnails()
    override var player = FakePlayerSession()
    override var voiceEffects = FakeVoiceEffects()
    override var spokenLines = FakeSpokenLines()
    override var voice = FakeVoiceInput()

    /** Put a module in here to have it asked like the real ones. */
    var moreModules = emptyList<FeatureModule>()
    override val modules by lazy { Modules(this, moreModules + FilmAtOnce()) }

    /** No film plays in here, so its first picture is there as soon as anyone waits for it. Set to false to hold it back. */
    var filmAtOnce = true

    private inner class FilmAtOnce : FeatureModule {
        @Composable
        override fun Overlay() {
            val flight = LocalFilmFlight.current
            LaunchedEffect(flight.waits) { if (flight.waits && filmAtOnce) flight.filmShown() }
        }
    }
}
