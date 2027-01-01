package app.showtime.library

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.room.withTransaction
import app.showtime.core.data.FolderGrantRow
import app.showtime.core.data.LibraryRepository
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.data.VideoRow
import app.showtime.core.data.VideoStore
import app.showtime.core.data.VideoView
import app.showtime.core.data.VolumeRow
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.readInTime
import app.showtime.core.device.volumeOf
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/** How long to wait for what. Shorter in tests. */
data class Patience(
    /** Changes come in bursts; one scan for all of them. */
    val settleMs: Long = 700,
    /** Android needs a moment after a drive comes in before it starts reading it. */
    val graceMs: Long = 8_000,
    /** Only after this long is a film that is not listed really gone, unless Android says it has read the drive. */
    val trustMs: Long = 30_000,
    /** Then it may take this long until a drive without videos is left for later. */
    val limitMs: Long = 120_000,
    val pollMs: Long = 1_000,
    /** A broken film can hold its reader for ever. */
    val readFilmMs: Long = 10_000,
    /** A folder that is empty is believed at the second look, at least this long after the first. */
    val emptyMs: Long = 5_000,
    /** A deleted file can stay in sight this long. */
    val goneMs: Long = 1_000,
    /** For Android to look again at a file it got wrong. */
    val listAgainMs: Long = 5_000,
    /** A walk that could not read everything is tried once more after this. */
    val walkAgainMs: Long = 30_000,
    /** After a yes to its question Android takes up to a second to open the drives to an app that is running. */
    val openingMs: Long = 2_000,
)

/**
 * The drives, what is on them, and the search for videos.
 *
 * Android's index is read where there is one; a drive it leaves out is read through a folder the viewer opens once. On
 * Android 10 the app goes through the files itself as well, and adds what the index does not have.
 * One scan runs at a time. Whatever changes meanwhile leads to one more.
 */
