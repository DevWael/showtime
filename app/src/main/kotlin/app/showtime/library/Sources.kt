package app.showtime.library

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.showtime.core.device.DriveFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** A video file as a scan finds it. Zero for what the system does not know yet. */
data class FoundVideo(
    val path: String,
    val uri: String,
    val durationMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0,
    val addedAt: Long = 0,
    val modifiedAt: Long = 0,
)

/** What the index has of a drive. [whole] is false when only its videos could be asked for, not its other files. */
class Listing(val videos: List<FoundVideo>, val whole: Boolean)

/** What Android's own index holds about a drive. */
class SystemIndex(private val resolver: ContentResolver) {
    /**
     * The videos on a drive, or null when the index cannot say, as for a drive it does not know. Files in the bin or
     * still being written do not come along: that is Android's default.
     *
     * Android goes by the ending to tell what a file is, and knows only some. Others it takes for sound (rm), and may
     * show us until Android 12. Most it lists as "something" (divx, vob, mk3d and more) and hides from us altogether; a
     * folder the viewer opens is the only way to those. Android 10 leaves out even more, see [FileWalk].
     */
    suspend fun videos(volumeId: String): Listing? {
        val all = MediaStore.Video.Media.getContentUri(volumeId)
        val known = arrayOf(MediaStore.Video.Media.DURATION, MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT)
        val videos = list(volumeId, all, known, null) { id, _ -> ContentUris.withAppendedId(all, id).toString() } ?: return null

        val endings = videoEndings.joinToString(" OR ") { "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE '%.$it'" }
        val type = MediaStore.Files.FileColumns.MEDIA_TYPE
        val files = MediaStore.Files.getContentUri(volumeId)
        val others = list(
            volumeId, files, arrayOf(type), "$type != ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO} AND ($endings)",
        ) { id, kind ->
            // Android asks for consent to delete by the address of its kind only.
            val sound = kind == MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toLong()
            ContentUris.withAppendedId(if (sound) MediaStore.Audio.Media.getContentUri(volumeId) else files, id).toString()
        }
        return Listing(videos + others.orEmpty(), whole = others != null)
    }

    /** [more] holds length, width and height, or the kind of file. */
    private suspend fun list(
        volumeId: String, from: Uri, more: Array<String>, where: String?, uriOf: (id: Long, kind: Long) -> String,
    ): List<FoundVideo>? {
        val columns = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.Video.Media.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED,
        ) + more
        val found = ArrayList<FoundVideo>()
        val cursor = query(from, columns, where) ?: return null
        cursor.use { c ->
            val at = columns.map { c.getColumnIndex(it) }
            fun text(i: Int) = if (at[i] < 0 || c.isNull(at[i])) null else c.getString(at[i])
            fun number(i: Int) = if (i >= at.size || at[i] < 0 || c.isNull(at[i])) 0L else c.getLong(at[i])
            while (c.moveToNext()) {
                currentCoroutineContext().ensureActive()
                val path = pathOnDrive(text(2), text(1), text(3)) ?: continue
                if (isOutOfSight(path) || !isVideoFile(path.substringAfterLast('/'), if (where == null) "video/*" else null)) continue
                // A stick is read anew by every car, so "added" only says when it was plugged in there. The file's
                // own date puts new films first, and a folder scan gives the same.
                val modified = number(6) * 1000
                val added = if (volumeId == BUILT_IN) number(5) * 1000 else modified
                val film = where == null
                found += FoundVideo(
                    path, uriOf(number(0), number(7)), if (film) number(7).coerceAtLeast(0) else 0,
                    if (film) number(8).toInt() else 0, if (film) number(9).toInt() else 0, number(4), added, modified,
                )
            }
        }
        return found
    }

    /** True when the index has any file of this drive that we may see, so the unit does read it. */
    fun knowsAnyFile(volumeId: String): Boolean =
        query(MediaStore.Files.getContentUri(volumeId), arrayOf(MediaStore.MediaColumns._ID))?.use { it.moveToFirst() } == true

    /** Android is reading this drive right now. */
    fun isReading(volumeId: String): Boolean =
        query(MediaStore.getMediaScannerUri(), arrayOf(MediaStore.MEDIA_SCANNER_VOLUME))?.use { c ->
            var yes = false
            while (c.moveToNext()) {
                val name = c.getString(0)?.lowercase(Locale.US)
                // "external" means all of them.
                if (name == volumeId || name == MediaStore.VOLUME_EXTERNAL) yes = true
            }
            yes
        } == true

    private fun query(uri: Uri, columns: Array<String>, where: String? = null): Cursor? = try {
        resolver.query(uri, columns, where, null, null)
    } catch (_: RuntimeException) {
        // No such drive, no permission, or the index is being rebuilt.
        null
    }
}

