package app.showtime.library

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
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
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
)

/**
 * The drives, what is on them, and the search for videos.
 *
 * Android's index is read where there is one; a drive it leaves out is read through a folder the viewer opens once.
 * One scan runs at a time. Whatever changes meanwhile leads to one more.
 */
class RealLibrary(
    private val context: Context,
    private val scope: CoroutineScope,
    private val database: ShowtimeDatabase,
    private val store: VideoStore,
    private val files: OpenFiles,
    private val readers: FilmReaders = SystemFilmReaders(context.contentResolver),
    private val patience: Patience = Patience(),
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val onLeaving: (String) -> Unit = {},
) : LibraryRepository {
    private val resolver: ContentResolver = context.contentResolver
    private val index = SystemIndex(resolver)
    private val walker = FolderWalk(resolver)
    private val dao = database.volumes()
    private val notes = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val drives = Drives(context, scope, now, ::left) { finished -> if (finished) ask() }

    override val volumes: StateFlow<List<Volume>> = combine(dao.observe(), dao.observeCounts()) { rows, counts ->
        val count = counts.associate { it.volumeId to it.count }
        rows.map { Volume(it.id, it.kind, it.mounted, it.totalBytes, it.usedBytes, count[it.id] ?: 0, it.lastSeenAt) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val scan = MutableStateFlow<ScanState>(ScanState.Idle)
    override val access = MutableStateFlow(context.videoAccess())

    /** True once the drives that are in have been counted, so nothing looks plugged in that is not. */
    val drivesKnown = MutableStateFlow(false)

    private val seen = ConcurrentHashMap<String, Int>()
    private val unreadable = ConcurrentHashMap.newKeySet<String>()
    private val readBefore = ConcurrentHashMap.newKeySet<String>()
    private val consented = ConcurrentHashMap.newKeySet<Long>()
    @Volatile private var aloud = true
    private val asked = MutableStateFlow(0L)
    private val answered = MutableStateFlow(0L)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var reading: Pair<String, Job>? = null

    override fun videos(volumeId: String?) = store.observe(volumeId)
    override fun filesSeen(volumeId: String): Int? = seen[volumeId]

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
                try {
                    scanAll()
                } catch (e: CancellationException) {
                    if (!isActive) throw e
                } catch (_: RuntimeException) {
                    // A database or provider that failed once. The next change tries again.
                    scan.value = ScanState.Done
                } finally {
                    answered.value = upTo
                }
            }
        }
        drives.start()
    }

    private suspend fun remember(list: List<Drive>) {
        list.forEach { files.back(it.id) }
        database.withTransaction {
            val at = System.currentTimeMillis()
            for (d in list) dao.upsert(VolumeRow(d.id, d.kind, true, d.totalBytes, d.usedBytes, at))
            dao.setMounted(list.map { it.id })
        }
    }

    /** On a background thread, at the first sign that a drive goes. */
    private fun left(volumeId: String) {
        files.close(volumeId)
        reading?.takeIf { it.first == volumeId }?.second?.cancel()
        seen -= volumeId
        readBefore -= volumeId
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
        ask()
    }

    fun onBackground() = resolver.unregisterContentObserver(changes)

    override fun checkAccess() {
        val before = access.value
        access.value = context.videoAccess()
        if (access.value != before) {
            aloud = true
            ask()
        }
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
        val mine = ask()
        answered.first { it >= mine }
    }

    // ---- The scan

    private enum class Outcome { FINE, NOTHING_LISTED, GONE }

    private suspend fun scanAll() {
        val list = drives.mounted.value ?: return
        val allowed = context.videoAccess().also { access.value = it }
        val folders = usableFolders()
        // A look at drives that were read before changes nothing on screen.
        val count = Count(quietly = !aloud && list.all { it.id in readBefore } && scan.value !is ScanState.Reading)
        aloud = false
        val unlisted = ArrayList<Drive>()
        // First what can be read at once, then wait for Android to get to the drives it shows nothing of yet.
        for (d in list) if (read(d, allowed, folders[d.id], count, wait = false) == Outcome.NOTHING_LISTED) unlisted += d
        val needFolder = ArrayList<Drive>()
        for (d in unlisted) if (read(d, allowed, folders[d.id], count, wait = true) == Outcome.NOTHING_LISTED) needFolder += d
        val question = needFolder.firstOrNull { it.id !in foldersAsked() && folderRequest(it.id) != null }
        scan.value = when {
            question != null && isIn(question.id) -> ScanState.NeedsFolder(
                volumes.value.find { it.id == question.id }
                    ?: Volume(question.id, question.kind, true, question.totalBytes, question.usedBytes, 0),
            )
            allowed == VideoAccess.NONE -> ScanState.NeedsPermission
            else -> ScanState.Done
        }
        readBefore.retainAll(ids())
        if (allowed != VideoAccess.NONE) readBefore += list.map { it.id }
    }

    /** What the Reading screen shows. */
    private inner class Count(private val quietly: Boolean) {
        var found = 0
        fun show(volumeId: String, fraction: Float?, here: Int = 0) {
            if (!quietly) scan.value = ScanState.Reading(found + here, fraction, volumeId)
        }
    }

    /** Reads one drive in a job of its own, which ends when the drive is pulled out. */
    private suspend fun read(d: Drive, allowed: VideoAccess, folder: PickedFolder?, count: Count, wait: Boolean): Outcome =
        supervisorScope {
            val work = async(start = kotlinx.coroutines.CoroutineStart.LAZY) { readDrive(d, allowed, folder, count, wait) }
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

    private suspend fun readDrive(d: Drive, allowed: VideoAccess, folder: PickedFolder?, count: Count, wait: Boolean): Outcome {
        if (allowed == VideoAccess.NONE) {
            if (folder != null) readFolder(d, folder, count)
            return Outcome.FINE
        }
        count.show(d.id, null)
        val waited = !wait || waitForSystem(d, count)
        val busyBefore = systemIsReading(d)
        val listed = index.videos(d.id)
        if (listed.isNullOrEmpty() && folder != null) {
            readFolder(d, folder, count)
            return Outcome.FINE
        }
        val known = known(d.id)
        // Films that came from a folder say nothing about the index. Their folder was taken back.
        val neverListed = known.values.all { it.uri.startsWith("content://$DRIVES_AUTHORITY/") }
        if (listed.isNullOrEmpty() && neverListed && allowed == VideoAccess.ALL && d.id != BUILT_IN) {
            if (!wait) return Outcome.NOTHING_LISTED
            // Still busy after all that time, or another drive came in: say nothing, there will be one more scan.
            if (!waited || systemIsReading(d)) return Outcome.FINE
            return if (drives.systemHasRead(d.id) || index.knowsAnyFile(d.id)) Outcome.FINE else Outcome.NOTHING_LISTED
        }
        if (listed == null) return Outcome.FINE

        val rows = merge(d, listed, known)
        save(d.id, rows.changed)
        val settled = !busyBefore && !systemIsReading(d)
        // Nothing at all where there was something looks like a unit that has not started reading yet.
        val believable = listed.isNotEmpty() || d.id == BUILT_IN || drives.systemHasRead(d.id) || index.knowsAnyFile(d.id)
        val quiet = drives.systemHasRead(d.id) || now() - d.since >= patience.trustMs
        // With a few chosen videos only, the others are still there; we just may not see them.
        if (allowed == VideoAccess.ALL && settled && believable) {
            if (quiet) dropMissing(d, rows.paths) { true } else laterAgain(d)
        }
        fillIn(d, count, listed.size)
        count.found += listed.size
        return Outcome.FINE
    }

    private var again: Job? = null

    /** Too soon after the drive came in to believe that films are gone. Look once more when it is not. */
    private fun laterAgain(d: Drive) {
        again?.cancel()
        again = scope.launch {
            delay((patience.trustMs - (now() - d.since)).coerceAtLeast(0) + 50)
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
            if (!index.videos(d.id).isNullOrEmpty()) return true
        }
    }

    private suspend fun readFolder(d: Drive, folder: PickedFolder, count: Count) {
        count.show(d.id, null)
        val known = known(d.id)
        val paths = HashSet<String>()
        val batch = ArrayList<FoundVideo>()
        suspend fun write() {
            val rows = merge(d, batch, known)
            save(d.id, rows.changed)
            paths += rows.paths
            batch.clear()
            count.show(d.id, null, paths.size)
        }
        val walk = walker.walk(folder) { videos ->
            batch += videos
            // The first ones at once, so there is something to look at.
            if (batch.size >= 40 || paths.size < 12) write()
        }
        write()
        seen[d.id] = walk.files
        if (walk.complete) dropMissing(d, paths, folder::holds)
        fillIn(d, count, paths.size)
        count.found += paths.size
    }

    private suspend fun known(volumeId: String): Map<String, VideoView> =
        database.videos().observe(volumeId).first().associateBy { it.path }

    private class Merged(val changed: List<VideoRow>, val paths: Set<String>)

    private fun merge(d: Drive, found: List<FoundVideo>, known: Map<String, VideoView>): Merged {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val rows = found.map { it.toRow(d.id, known[it.path], locale) }
        return Merged(rows.filter { it.differsFrom(known[it.path]) }, found.mapTo(HashSet()) { it.path })
    }

    private suspend fun save(volumeId: String, rows: List<VideoRow>) {
        for (part in rows.chunked(200)) {
            currentCoroutineContext().ensureActive()
            store.upsert(volumeId, part, removeMissing = false)
        }
    }

    private suspend fun dropMissing(d: Drive, paths: Set<String>, inside: (String) -> Boolean) {
        currentCoroutineContext().ensureActive()
        if (!isIn(d.id)) return
        val gone = database.videos().paths(d.id).filter { it.path !in paths && inside(it.path) }
        if (gone.isNotEmpty()) database.withTransaction { gone.forEach { store.remove(it.id) } }
    }

    private fun ids() = drives.mounted.value.orEmpty().mapTo(HashSet()) { it.id }
    private fun isIn(volumeId: String) = volumeId in ids()

    /** Length and size of films Android knows nothing about, which is common for mkv and webm. */
    private suspend fun fillIn(d: Drive, count: Count, total: Int) {
        val empty = known(d.id).values.filter { (it.durationMs <= 0 || it.width <= 0) && it.stamp !in unreadable }
        val ready = (total - empty.size).coerceAtLeast(0)
        empty.forEachIndexed { i, film ->
            count.show(d.id, ((ready + i).toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f), total)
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
    }

    private suspend fun look(film: VideoView): Triple<Long, Int, Int>? {
        // Not a child of the scan: reading cannot be interrupted, and a film that hangs must not hold up the rest.
        val work = scope.async(Dispatchers.IO) {
            try {
                files.open(film.volumeId, film.id) { readers.open(film.uri) }
                    .use { Triple(it.file.durationMs, it.file.width, it.file.height) }
            } catch (_: IOException) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }
        val answer = withTimeoutOrNull(patience.readFilmMs) { work.await() }
        if (!work.isCompleted) {
            work.cancel()
            files.closeVideo(film.id)
        }
        return answer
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
        return usable
    }

    override fun folderRequest(volumeId: String): Intent? {
        if (volumeId == BUILT_IN) return null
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

    override suspend fun delete(id: Long): DeleteResult = withContext(Dispatchers.IO) {
        val film = store.find(id) ?: return@withContext DeleteResult.Deleted
        if (!isIn(film.volumeId)) return@withContext DeleteResult.Failed
        files.closeVideo(id)
        val uri = film.uri.toUri()
        val result = try {
            if (uri.authority == DRIVES_AUTHORITY) deleteDocument(uri) else deleteIndexed(id, uri)
        } catch (_: RuntimeException) {
            DeleteResult.Failed
        }
        if (result == DeleteResult.Deleted) {
            store.remove(id)
            drives.refresh()
        }
        result
    }

    private fun deleteDocument(uri: Uri): DeleteResult {
        val done = try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (_: FileNotFoundException) {
            return DeleteResult.Deleted
        }
        return if (done) DeleteResult.Deleted else DeleteResult.Failed
    }

    private fun deleteIndexed(id: Long, uri: Uri): DeleteResult {
        // From 30 on Android deletes the file itself once the viewer agrees. When asked again it is gone.
        when (exists(uri)) {
            null -> return DeleteResult.Failed
            // With a few chosen videos only, "not there" can also mean "not for you".
            false -> return if (access.value == VideoAccess.ALL || id in consented) DeleteResult.Deleted else DeleteResult.Failed
            true -> Unit
        }
        if (Build.VERSION.SDK_INT >= 30) {
            consented += id
            return DeleteResult.NeedsConsent(MediaStore.createDeleteRequest(resolver, listOf(uri)).intentSender)
        }
        return try {
            val rows = resolver.delete(uri, null, null)
            if (rows > 0 || exists(uri) == false) DeleteResult.Deleted else DeleteResult.Failed
        } catch (e: SecurityException) {
            if (e is RecoverableSecurityException) {
                DeleteResult.NeedsConsent(e.userAction.actionIntent.intentSender)
            } else {
                DeleteResult.Failed
            }
        }
    }

    /** Null when Android will not say. */
    private fun exists(uri: Uri): Boolean? {
        if (access.value == VideoAccess.NONE) return null
        return resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() }
    }

    private companion object {
        const val ASKED = "folder_asked"
    }
}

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