class RealLibrary(
    private val context: Context,
    private val scope: CoroutineScope,
    private val database: ShowtimeDatabase,
    private val store: VideoStore,
    private val files: DriveFiles,
    private val readers: FilmReaders = SystemFilmReaders(context.contentResolver),
    private val patience: Patience = Patience(),
    private val heads: FileHeads = SystemFileHeads(context.contentResolver),
    private val now: () -> Long = SystemClock::elapsedRealtime,
    /** Films a scan did not find, or that Android does not let us see. They keep their row. */
    private val hidden: HiddenFilms,
    private val onLeaving: (String) -> Unit = {},
    private val fileWalker: FileWalk = FileWalk(files, patience.readFilmMs),
) : LibraryRepository {
    private val resolver: ContentResolver = context.contentResolver
    private val index = SystemIndex(resolver)
    private val walker = FolderWalk(resolver, files::isGoing)
    private val dao = database.volumes()
    private val notes = context.libraryNotes
    private val drives = Drives(
        context, scope, now, onLeaving = ::left,
        onSystemScan = { id, finished ->
            if (finished) {
                if (id == null) walkAgain() else due += id
                ask()
            }
        },
        files = files,
    )

    /** The store leaves out what [hidden] says. */
    override fun videos(volumeId: String?): Flow<List<Video>> = store.observe(volumeId)

    // Counted from the same list, so a tab never says more than there is.
    override val volumes: StateFlow<List<Volume>> = combine(
        dao.observe(), videos(null).map { films -> films.groupingBy { it.volumeId }.eachCount() }.distinctUntilChanged(), files.going,
    ) { rows, count, going ->
        rows.map { Volume(it.id, it.kind, it.mounted && it.id !in going, it.totalBytes, it.usedBytes, count[it.id] ?: 0, it.lastSeenAt) }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val scan = MutableStateFlow<ScanState>(ScanState.Idle)
    override val access = MutableStateFlow(context.videoAccess())
    override val folders = MutableStateFlow<Set<String>?>(null)

    /** True once the drives that are in have been counted, so nothing looks plugged in that is not. */
    val drivesKnown = MutableStateFlow(false)

    private val seen = ConcurrentHashMap<String, Int>()
    private val unreadable = ConcurrentHashMap.newKeySet<String>()
    private val closed = ConcurrentHashMap.newKeySet<String>()
    private val readBefore = ConcurrentHashMap.newKeySet<String>()

    /** What the last walk through a drive found, films or not. [since]: for this stay of the drive. [known]: the films from before.
     * [again]: when to walk once more, as not everything could be read. */
    private class Look(val since: Long, val walk: Walk, val videos: List<FoundVideo>, known: Set<String>, val again: Long) {
        val paths = videos.mapTo(HashSet()) { it.path }
        private val anyCase = paths.mapTo(HashSet()) { it.lowercase() }
        val known = known.mapTo(HashSet()) { it.lowercase() }

        /** Under this name, or with other capitals. */
        fun has(path: String) = path.lowercase() in anyCase
    }

    // Android 10 only.
    private val looks = ConcurrentHashMap<String, Look>()

    /** Drives to walk through again. A walk takes long on a slow drive, and Android's index changes all the time. */
    private val due = ConcurrentHashMap.newKeySet<String>()

    /** Whether the app can list a drive's files itself. */
    private val listable = ConcurrentHashMap<String, Boolean>()

    /** By drive and path, in small letters: deleted after the last walk began, which can still have them. */
    private val erased = ConcurrentHashMap.newKeySet<String>()

    /** Android was told to ask whether these may be deleted. */
    private val consented = ConcurrentHashMap<Long, Target>()
    @Volatile private var aloud = true
    private val asked = MutableStateFlow(0L)
    private val answered = MutableStateFlow(0L)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var reading: Pair<String, Job>? = null

    override fun filesSeen(volumeId: String): Int? = seen[volumeId]
    override fun canSee(volumeId: String): Boolean = volumeId !in closed

    /** A time this app runs. Together with the time a drive came in, that is one occasion to find a film missing. */
    private val run = UUID.randomUUID().toString()

    init {
        scope.launch(Dispatchers.IO) { hidden.load() }
    }

    fun start() {
        scope.launch {
            drives.mounted.filterNotNull().collect { list ->
                withContext(Dispatchers.IO) { remember(list) }
                drivesKnown.value = true
                ask()
            }
        }
        scope.launch(Dispatchers.IO) {
            for (x in wake) {
                delay(patience.settleMs)
                wake.tryReceive()
                val upTo = asked.value
                var whole = true
                try {
                    whole = scanAll(upTo)
                } catch (e: CancellationException) {
                    if (!isActive) throw e
                } catch (_: RuntimeException) {
                    // A database or provider that failed once. The next change tries again.
                    scan.value = ScanState.Done
                } finally {
                    if (whole) answered.value = upTo
                }
            }
        }
        drives.start()
    }

    private suspend fun remember(list: List<Drive>) {
        database.withTransaction {
            val at = System.currentTimeMillis()
            for (d in list) dao.upsert(VolumeRow(d.id, d.kind, true, d.totalBytes, d.usedBytes, at))
            dao.setMounted(list.map { it.id })
        }
    }

    /** On a background thread, when a drive goes. Its files are being shut already. */
    private fun left(volumeId: String) {
        fileWalker.stop(volumeId)
        reading?.takeIf { it.first == volumeId }?.second?.cancel()
        seen -= volumeId
        closed -= volumeId
        // Back in, they get another chance: perhaps it was the drive.
        unreadable.removeAll { it.startsWith("$volumeId/") }
        readBefore -= volumeId
        looks -= volumeId
        due -= volumeId
        onLeaving(volumeId)
    }

    // ---- When to scan

    private val changes = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) {
            ask()
        }
    }

    fun onForeground() {
        checkAccess()
        drives.refresh()
        resolver.unregisterContentObserver(changes)
        try {
            resolver.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, changes)
        } catch (_: RuntimeException) {
            // No media provider on this unit.
        }
        walkAgain()
        ask()
    }

    fun onBackground() = resolver.unregisterContentObserver(changes)

    override fun checkAccess() {
        val before = access.value
        access.value = context.videoAccess()
        if (access.value != VideoAccess.NONE) notes.noteFinalNo(false)
        if (access.value == VideoAccess.ALL) {
            hidden.showNotChosen()
            scope.launch(Dispatchers.IO) { hidden.save() }
        }
        if (access.value != before) {
            aloud = true
            walkAgain()
            ask()
        }
    }

    private fun walkAgain() {
        due += ids()
    }

    private fun ask(): Long {
        var mine = 0L
        asked.update { mine = it + 1; mine }
        wake.trySend(Unit)
        return mine
    }

    override suspend fun rescan() {
        drives.refresh()
        aloud = true
        walkAgain()
        val mine = ask()
        answered.first { it >= mine }
    }

    // ---- The scan

    private enum class Outcome { FINE, NOTHING_LISTED, GONE }

    /** False when it made way for the next scan before it knew of every file whether it is a film. */
    private suspend fun scanAll(upTo: Long): Boolean {
        val list = drives.mounted.value ?: return true
        val allowed = context.videoAccess().also { access.value = it }
        hidden.all.filterNotNull().first()
        if (allowed == VideoAccess.ALL) hidden.showNotChosen()
        val folders = usableFolders()
        again?.cancel()
        // A look at drives that were read before changes nothing on screen.
        val count = Count(quietly = !aloud && list.all { it.id in readBefore } && scan.value !is ScanState.Reading)
        aloud = false
        // What the indexes know is there at once, whatever a slow drive does to the walks.
        if (walksItself(allowed)) for (d in list) during(d) { Outcome.FINE.also { showIndex(d) } }
        // First what can be read at once, then wait for Android to get to the drives it shows nothing of yet.
        suspend fun unlisted(of: List<Drive>, wait: Boolean) = of.filter { d ->
            during(d) { listDrive(d, allowed, folders[d.id], count, wait) } == Outcome.NOTHING_LISTED
        }
        val needFolder = unlisted(unlisted(list, wait = false), wait = true)
        fun result(): ScanState {
            val question = needFolder.firstOrNull { isIn(it.id) && it.id !in foldersAsked() && folderRequest(it.id) != null }
            return when {
                question != null -> ScanState.NeedsFolder(
                    volumes.value.find { it.id == question.id }
                        ?: Volume(question.id, question.kind, true, question.totalBytes, question.usedBytes, 0),
                )
                allowed == VideoAccess.NONE -> ScanState.NeedsPermission
                else -> ScanState.Done
            }
        }
        // A question does not wait for the lengths of films elsewhere.
        result().takeIf { it is ScanState.NeedsFolder }?.let {
            count.quietly = true
            scan.value = it
        }
        // Every drive is listed before the slow part starts. That part stops as soon as there is something new to list.
        val newer = { asked.value != upTo }
        var sorted = true
        for (d in list) during(d) { Outcome.FINE.also { if (!sortOut(d, count, newer)) sorted = false } }
        for (d in list) {
            if (allowed == VideoAccess.NONE && d.id !in folders) continue
            during(d) { fillIn(d, allowed, count, newer) }
            if (newer()) break
        }
        hidden.save()
        scan.value = result()
        readBefore.retainAll(ids())
        if (allowed != VideoAccess.NONE) readBefore += list.map { it.id }
        return sorted
    }

    /** What the Reading screen shows. */
    private inner class Count(var quietly: Boolean) {
        var found = 0
        fun show(volumeId: String, fraction: Float?, here: Int = 0) {
            if (!quietly) scan.value = ScanState.Reading(found + here, fraction, volumeId)
        }
    }

    /** Works on one drive in a job of its own, which ends when the drive is pulled out. */
    private suspend fun during(d: Drive, block: suspend () -> Outcome): Outcome = supervisorScope {
        val work = async(start = kotlinx.coroutines.CoroutineStart.LAZY) { block() }
        reading = d.id to work
        if (!isIn(d.id)) work.cancel()
        try {
            work.await()
        } catch (e: CancellationException) {
            // Only this drive, or all of it?
            currentCoroutineContext().ensureActive()
            Outcome.GONE
        } catch (_: RuntimeException) {
            Outcome.GONE
        } finally {
            reading = null
        }
    }

    /**
     * Finds what is on a drive: in Android's index, and in the folder the viewer opened when there is one. A film that
     * either of them has is there.
     */
    private suspend fun listDrive(d: Drive, allowed: VideoAccess, picked: PickedFolder?, count: Count, wait: Boolean): Outcome {
        // All of the drive, so a folder on it adds nothing.
        val root = rootToRead(d, allowed)
        val folder = picked.takeIf { root == null }
        if (allowed == VideoAccess.NONE && folder == null) return Outcome.FINE
        count.show(d.id, null)
        val waited = !wait || waitForSystem(d, count)
        val busyBefore = systemIsReading(d)
        // Only what was held before this look. It can show a film that a delete takes off the list right after.
        val held = undeleted.values.filter { it.volumeId == d.id }
        val listing = if (allowed == VideoAccess.NONE) null else index.videos(d.id)
        val listed = listing?.videos?.filterNot { isErased(d, root, it) }
        val known = known(d.id)
        if (root != null) rename(listed.orEmpty(), known, emptySet())
        val systemRead = d.id == BUILT_IN || drives.systemHasRead(d.id) || index.knowsAnyFile(d.id)
        if (folder == null && root == null) {
            // Films that came from a folder say nothing about the index. Their folder was taken back.
            val neverListed = known.values.all { it.fromFolder }
            if (listed.isNullOrEmpty() && !systemRead) closed += d.id else closed -= d.id
            if (listed.isNullOrEmpty() && neverListed && allowed == VideoAccess.ALL && d.id != BUILT_IN) {
                if (!wait) return Outcome.NOTHING_LISTED
                // Still busy after all that time, or another drive came in: say nothing, there will be one more scan.
                if (!waited || systemIsReading(d)) return Outcome.FINE
                return if (systemRead) Outcome.FINE else Outcome.NOTHING_LISTED
            }
            if (listed == null) return Outcome.FINE
        }

        // Files that are perhaps not films wait for the slow part. Until then they are neither there nor gone.
        val unsure = ArrayList<FoundVideo>()
        fun isFilm(v: FoundVideo): Boolean = when (isFilm(d.id, v, known)) {
            true -> true
            false -> false
            null -> { unsure += v; false }
        }
        doubtful -= d.id
        val rows = merge(d, listed.orEmpty().filter(::isFilm), known)
        save(d.id, rows)
        val settled = !busyBefore && !systemIsReading(d)
        val paths = HashSet(rows.paths)
        val inIndex = listed.orEmpty().mapTo(HashSet()) { it.path }
        suspend fun add(whole: Boolean, walk: suspend (suspend (List<FoundVideo>) -> Unit) -> Walk) =
            readFolder(d, root, whole, known, paths, inIndex, ::isFilm, count, walk)
        val walk = when {
            root != null -> add(whole = true) { onVideos -> look(d, root, known, inIndex, onVideos) }
            folder != null -> add(whole = folder.path.isEmpty()) { onVideos -> walker.walk(folder, onVideos) }
            else -> null
        }
        for (u in held) if (u.path in paths) undeleted.remove("${u.volumeId}/${u.path}", u)
        doubtful[d.id] = unsure.distinctBy { it.path }
        if (unsure.isNotEmpty()) closed -= d.id
        count.found += paths.size

        val perhaps = unsure.mapTo(HashSet()) { it.path }
        val absent = known.values.filter {
            it.path !in paths && it.path !in perhaps &&
                // Not among the videos, and the other files could not be asked for.
                (listing == null || listing.whole || it.fromFolder || it.fromFile || "/video/" in it.uri) && !isHeld(it)
        }
        hidden.keepOnly(d.id, known.keys)
        account(d, allowed, folder, root, walk, listed, settled, absent)
        hidden.save()
        return Outcome.FINE
    }

    /** What to make of films that were not found this time. */
    private suspend fun account(
        d: Drive, allowed: VideoAccess, folder: PickedFolder?, root: File?, walk: Walk?, listed: List<FoundVideo>?, settled: Boolean,
        absent: List<VideoView>,
    ) {
        // Too soon after the drive came in, the index can still be filling. Look once more when it is not.
        val quiet = drives.systemHasRead(d.id) || now() - d.since >= patience.trustMs
        if (listed != null && settled && !quiet) lookAgainIn(patience.trustMs - (now() - d.since))
        // Nothing at all where there was something can be an index that starts afresh, or a drive on its way out. Then
        // the films are out of sight, and that is no proof that they are gone.
        val indexSpeaks = !listed.isNullOrEmpty() && settled && quiet
        val indexIsEmpty = listed != null && listed.isEmpty() && settled && quiet
        val folderSpeaks = walk != null && walk.complete && !walk.nothing
        if (walk?.nothing == false) emptySince -= d.id
        if (absent.isEmpty() || !drives.isInNow(d.id)) return

        val gone = ArrayList<VideoView>()
        val away = ArrayList<VideoView>()
        // The app's own walk is one through all of the drive. Without it nothing is said of films only that one knows.
        val (inFolder, outside) = absent.partition { folder?.holds(it.path) ?: (it.fromFile || root != null && folderSpeaks) }
        val elsewhere = outside.filterNot { it.fromFile }
        when {
            folderSpeaks -> gone += if (root == null) inFolder else inFolder.filter { isGone(d, root, it.path) }
            // Its own folder was read to the end, whatever the others did.
            root != null && walk != null && !walk.complete ->
                gone += inFolder.filter { it.path.substringBeforeLast('/', "") in walk.read && fileWalker.isThere(d.id, File(root, it.path)) == false }
            walk != null && walk.complete && (root != null || walker.isThere(folder!!)) &&
                isStillEmpty(d, root?.path ?: folder!!.tree.toString()) -> away += inFolder
        }
        // On a drive that has just gone no file is there.
        if (root != null && gone.isNotEmpty() && !fileWalker.hasAnything(d.id, root)) return
        // Films of a folder we may no longer look into. The index need not know them.
        val (cutOff, indexed) = elsewhere.partition { it.fromFolder || it.uri.startsWith(FILE) }
        if (indexSpeaks || folderSpeaks || indexIsEmpty) away += cutOff
        if (indexIsEmpty) away += indexed
        if (indexSpeaks && allowed == VideoAccess.ALL) gone += indexed

        currentCoroutineContext().ensureActive()
        if (allowed == VideoAccess.ALL) {
            val mayGo = hidden.missed(d.id, gone.map { it.path }, "$run/${d.since}")
            if (mayGo.isNotEmpty()) remove(d, gone.filter { it.path in mayGo })
        } else {
            away += gone
        }
        hidden.hide(d.id, away.map { it.path })
        // With a few chosen videos only, the others are still there; we just may not see them. Here "none" is an answer.
        if (allowed == VideoAccess.SELECTED && listed != null && settled && (listed.isNotEmpty() || d.id == BUILT_IN || quiet)) {
            hidden.hide(d.id, elsewhere.map { it.path }, notChosen = true)
        }
    }

    private val emptySince = ConcurrentHashMap<String, Pair<String, Long>>()

    /** Whether the folder was empty before, a while ago, since the drive came in. */
    private fun isStillEmpty(d: Drive, folder: String): Boolean {
        val look = "${d.since} $folder"
        val first = emptySince[d.id]?.takeIf { it.first == look }?.second ?: now().also { emptySince[d.id] = look to it }
        val left = patience.emptyMs - (now() - first)
        if (left > 0) lookAgainIn(left)
        return left <= 0
    }

    private suspend fun remove(d: Drive, films: List<VideoView>) {
        if (!drives.isInNow(d.id)) return
        database.withTransaction { films.forEach { store.remove(it.id) } }
        hidden.seen(d.id, films.map { it.path })
    }

    @Volatile private var again: Job? = null
    private var againAt = 0L

    /** One more scan after this time, or sooner when something else asked for it. */
    private fun lookAgainIn(ms: Long) {
        val at = now() + ms.coerceAtLeast(0) + 50
        if (again?.isActive == true && againAt <= at) return
        again?.cancel()
        againAt = at
        again = scope.launch {
            delay(at - now())
            ask()
        }
    }

    private fun systemIsReading(d: Drive) = drives.systemIsReading(d.id) || index.isReading(d.id)

    /** False when it was given up because the drives changed. */
    private suspend fun waitForSystem(d: Drive, count: Count): Boolean {
        val from = now()
        val drivesThen = ids()
        while (true) {
            count.show(d.id, null)
            val busy = systemIsReading(d)
            if (!busy && (drives.systemHasRead(d.id) || now() - d.since >= patience.graceMs)) return true
            if (now() - from >= patience.limitMs) return true
            delay(patience.pollMs)
            if (ids() != drivesThen) return false
            if (!index.videos(d.id)?.videos.isNullOrEmpty()) return true
        }
    }

    // ---- Android 10: the app's own walk

    private fun walksItself(allowed: VideoAccess) = Build.VERSION.SDK_INT == 29 && allowed == VideoAccess.ALL

    /** Only adds. What is gone, and what the index leaves out, comes with [listDrive]. */
    private suspend fun showIndex(d: Drive) {
        val known = known(d.id)
        // Of those the file itself would have to be asked.
        val listed = index.videos(d.id)?.videos.orEmpty().filter { erasedKey(d.id, it.path) !in erased }
        rename(listed, known, emptySet())
        save(d.id, merge(d, listed.filter { isFilm(d.id, it, known) == true }, known))
    }

    /** The folder a drive begins with, when the app can look into it. Also when it does not answer: then the walk fails. */
    private suspend fun rootToRead(d: Drive, allowed: VideoAccess): File? {
        if (!walksItself(allowed)) return null
        val root = fileWalker.root(d)
        if (root != null && lastLook(d) != null) return root
        var can = if (root == null) false else fileWalker.canList(d.id, root)
        // Not believed at the first look.
        if (root != null && can == false && listable[d.id] != false) {
            delay(patience.openingMs)
            can = fileWalker.canList(d.id, root)
        }
        // Once it could, a failure is the drive's and not the unit's way.
        if (can == true) listable[d.id] = true else if (can == false) listable.putIfAbsent(d.id, false)
        return root.takeIf { can != false }
    }

    /** The last walk, while it still holds. A drive can look empty while it comes in. */
    private fun lastLook(d: Drive): Look? =
        looks[d.id]?.takeIf { it.since == d.since && d.id !in due && it.walk.files > 0 && now() < it.again }

    /**
     * Drives take no notice of capitals. A film [found] whose name only differs in those from one we know is that film: it
     * keeps its row, with the place reached. Not when the old name is there as well ([present]).
     */
    private suspend fun rename(found: List<FoundVideo>, known: MutableMap<String, VideoView>, present: Set<String>) {
        val new = found.filter { it.path !in known }
        if (new.isEmpty()) return
        val names = found.mapTo(HashSet()) { it.path }
        val before = known.values.filter { it.path !in names && it.path !in present }.associateBy { it.path.lowercase() }
        for (v in new) {
            val film = before[v.path.lowercase()]?.takeIf { it.path in known } ?: continue
            val fileName = v.path.substringAfterLast('/')
            database.videos().rename(film.id, v.path, fileName)
            known -= film.path
            known[v.path] = film.copy(path = v.path, fileName = fileName)
        }
    }

    /** What is on the drive: from a walk, or from the last one when nothing calls for a new one. */
    private suspend fun look(
        d: Drive, root: File, known: Map<String, VideoView>, listed: Set<String>, onVideos: suspend (List<FoundVideo>) -> Unit,
    ): Walk {
        val last = lastLook(d)
        // A film that came after the walk and left the index again, with its file still there.
        val missed = last != null && known.values.any {
            it.path.lowercase() !in last.known && !last.has(it.path) && it.path !in listed && !hidden.isHidden(d.id, it.path) &&
                fileWalker.isThere(d.id, File(root, it.path)) == true
        }
        if (last != null && !missed) {
            // One that leaves the index has often been deleted.
            onVideos(
                last.videos.filter {
                    it.path in listed || known[it.path]?.uri == it.uri || fileWalker.isThere(d.id, File(root, it.path)) != false
                },
            )
            if (last.again != NEVER) lookAgainIn(last.again - now())
            return last.walk
        }
        // Once more, and not for ever: a broken folder stays broken. Until someone asks.
        val failed = looks[d.id]?.takeIf { it.since == d.since && d.id !in due && !it.walk.complete }
        looks -= d.id
        due -= d.id
        erased.removeIf { it.startsWith("${d.id}/") }
        val videos = ArrayList<FoundVideo>()
        val walk = fileWalker.walk(d.id, root) {
            videos += it
            onVideos(it)
        }
        currentCoroutineContext().ensureActive()
        val again = when {
            walk.complete -> NEVER
            failed == null -> now() + patience.walkAgainMs
            now() >= failed.again -> NEVER
            else -> failed.again
        }
        looks[d.id] = Look(d.since, walk, videos, known.keys, again)
        if (again != NEVER) lookAgainIn(again - now())
        return walk
    }

    private fun erasedKey(volumeId: String, path: String) = "$volumeId/${path.lowercase()}"
    private suspend fun isErased(d: Drive, root: File?, v: FoundVideo) =
        root != null && erasedKey(d.id, v.path) in erased && fileWalker.isThere(d.id, File(root, v.path)) != true

    /** A complete walk did not find this film. A folder can be listed in part, without an error, so the file is asked too. */
    private suspend fun isGone(d: Drive, root: File, path: String): Boolean = when (fileWalker.isThere(d.id, File(root, path))) {
        false -> true
        null -> false
        // Found, and no film any more, or now with other capitals: the same file. Or left out on purpose.
        true -> looks[d.id]?.has(path) == true || fileWalker.passesBy(d.id, root, path)
    }

    /**
     * Adds to [paths] what the [walk] finds. What the index has of it already is known better from there.
     * [wholeDrive]: it goes through all of it, not only a folder.
     */
    private suspend fun readFolder(
        d: Drive, root: File?, wholeDrive: Boolean, known: MutableMap<String, VideoView>, paths: MutableSet<String>, listed: Set<String>,
        isFilm: (FoundVideo) -> Boolean, count: Count, walk: suspend (suspend (List<FoundVideo>) -> Unit) -> Walk,
    ): Walk {
        count.show(d.id, null, paths.size)
        val batch = ArrayList<FoundVideo>()
        suspend fun write() {
            val rows = merge(d, batch.filterNot { isErased(d, root, it) }, known)
            save(d.id, rows)
            paths += rows.paths
            batch.clear()
            count.show(d.id, null, paths.size)
        }
        val anyCase = if (root == null) emptyMap() else listed.associateBy { it.lowercase() }
        val result = walk { all ->
            val videos = if (root == null) all else {
                // The index can have it with other capitals. One film is enough, unless both are really there.
                val names = all.mapTo(HashSet()) { it.path }
                all.filter { v -> anyCase[v.path.lowercase()].let { it == null || it == v.path || it in names } }.also { rename(it, known, paths) }
            }
            batch += videos.filter { it.path !in paths && it.path !in listed && isFilm(it) }
            // The first ones at once, so there is something to look at.
            if (batch.size >= 40 || paths.size < 12) write()
        }
        write()
        // Only who has seen the whole drive can say what is on it.
        val whole = result.complete && wholeDrive
        if (whole) seen[d.id] = result.files else seen -= d.id
        // A drive the app reads itself is no closed one, also when a part of it cannot be read.
        if (whole || paths.isNotEmpty() || root != null) closed -= d.id else closed += d.id
        return result
    }

    private suspend fun known(volumeId: String): MutableMap<String, VideoView> =
        database.videos().observe(volumeId).first().associateByTo(LinkedHashMap()) { it.path }

    private class Merged(val changed: List<VideoRow>, val paths: Set<String>)

    private fun merge(d: Drive, found: List<FoundVideo>, known: Map<String, VideoView>): Merged {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val rows = found.map { it.toRow(d.id, known[it.path], locale) }
        return Merged(rows.filter { it.differsFrom(known[it.path]) }, found.mapTo(HashSet()) { it.path })
    }

    /** What was seen is there, however the rest of this look ends. */
    private suspend fun save(volumeId: String, rows: Merged) {
        save(volumeId, rows.changed)
        hidden.seen(volumeId, rows.paths)
    }

    private suspend fun save(volumeId: String, rows: List<VideoRow>) {
        for (part in rows.chunked(200)) {
            currentCoroutineContext().ensureActive()
            store.upsert(volumeId, part, removeMissing = false)
        }
    }

    private fun ids() = drives.mounted.value.orEmpty().mapTo(HashSet()) { it.id }
    private fun isIn(volumeId: String) = volumeId in ids()

    // ---- Files that are perhaps not films

    private val doubtful = ConcurrentHashMap<String, List<FoundVideo>>()
    private val verdicts = ConcurrentHashMap<String, Boolean>()
    private val fileIds = AtomicLong()

    /** Null when only the file itself can tell. */
    private fun isFilm(volumeId: String, v: FoundVideo, known: Map<String, VideoView>): Boolean? = when {
        !isDoubtful(v.path.substringAfterLast('/')) -> true
        // Android has been inside and found out how long it is.
        v.durationMs > 0 -> true
        v.sizeBytes in 1 until TOO_SMALL_FOR_A_FILM -> false
        known[v.path]?.let { it.sizeBytes == v.sizeBytes && it.modifiedAt == v.modifiedAt } == true -> true
        else -> verdicts[v.stamp(volumeId)]
    }

    /** Looks at how the doubtful files start, and adds the films among them. False when it was broken off. */
    private suspend fun sortOut(d: Drive, count: Count, newer: () -> Boolean): Boolean {
        val waiting = doubtful[d.id].orEmpty().filter { it.stamp(d.id) !in unreadable }
        if (waiting.isEmpty()) return true
        val known = known(d.id)
        waiting.forEachIndexed { i, v ->
            if (i > 0 && newer()) return false
            count.show(d.id, null)
            // Not in the library yet, so it has no number of its own to be shut by.
            val id = -1 - fileIds.incrementAndGet()
            val film = files.readInTime(scope, id, patience.readFilmMs, onLate = { unreadable += v.stamp(d.id) }) {
                files.open(d.id, id) { hold -> Head(heads.read(v.uri, HEAD_BYTES, hold)) }.use { it.file.bytes }
            }?.takeIf { it.isNotEmpty() }?.let(::startsLikeAFilm)
            currentCoroutineContext().ensureActive()
            // An error says nothing. The next scan tries again.
            if (film == null) return@forEachIndexed
            verdicts[v.stamp(d.id)] = film
            if (film) save(d.id, merge(d, listOf(v), known))
        }
        return true
    }

    private class Head(val bytes: ByteArray) : Closeable {
        override fun close() = Unit
    }

    /** Length and size of films Android knows nothing about, which is common for mkv and webm. */
    private suspend fun fillIn(d: Drive, allowed: VideoAccess, count: Count, newer: () -> Boolean): Outcome {
        val all = known(d.id).values.filter { !hidden.isHidden(d.id, it.path) && (allowed != VideoAccess.NONE || it.fromFolder) }
        val empty = all.filter { (it.durationMs <= 0 || it.width <= 0) && it.stamp !in unreadable }
        val ready = all.size - empty.size
        empty.forEachIndexed { i, film ->
            // At least one each time, so it gets done even on a unit that never rests.
            if (i > 0 && newer()) return Outcome.FINE
            count.show(d.id, (ready + i).toFloat() / all.size)
            val info = look(film)
            if (info == null) {
                currentCoroutineContext().ensureActive()
                unreadable += film.stamp
            } else {
                save(
                    d.id,
                    listOf(
                        film.toRow().copy(
                            durationMs = info.first.takeIf { it > 0 } ?: film.durationMs,
                            width = info.second.takeIf { it > 0 } ?: film.width,
                            height = info.third.takeIf { it > 0 } ?: film.height,
                        ),
                    ),
                )
                if (info.first <= 0 || info.second <= 0) unreadable += film.stamp
            }
        }
        return Outcome.FINE
    }

    private suspend fun look(film: VideoView): Triple<Long, Int, Int>? =
        files.readInTime(scope, film.id, patience.readFilmMs) {
            files.open(film.volumeId, film.id) { hold -> readers.open(film.uri, hold) }
                .use { Triple(it.file.durationMs, it.file.width, it.file.height) }
        }

    // ---- Folders the viewer opened

    private fun foldersAsked(): Set<String> = notes.getStringSet(ASKED, null).orEmpty()
    private fun noteAsked(volumeId: String, asked: Boolean) =
        notes.edit { putStringSet(ASKED, if (asked) foldersAsked() + volumeId else foldersAsked() - volumeId) }

    private suspend fun usableFolders(): Map<String, PickedFolder> {
        val allowed = resolver.persistedUriPermissions.filter { it.isReadPermission }.mapTo(HashSet()) { it.uri.toString() }
        val usable = HashMap<String, PickedFolder>()
        for (grant in dao.grants()) {
            val folder = pickedFolder(grant.treeUri.toUri())
            if (grant.treeUri in allowed && folder != null) {
                usable[grant.volumeId] = folder
            } else {
                // Taken back in the system settings. Then it is right to ask again.
                dao.removeGrant(grant.treeUri)
                noteAsked(grant.volumeId, false)
            }
        }
        folders.value = usable.keys.toSet()
        return usable
    }

    override fun folderRequest(volumeId: String): Intent? {
        if (volumeId == BUILT_IN) return null
        // Android 10: a folder is only of use where the app cannot read the drive itself.
        if (Build.VERSION.SDK_INT == 29 && access.value == VideoAccess.ALL && listable[volumeId] != false) return null
        val drive = drives.mounted.value.orEmpty().find { it.id == volumeId } ?: return null
        return drive.storage.createOpenDocumentTreeIntent().takeIf { context.hasPicker(it) }
    }

    override suspend fun useFolder(volumeId: String, folder: Uri?): FolderAnswer = withContext(Dispatchers.IO) {
        val picked = folder?.let(::pickedFolder)
        val answer = when {
            folder == null -> FolderAnswer.CANCELLED
            picked == null || picked.volumeId != volumeId -> return@withContext FolderAnswer.OTHER_DRIVE
            !keep(folder) -> FolderAnswer.FAILED
            else -> {
                database.withTransaction {
                    dao.grants().filter { it.volumeId == volumeId }.forEach { dao.removeGrant(it.treeUri) }
                    dao.saveGrant(FolderGrantRow(folder.toString(), volumeId, System.currentTimeMillis()))
                }
                folders.update { it.orEmpty() + volumeId }
                FolderAnswer.SAVED
            }
        }
        noteAsked(volumeId, true)
        if ((scan.value as? ScanState.NeedsFolder)?.volume?.id == volumeId) {
            scan.value = if (access.value == VideoAccess.NONE) ScanState.NeedsPermission else ScanState.Done
        }
        aloud = true
        ask()
        answer
    }

    private fun keep(folder: Uri): Boolean {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        for (flags in listOf(read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION, read)) {
            try {
                resolver.takePersistableUriPermission(folder, flags)
                return true
            } catch (_: SecurityException) {
                // A drive that is write-protected still gives reading.
            }
        }
        return false
    }

    // ---- Delete

    /**
     * The file of a film about to be deleted. [seen]: it was there before. Else "not there" afterwards proves nothing.
     * [listed]: Android showed it to us. One that is not among the chosen videos any more is not to be held on to.
     */
    private class Target(val file: File?, var listed: Boolean) {
        val seen = file?.isThere() == true
    }

    /** A film whose delete is running or did not work. */
    private class Undeleted(val id: Long, val volumeId: String, val path: String, val file: File)

    /** By drive and path. Android can drop these from its list with the file still there. They stay in ours. */
    private val undeleted = ConcurrentHashMap<String, Undeleted>()

    private fun holdOn(film: VideoView, target: Target) {
        if (!target.seen || !target.listed) return
        undeleted["${film.volumeId}/${film.path}"] = Undeleted(film.id, film.volumeId, film.path, target.file!!)
    }

    private fun letGo(film: VideoView) {
        undeleted -= "${film.volumeId}/${film.path}"
    }

    private fun isHeld(film: VideoView): Boolean {
        val held = undeleted["${film.volumeId}/${film.path}"] ?: return false
        if (held.file.isThere() != false || !drives.isInNow(film.volumeId)) return true
        undeleted.remove("${film.volumeId}/${film.path}", held)
        return false
    }

    override suspend fun delete(id: Long): DeleteResult = withContext(Dispatchers.IO + NonCancellable) {
        // To the end, also when the page that asked is gone.
        val film = database.videos().find(id) ?: return@withContext DeleteResult.NotThere
        // Good for one answer, whatever becomes of it. Whoever says no has to be asked again.
        val agreed = consented.remove(id)
        if (!drives.isInNow(film.volumeId)) return@withContext DeleteResult.Failed
        // Android 10 would only drop the film from its list.
        if (Build.VERSION.SDK_INT == 29 && drives.isReadOnly(film.volumeId)) return@withContext DeleteResult.Failed
        files.closeVideo(id)
        val target = agreed ?: Target(
            fileOf(film), access.value != VideoAccess.SELECTED || film.fromFolder || exists(film.uri.toUri()) == true,
        )
        holdOn(film, target)
        var said = tryDelete(film, film.uri.toUri(), target, agreed != null)
        var result = believeTheFile(film, target, said)
        if (result == null) {
            said = lookFor(film, target)
            result = believeTheFile(film, target, said) ?: DeleteResult.Failed
        }
        when (result) {
            DeleteResult.Deleted -> {
                erased += erasedKey(film.volumeId, film.path)
                store.remove(id)
                hidden.seen(film.volumeId, listOf(film.path))
                letGo(film)
                // Else the next scan brings it back. Of a file the index can have a row that nobody sees.
                // And one that was seen (divx) can outlive its file, and would bring the film back at the next start.
                val rowIsLeft = !film.fromFolder && (said != DeleteResult.Deleted || exists(film.uri.toUri()) == true)
                if (film.fromFile || rowIsLeft) target.file?.let { listAgain(it) }
                drives.refresh()
            }
            DeleteResult.Failed -> if (target.file?.isThere() == true) {
                holdOn(film, target)
                // A scan can have been quicker.
                if (target.listed) hidden.seen(film.volumeId, listOf(film.path))
                if (film.fromFile || !film.fromFolder && exists(film.uri.toUri()) == false) listAgain(target.file)
            }
            // Still held: from 30 on Android deletes before it tells us.
            is DeleteResult.NeedsConsent -> Unit
            DeleteResult.NeedsPermission, DeleteResult.NotThere -> letGo(film)
        }
        hidden.save()
        result
    }

    override fun keep(id: Long) {
        consented -= id
        undeleted.values.removeIf { it.id == id }
    }

    private fun fileOf(film: VideoView): File? {
        if (film.fromFile) return film.uri.toUri().path?.let(::File)
        val listed = if (film.fromFolder) null else placeOf(film.uri.toUri())?.takeIf { it.isOf(film) }?.full?.let(::File)
        // Dropped from Android's list by the last try, its place is known from then.
        return listed ?: undeleted["${film.volumeId}/${film.path}"]?.file
            ?: drives.mounted.value.orEmpty().find { it.id == film.volumeId }?.let(fileWalker::root)?.let { File(it, film.path) }
    }

    /** What Android says of a delete is not always so. Null, "nothing at that address", stays unless the file is gone. */
    private suspend fun believeTheFile(film: VideoView, target: Target, said: DeleteResult?): DeleteResult? {
        if (said is DeleteResult.NeedsConsent || said == DeleteResult.NeedsPermission) return said
        var there = target.file?.isThere()
        if (said == DeleteResult.Deleted) {
            // Android can show a file for a moment after it is gone.
            val until = now() + patience.goneMs
            while (there == true && now() < until) {
                delay(50)
                there = target.file?.isThere()
            }
        }
        // On a drive that is out, no file is there.
        if (!drives.isInNow(film.volumeId)) return DeleteResult.Failed
        return when (there) {
            true -> if (said == null) null else DeleteResult.Failed
            false -> if (target.seen) DeleteResult.Deleted else said
            null -> if (target.seen && said == DeleteResult.Deleted) DeleteResult.Failed else said
        }
    }

    /** Has Android look at this file again and put its list right. Nobody waits for it. */
    private fun listAgain(file: File) = scope.launch {
        withTimeoutOrNull(patience.listAgainMs) {
            suspendCancellableCoroutine { done ->
                MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, _ -> if (done.isActive) done.resume(Unit) }
            }
        }
        ask()
    }

    /** Null when there is nothing at that address, which does not say that the film is gone. */
    private fun tryDelete(film: VideoView, uri: Uri, target: Target, agreed: Boolean): DeleteResult? = try {
        when {
            uri.scheme == ContentResolver.SCHEME_FILE -> deleteFile(film.volumeId, File(uri.path.orEmpty()))
            uri.authority == DRIVES_AUTHORITY -> deleteDocument(uri)
            else -> deleteIndexed(film, uri, target, agreed)
        }
    } catch (_: RuntimeException) {
        DeleteResult.Failed
    }

    /** The index can have been made anew, and then the film has another address. */
    private suspend fun lookFor(film: VideoView, target: Target): DeleteResult {
        val drive = drives.mounted.value.orEmpty().find { it.id == film.volumeId } ?: return DeleteResult.Failed
        val listed = if (access.value == VideoAccess.NONE) null else index.videos(film.volumeId)?.videos
        val found = listed?.find { it.path == film.path }
        if (found != null) {
            save(film.volumeId, merge(drive, listOf(found), mapOf(film.path to film)))
            target.listed = true
            holdOn(film, target)
            return tryDelete(film, found.uri.toUri(), target, agreed = false) ?: DeleteResult.Failed
        }
        // Not listed, and there all the same.
        if (target.file?.isThere() == true) return DeleteResult.Failed
        val folder = usableFolders()[film.volumeId]?.takeIf { it.holds(film.path) }
        val wasRead = when {
            folder != null -> walker.hasAnything(folder)
            film.fromFile -> fileWalker.root(drive)?.let { fileWalker.hasAnything(drive.id, it) } == true
            access.value == VideoAccess.ALL && !film.fromFolder -> !listed.isNullOrEmpty() && !systemIsReading(drive)
            else -> false
        }
        if (!wasRead || !drives.isInNow(film.volumeId)) return DeleteResult.Failed
        erased += erasedKey(film.volumeId, film.path)
        hidden.hide(film.volumeId, listOf(film.path))
        return DeleteResult.NotThere
    }

    private fun deleteDocument(uri: Uri): DeleteResult? {
        // The address is a place. A folder that took the name of the film would go with everything in it.
        val kind = try {
            resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else return null }
        } catch (_: SecurityException) {
            return DeleteResult.Failed
        } catch (_: RuntimeException) {
            // Also how Android says that nothing is there.
            return null
        }
        if (kind == null || kind == DocumentsContract.Document.MIME_TYPE_DIR) return DeleteResult.Failed
        val done = try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (_: FileNotFoundException) {
            return null
        }
        return if (done) DeleteResult.Deleted else DeleteResult.Failed
    }

    private fun mayWrite() =
        context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    /** Android 10: a film its index does not show. */
    private fun deleteFile(volumeId: String, file: File): DeleteResult? = when (file.isThere()) {
        null -> DeleteResult.Failed
        false -> null
        true -> when {
            // A folder with the name of the film.
            !file.isFile -> DeleteResult.Failed
            !mayWrite() -> DeleteResult.NeedsPermission
            fileWalker.delete(file) || deleteAsVideo(volumeId, file) -> DeleteResult.Deleted
            else -> DeleteResult.Failed
        }
    }

    /**
     * On SD cards and USB drives Android 10 lets no app delete a file, but it does so itself when a video leaves its
     * index. So the file is put there as a video, and taken out again.
     */
    private fun deleteAsVideo(volumeId: String, file: File): Boolean {
        val videos = MediaStore.Video.Media.getContentUri(volumeId)
        fun addRow(path: String): Uri? = try {
            resolver.insert(
                videos,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DATA, path)
                    // Android goes by this and not by the ending. As anything but a video the file would stay.
                    put(MediaStore.MediaColumns.MIME_TYPE, "video/mpeg")
                },
            )
        } catch (_: RuntimeException) {
            null
        }
        // Each path can be there once. Of some kinds (vob, divx) Android keeps a row it shows nobody; then the same place
        // written in another way will do.
        var path = file.path
        val row = addRow(path) ?: run {
            path = "${file.parent}/./${file.name}"
            addRow(path)
        } ?: return false
        // A second time if need be: our row must not stay.
        repeat(2) {
            try {
                if (deleteRow(row, path)) return true
            } catch (_: RuntimeException) {
                // As above.
            }
        }
        return false
    }

    private fun deleteIndexed(film: VideoView, uri: Uri, target: Target, agreed: Boolean): DeleteResult? {
        // From 30 on Android deletes the file itself once the viewer agrees. When asked again it is gone.
        when (exists(uri)) {
            null -> return DeleteResult.Failed
            false -> return if (agreed) DeleteResult.Deleted else null
            true -> Unit
        }
        // Android can make its index anew, and give the number of this film to another file. That one must not be deleted in
        // its place, so without a word on where the file is nothing is deleted either.
        val place = placeOf(uri) ?: return DeleteResult.Failed
        if (!place.isOf(film)) return null
        if (Build.VERSION.SDK_INT >= 30) {
            consented[film.id] = target
            return DeleteResult.NeedsConsent(MediaStore.createDeleteRequest(resolver, listOf(uri)).intentSender)
        }
        // Without it Android 10 asks for each file, and after a yes drops the film from its list and leaves the file.
        if (!mayWrite()) return DeleteResult.NeedsPermission
        return try {
            val said = deleteRow(uri, place.full)
            val file = target.file
            when {
                // Of a kind Android does not take for a film (vob, divx) only the row goes, if that.
                file != null && !isVideo(uri) && file.isThere() == true -> deleteFile(film.volumeId, file) ?: DeleteResult.Deleted
                said -> DeleteResult.Deleted
                else -> DeleteResult.Failed
            }
        } catch (e: RecoverableSecurityException) {
            // A unit that asks for each file all the same.
            DeleteResult.NeedsConsent(e.userAction.actionIntent.intentSender)
        }
    }

    /** Where Android says the file of a row is: on its drive, and in full. */
    private class Place(val path: String, val full: String?)

    /** Null when it does not say. */
    private fun placeOf(uri: Uri): Place? = try {
        val columns = arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.Video.Media.DATA)
        resolver.query(uri, columns, null, null, null)?.use {
            if (!it.moveToFirst()) return null
            val (folder, name, full) = List(3) { i -> it.getString(i) }
            // A name without its folder can be that of another file.
            val path = if (folder != null && name != null) pathOnDrive(folder, name, null) else pathOnDrive(null, null, full)
            path?.let { Place(path, full) }
        }
    } catch (_: RuntimeException) {
        null
    }

    private fun Place.isOf(film: VideoView) = path.equals(film.path, ignoreCase = true) &&
        (full?.let { volumeOf(Uri.fromFile(File(it))) } ?: film.volumeId) == film.volumeId

    /** Only while the row is still that of this file, which Android looks at in the same step. */
    private fun deleteRow(uri: Uri, full: String?): Boolean =
        if (full == null) resolver.delete(uri, null, null) > 0
        else resolver.delete(uri, "${MediaStore.Video.Media.DATA} = ?", arrayOf(full)) > 0

    private fun isVideo(uri: Uri) = "video" in uri.pathSegments

    /** Null when Android will not say. */
    private fun exists(uri: Uri): Boolean? {
        if (access.value == VideoAccess.NONE) return null
        return try {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() }
        } catch (_: RuntimeException) {
            null
        }
    }

    private companion object {
        const val ASKED = "folder_asked"
        const val NEVER = Long.MAX_VALUE
    }
}