/** "Films/Sintel_4K.webm". Some units leave the folder out; then it is cut from the full path. */
internal fun pathOnDrive(folder: String?, name: String?, full: String?): String? {
    if (folder != null && name != null) {
        val dir = folder.trim('/')
        return if (dir.isEmpty()) name else "$dir/$name"
    }
    val cut = full?.let { Regex("^/storage/(?:emulated/\\d+|[^/]+)/(.+)$").find(it) }?.groupValues?.get(1)
    return cut ?: name
}

/** A folder the viewer opened in the system's picker. */
data class PickedFolder(val tree: Uri, val volumeId: String, val path: String) {
    /** Whether a file on the drive is inside it. */
    fun holds(file: String) = path.isEmpty() || file.startsWith("$path/")
}

internal const val DRIVES_AUTHORITY = "com.android.externalstorage.documents"

/** Reads a picker's answer. Null when it is not a place on a drive, such as a cloud folder. */
fun pickedFolder(tree: Uri): PickedFolder? {
    if (tree.authority != DRIVES_AUTHORITY || !DocumentsContract.isTreeUri(tree)) return null
    val id = DocumentsContract.getTreeDocumentId(tree)
    val root = id.substringBefore(':')
    return PickedFolder(tree, if (root == "primary") BUILT_IN else root.lowercase(Locale.US), id.substringAfter(':', "").trim('/'))
}

/**
 * What was seen on the way through a folder. [complete] is false when a part of it could not be read. [nothing] is true
 * when the folder itself was empty, which is also what a drive shows that is being pulled out. [read]: the folders that
 * were read to the end, where that is known.
 */
data class Walk(val files: Int, val complete: Boolean, val nothing: Boolean, val read: Set<String> = emptySet())

/** A file or folder on the way. [path] is from the root of the drive, and [size] -1 when it is not known. */
private class Child(
    val id: String, val path: String, val name: String, val isFolder: Boolean = false, val mime: String? = null, val size: Long = -1,
    val modified: Long = 0,
)

/**
 * Goes through the folders from [first] on, one at a time. The rules are the same however a drive is read.
 *
 * @param children null for a folder that cannot be read.
 * @param hasAnything whether the first folder still has something in it.
 * @param isGoing the drive is on its way out. Every folder that is read holds it for a moment.
 */
private suspend fun walkThrough(
    first: String, children: suspend (String) -> List<Child>?, uriOf: (Child) -> String, hasAnything: suspend () -> Boolean,
    isGoing: () -> Boolean, onVideos: suspend (List<FoundVideo>) -> Unit,
): Walk {
    val waiting = ArrayDeque(listOf(first))
    val seen = HashSet(waiting)
    var files = 0
    var complete = true
    var nothing: Boolean? = null
    while (waiting.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        val here = if (isGoing()) null else children(waiting.removeFirst())
        if (here == null) {
            complete = false
            if (isGoing()) break
            continue
        }
        if (nothing == null) nothing = here.isEmpty()
        // The owner's wish to keep a folder out of every gallery.
        if (here.any { it.name == NO_MEDIA }) continue
        val videos = ArrayList<FoundVideo>()
        for (child in here) {
            if (isOutOfSight(child.path) || child.path.equals("Android", ignoreCase = true) && child.isFolder) continue
            if (child.isFolder) {
                if (seen.add(child.id)) waiting += child.id
                continue
            }
            files++
            if (child.size != 0L && isVideoFile(child.name, child.mime)) {
                videos += FoundVideo(
                    child.path, uriOf(child), sizeBytes = child.size.coerceAtLeast(0), addedAt = child.modified, modifiedAt = child.modified,
                )
            }
        }
        if (videos.isNotEmpty()) onVideos(videos)
    }
    // Pulled out on the way, every folder after that was empty. Then the first one is now as well.
    if (complete && nothing == false && !hasAnything()) complete = false
    return Walk(files, complete, nothing == true)
}

private const val NO_MEDIA = ".nomedia"

/**
 * Goes through a whole drive by its files. Only Android 10 lets us, with requestLegacyExternalStorage, and only there is
 * it needed: its index drops every film that Android cannot open itself (avi, wmv, rm), and nobody is told.
 */
open class FileWalk(private val files: DriveFiles, private val limitMs: Long = 10_000) {
    // Apart, so that a test can play a drive that will not.
    open fun root(d: Drive): File? = d.storage.root()
    /** Null when it cannot be read. The folder is open meanwhile, and is shut with everything else when the drive goes. */
    open fun list(volumeId: String, folder: File): Array<String>? = try {
        files.open(volumeId) { Files.newDirectoryStream(folder.toPath()) }.whole { all -> all.map { it.fileName.toString() }.toTypedArray() }
    } catch (_: IOException) {
        null
    } catch (_: DirectoryIteratorException) {
        null
    }

    open fun delete(file: File): Boolean = file.delete()

    private val threads = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<Job, String>()

    /** The look at a drive that was given up, and may still hang. */
    private val stuck = ConcurrentHashMap<String, Job>()

    /**
     * Every look at the files of a drive goes through here. A dying drive can hold it for ever, so it has a thread of its own,
     * and is given up when nothing moves for [limitMs]. Null then, and at once as long as it hangs: one is enough.
     * [look] calls `step` between two files. It throws when nobody waits any more.
     */
    private suspend fun <T : Any> ask(volumeId: String, look: (step: () -> Unit) -> T?): T? {
        if (files.isGoing(volumeId) || stuck[volumeId]?.isCompleted == false) return null
        val steps = AtomicInteger()
        // Apart from the work, which can only end when the drive answers.
        val answer = CompletableDeferred<T?>()
        running[answer] = volumeId
        val work = threads.launch {
            try {
                answer.complete(
                    look {
                        answer.ensureActive()
                        check(!files.isGoing(volumeId)) { "The drive is going out" }
                        steps.incrementAndGet()
                    },
                )
            } catch (_: CancellationException) {
                // Nobody waits any more.
            } catch (_: RuntimeException) {
                answer.complete(null)
            }
        }
        try {
            while (true) {
                val before = steps.get()
                if (withTimeoutOrNull(limitMs) { answer.join() } != null) return answer.await()
                if (steps.get() == before) {
                    stuck[volumeId] = work
                    return null
                }
            }
        } catch (_: CancellationException) {
            // The one who asked, or only this look, by [stop]?
            currentCoroutineContext().ensureActive()
            return null
        } finally {
            running -= answer
            answer.cancel()
        }
    }

    /** The drive goes. Whoever waits for it gets null at once, and nothing more of it is read. */
    fun stop(volumeId: String) {
        running.forEach { (answer, drive) -> if (drive == volumeId) answer.cancel() }
        stuck -= volumeId
    }

    private class Listed(val children: List<Child>, val clear: Boolean)

    suspend fun walk(volumeId: String, root: File, onVideos: suspend (List<FoundVideo>) -> Unit): Walk {
        var unclear = false
        val read = HashSet<String>()
        val walk = walkThrough(
            "",
            children = { folder ->
                // An error is null here. No folder stays open.
                val listed = ask(volumeId) { step -> childrenOf(volumeId, root, folder, step) }
                if (listed?.clear == true) read += folder else unclear = true
                listed?.children
            },
            uriOf = { Uri.fromFile(File(root, it.path)).toString() },
            hasAnything = { hasAnything(volumeId, root) },
            isGoing = { files.isGoing(volumeId) },
            onVideos = onVideos,
        )
        return walk.copy(complete = walk.complete && !unclear, read = read)
    }