private const val FILE = "file:"

/** Null when it cannot be told, as on a drive with read errors. */
internal fun File.isThere(): Boolean? = try {
    Files.readAttributes(toPath(), BasicFileAttributes::class.java)
    true
} catch (_: NoSuchFileException) {
    false
} catch (_: IOException) {
    null
} catch (_: RuntimeException) {
    null
}

private val VideoView.fromFolder get() = uri.startsWith("content://$DRIVES_AUTHORITY/")

/** Found by the app's own walk, which there is on Android 10 only. */
private val VideoView.fromFile get() = Build.VERSION.SDK_INT == 29 && uri.startsWith(FILE)
private fun FoundVideo.stamp(volumeId: String) = "$volumeId/$path/$sizeBytes/$modifiedAt"
private val VideoView.stamp get() = "$volumeId/$path/$sizeBytes/$modifiedAt"

private fun FoundVideo.toRow(volumeId: String, known: VideoView?, locale: Locale): VideoRow {
    val fileName = path.substringAfterLast('/')
    val title = filmTitle(fileName, locale)
    // What was read from the file itself stays while the file is the same.
    val same = known != null && known.sizeBytes == sizeBytes && known.modifiedAt == modifiedAt
    return VideoRow(
        volumeId = volumeId, path = path, uri = uri, title = title.text, fileName = fileName,
        folder = path.substringBeforeLast('/', "").ifEmpty { null },
        durationMs = if (durationMs <= 0 && same) known.durationMs else durationMs,
        width = if (width <= 0 && same) known.width else width,
        height = if (height <= 0 && same) known.height else height,
        sizeBytes = sizeBytes, addedAt = addedAt, modifiedAt = modifiedAt, fromCamera = title.fromCamera,
        subtitleLanguages = emptyList(),
    )
}

private fun VideoRow.differsFrom(known: VideoView?) = known == null || uri != known.uri || title != known.title ||
    folder != known.folder || durationMs != known.durationMs || width != known.width || height != known.height ||
    sizeBytes != known.sizeBytes || addedAt != known.addedAt || modifiedAt != known.modifiedAt || fromCamera != known.fromCamera

private fun VideoView.toRow() = VideoRow(
    0, volumeId, path, uri, title, fileName, folder, durationMs, width, height, sizeBytes, addedAt, modifiedAt, fromCamera,
    subtitleLanguages,
)