    private fun childrenOf(volumeId: String, root: File, folder: String, step: () -> Unit): Listed? {
        val names = list(volumeId, if (folder.isEmpty()) root else File(root, folder)) ?: return null
        var clear = true
        val children = names.mapNotNull { name ->
            step()
            val path = if (folder.isEmpty()) name else "$folder/$name"
            // Every look at a file takes time on a slow drive.
            if (isOutOfSight(path)) return@mapNotNull Child(path, path, name)
            try {
                val file = Files.readAttributes(File(root, path).toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                // A link leads to a place that is looked at anyway, or round in circles.
                if (file.isSymbolicLink) null
                else Child(path, path, name, file.isDirectory, null, file.size(), file.lastModifiedTime().toMillis() / 1000 * 1000)
            } catch (_: NoSuchFileException) {
                null
            } catch (_: IOException) {
                clear = false
                null
            } catch (_: InvalidPathException) {
                null
            }
        }
        return Listed(children, clear)
    }

    /** Null when it does not answer. */
    suspend fun canList(volumeId: String, root: File): Boolean? = ask(volumeId) { list(volumeId, root) != null }
    suspend fun hasAnything(volumeId: String, root: File): Boolean = ask(volumeId) { !list(volumeId, root).isNullOrEmpty() } == true

    /** Null when it cannot be told. */
    suspend fun isThere(volumeId: String, file: File): Boolean? = ask(volumeId) { file.isThere() }

    /** Whether the walk leaves this file out though it is there. */
    suspend fun passesBy(volumeId: String, root: File, path: String): Boolean = isOutOfSight(path) || ask(volumeId) {
        File(root, path).length() == 0L ||
            generateSequence(path.substringBeforeLast('/', "")) { if (it.isEmpty()) null else it.substringBeforeLast('/', "") }
                .any { File(File(root, it), NO_MEDIA).exists() }
    } == true
}

/** Goes through a picked folder, for units whose index leaves the drive out. */
class FolderWalk(private val resolver: ContentResolver, private val isGoing: (String) -> Boolean = { false }) {
    suspend fun walk(folder: PickedFolder, onVideos: suspend (List<FoundVideo>) -> Unit): Walk = walkThrough(
        DocumentsContract.getTreeDocumentId(folder.tree),
        children = { children(folder.tree, it) },
        uriOf = { DocumentsContract.buildDocumentUriUsingTree(folder.tree, it.id).toString() },
        hasAnything = { hasAnything(folder) },
        isGoing = { isGoing(folder.volumeId) },
        onVideos = onVideos,
    )

    fun hasAnything(folder: PickedFolder) = !children(folder.tree, DocumentsContract.getTreeDocumentId(folder.tree)).isNullOrEmpty()

    /** The folder itself, whatever is in it. */
    fun isThere(folder: PickedFolder): Boolean = try {
        val self = DocumentsContract.buildDocumentUriUsingTree(folder.tree, DocumentsContract.getTreeDocumentId(folder.tree))
        resolver.query(self, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } == true
    } catch (_: RuntimeException) {
        false
    }

    private fun children(tree: Uri, folderId: String): List<Child>? = try {
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId), columns, null, null, null)?.use { c ->
            val at = columns.map { c.getColumnIndexOrThrow(it) }
            buildList {
                while (c.moveToNext()) {
                    val id = c.getString(at[0]) ?: continue
                    add(
                        Child(
                            id, id.substringAfter(':').trim('/'), c.getString(at[1]) ?: id.substringAfterLast('/'),
                            c.getString(at[2]) == DocumentsContract.Document.MIME_TYPE_DIR, c.getString(at[2]),
                            if (c.isNull(at[3])) -1 else c.getLong(at[3]), if (c.isNull(at[4])) 0 else c.getLong(at[4]) / 1000 * 1000,
                        ),
                    )
                }
            }
        }
    } catch (_: RuntimeException) {
        // Unplugged, or the permission was taken back.
        null
    }
}

/** True when something on this unit really answers the folder picker, and not the stub that says "not available". */
internal fun Context.hasPicker(request: Intent): Boolean {
    val answers = request.resolveActivity(packageManager) ?: return false
    return !answers.packageName.contains("stub", ignoreCase = true) && !answers.className.contains("stub", ignoreCase = true)
}
