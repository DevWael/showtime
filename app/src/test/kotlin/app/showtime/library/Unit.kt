package app.showtime.library

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.app.RemoteAction
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Looper
import android.os.Process
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.showtime.core.data.RoomVideoStore
import app.showtime.core.data.ShowtimeDatabase
import app.showtime.core.device.DriveFiles
import app.showtime.core.model.ScanState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Android's own index of media files, as far as the library asks it. */
class FakeMediaProvider : ContentProvider() {
    class Row(
        val volume: String, val folder: String, val name: String, val values: Map<String, Any?> = emptyMap(), putAs: Int? = null,
        /** Android 10 does show rows of no kind to an app with the old way to files. */
        val seen: Boolean = false,
        /** The number of a row from an index that was made anew. */
        number: Long? = null,
    ) {
        val id = number ?: nextId++

        /** From the ending, by the tables of Android's own source for the version the test runs on. */
        val kind: Int = putAs ?: name.substringAfterLast('.').lowercase().let {
            when {
                it in video || Build.VERSION.SDK_INT >= 30 && it in videoFrom11 -> VIDEO
                it == "rm" -> AUDIO
                else -> NONE
            }
        }

        /** What we may see with the permission for videos: nothing of no kind, and sound until 12. */
        val shown get() = seen || kind == VIDEO || kind == AUDIO && Build.VERSION.SDK_INT < 33
    }

    /** A unit whose index answers for videos only. */
    @Volatile var filesFail = false

    val rows = CopyOnWriteArrayList<Row>()

    /** Drives the index knows. Any other one is an error, as in Android. */
    val volumes = CopyOnWriteArrayList(listOf("external_primary"))
    @Volatile var scanning: String? = null
    @Volatile var queries = 0

    /** Android 10: someone said yes to its question for one file. */
    var allowDelete = false

    /** Android 10: asks for each file, whatever the app may do. */
    var asksAlways = false

    /** The file does not go, and nothing is said of it. */
    var filesStay = false

    /** The file goes, and the answer is that nothing did. */
    var saysNo = false
    var deletes = 0
    var asked = 0

    /** In the last moment before a delete. */
    var beforeDelete: (Row) -> Unit = {}

    /** So many deletes go wrong. */
    var failures = 0

    /** Every path an app put in, in order. */
    val inserted = CopyOnWriteArrayList<String>()

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
        val parts = uri.pathSegments
        if (parts.last() == "media_scanner") {
            return MatrixCursor(columns).apply { if (scanning != null) addRow(arrayOf(scanning)) }
        }
        if (parts[0] !in volumes) throw IllegalArgumentException("Volume ${parts[0]} not found")
        val id = parts.last().toLongOrNull()
        if (parts.size == 3 && parts[1] == "video") queries++
        return MatrixCursor(columns).apply {
            if (parts[1] == "file" && where != null && filesFail) throw IllegalStateException("no such column")
            val endings = where?.let { w -> Regex("'%(\\.\\w+)'").findAll(w).map { it.groupValues[1] }.toList() }
            for (r in rows.filter { it.volume == parts[0] && (id == null || it.id == id) && it.shown }) {
                if (parts[1] == "video" && r.kind != VIDEO || parts[1] == "audio" && r.kind != AUDIO) continue
                if (endings != null && (r.kind == VIDEO || endings.none { r.name.endsWith(it, ignoreCase = true) })) continue
                val all = mapOf(
                    MediaStore.MediaColumns._ID to r.id, MediaStore.MediaColumns.DISPLAY_NAME to r.name,
                    MediaStore.MediaColumns.RELATIVE_PATH to r.folder, MediaStore.MediaColumns.SIZE to 1_000L,
                    "duration" to 60_000L, "width" to 1920, "height" to 1080, "date_added" to 100L, "date_modified" to 200L, "media_type" to r.kind,
                ) + r.values
                addRow(columns!!.map { all[it] })
            }
        }
    }

    override fun delete(uri: Uri, where: String?, args: Array<String>?): Int {
        deletes++
        if (failures-- > 0) throw IllegalStateException("database is locked")
        val mayWrite = context!!.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED && !asksAlways
        if (!allowDelete && !mayWrite) throw RecoverableSecurityException(
            SecurityException("no"), "May it?",
            RemoteAction(Icon.createWithResource(context, android.R.drawable.ic_delete), "ok", "ok", consent()),
        )
        val row = rows.find { it.id == uri.lastPathSegment!!.toLong() } ?: return 0
        beforeDelete(row)
        if (where != null) {
            assertEquals("_data = ?", where)
            if (rows.find { it.id == row.id }?.values?.get("_data") != args!!.single()) return 0
        }
        // On a drive Android 10 leaves such a row, and its file, as they are.
        if (row.kind == NONE && row.seen) return 0
        // As the real one does: a yes to its question is used up before it gets to the file. The row goes all the same.
        // Of a row that is no video, sound or picture to it, it leaves the file.
        if (mayWrite && !filesStay && row.kind != NONE) (row.values["_data"] as String?)?.let { File(it).delete() }
        if (saysNo) return 0
        rows -= row
        return 1
    }

    private fun consent() = PendingIntent.getActivity(context, 0, Intent("consent"), PendingIntent.FLAG_IMMUTABLE)

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (method == "create_delete_request") asked++
        return Bundle().apply { putParcelable("result", consent()) }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "video/mp4"

    /** As Android 10: no path twice, and the kind goes by the address. */
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val path = values!!.getAsString("_data")
        inserted += path
        if (rows.any { it.values["_data"] == path }) return null
        val volume = uri.pathSegments[0]
        val row = Row(volume, "", path.substringAfterLast('/'), mapOf("_data" to path, "relative_path" to null), if (uri.pathSegments[1] == "video") VIDEO else NONE)
        rows += row
        return android.content.ContentUris.withAppendedId(uri, row.id)
    }
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0

    companion object {
        private var nextId = 1L
        const val NONE = 0
        const val AUDIO = 2
        const val VIDEO = 3
        val video = ("mp4 m4v mov qt 3gp 3g2 mkv webm avi ts m2ts mts mpg mpeg mpe flv wmv asf ogv").split(" ").toSet()
        val videoFrom11 = setOf("f4v", "m2t", "m2v")
    }
}

/** The system's files on a drive, as the folder picker hands them out. */
class FakeDocumentsProvider : ContentProvider() {
    /** "1234-ABCD:Films/a.mp4" and its size. Folders end in "/". */
    val files = CopyOnWriteArrayList<String>()
    val sizes = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Folders that cannot be read. Android shows them as empty and says nothing. */
    val broken = CopyOnWriteArrayList<String>()

    /** Drives that are not in. */
    val gone = CopyOnWriteArrayList<String>()

    /** What a delete says, when it does nothing. */
    @Volatile var deleteDoesNothing = false

    /** Folders we may no longer see. That is an error. */
    val refused = CopyOnWriteArrayList<String>()
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var onAsk: (String) -> Unit = {}

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
        val parent = DocumentsContract.getDocumentId(uri)
        if (uri.lastPathSegment != "children") {
            // The folder or file itself.
            val folder = parent.endsWith(":") || "$parent/" in files
            val there = parent.substringBefore(':') !in gone && (folder || parent in files)
            val kind = if (folder) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"
            return MatrixCursor(columns).apply { if (there) addRow(columns!!.map { if (it == "mime_type") kind else parent }) }
        }
        asked += parent
        onAsk(parent)
        if (parent in refused) throw SecurityException("No permission for $parent")
        if (parent in broken || parent.substringBefore(':') in gone) return MatrixCursor(columns)
        val start = if (parent.endsWith(":")) parent else "$parent/"
        return MatrixCursor(columns).apply {
            for (f in files.filter { it.startsWith(start) && it != start && '/' !in it.removePrefix(start).trimEnd('/') }) {
                val dir = f.endsWith("/")
                val id = f.trimEnd('/')
                addRow(columns!!.map {
                    when (it) {
                        "document_id" -> id
                        "_display_name" -> id.substringAfterLast('/').substringAfter(':')
                        "mime_type" -> if (dir) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream"
                        "_size" -> sizes[id] ?: 1_000L
                        "last_modified" -> 200_500L
                        else -> null
                    }
                })
            }
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        @Suppress("DEPRECATION") val uri = extras?.getParcelable<Uri>("uri")
        if (method == "android:deleteDocument" && uri != null && !deleteDoesNothing) {
            val id = DocumentsContract.getDocumentId(uri)
            if (id.substringBefore(':') in gone || !files.remove(id)) {
                throw acrossProcesses(java.io.FileNotFoundException("Missing file for $id"))
            }
        }
        return Bundle()
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** As Android hands an error from one app to another. The class is hidden. */
private fun acrossProcesses(e: Exception) =
    Class.forName("android.os.ParcelableException").getConstructor(Throwable::class.java).newInstance(e) as RuntimeException

/** What a film says about itself. By the end of its uri; a name without an entry cannot be read. */
class FakeReaders(var films: Map<String, Long> = emptyMap()) : FilmReaders {
    val opened = CopyOnWriteArrayList<String>()
    /** Films that never answer, and how to let them go again. */
    val hangs = CopyOnWriteArrayList<String>()
    val letGo = java.util.concurrent.CountDownLatch(1)

    /** Something that happens just while a film is being read. */
    @Volatile var onOpen: (String) -> Unit = {}
    override fun open(uri: String, hold: (java.io.Closeable) -> Unit): FilmReader {
        opened += uri
        onOpen(uri)
        if (hangs.any { uri.endsWith(it) }) letGo.await()
        val length = films.entries.find { uri.endsWith(it.key) }?.value ?: throw IOException("broken")
        return object : FilmReader {
            override val durationMs = length
            override val width = 640
            override val height = 360
            override fun frame(atMs: Long, widthPx: Int) = null
            override fun close() = Unit
        }
    }
}

/** How files start, by the end of their uri. Without an entry they cannot be read. */
class FakeHeads : FileHeads {
    val starts = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    val read = CopyOnWriteArrayList<String>()
    override fun read(uri: String, bytes: Int, hold: (java.io.Closeable) -> Unit): ByteArray {
        read += uri
        return starts.entries.find { Uri.decode(uri).endsWith(it.key) }?.value?.take(bytes)?.toByteArray() ?: throw IOException("Cannot read $uri")
    }
}

/** The files of the drives as an app on Android 10 sees them. They are real, in folders of the test. */
class FakeFiles(files: DriveFiles) : FileWalk(files, limitMs = 1_000) {
    /** By drive. Any other one is where the system says, and there is nothing there. */
    val roots = java.util.concurrent.ConcurrentHashMap<String, File>()

    /** Drives whose files an app may delete. Android 10 allows it on the tablet only. */
    val mayDelete = CopyOnWriteArrayList(listOf(BUILT_IN))

    /** Folders that cannot be read, and ones that are listed in part, by their end. */
    val refused = CopyOnWriteArrayList<String>()
    val leftOut = CopyOnWriteArrayList<String>()
    val added = CopyOnWriteArrayList<String>()
    val listed = CopyOnWriteArrayList<String>()
    @Volatile var onList: (String) -> Unit = {}

    override fun root(d: Drive) = roots[d.id] ?: super.root(d)
    override fun list(volumeId: String, folder: File): Array<String>? {
        listed += folder.path
        onList(folder.path)
        if (refused.any { folder.path.endsWith(it) }) return null
        return super.list(volumeId, folder)?.let { (it.toList() - leftOut.toSet() + added).toTypedArray() }
    }

    override fun delete(file: File) = roots.any { (id, root) -> id in mayDelete && file.startsWith(root) } && super.delete(file)
}

/** A car unit with its own storage, sockets for drives, and the real library on top. */
class TestUnit(private val patience: Patience = quick) {
    val app: Application = ApplicationProvider.getApplicationContext()
    val media: FakeMediaProvider = Robolectric.buildContentProvider(FakeMediaProvider::class.java).create("media").get()
    val documents: FakeDocumentsProvider =
        Robolectric.buildContentProvider(FakeDocumentsProvider::class.java).create(DRIVES_AUTHORITY).get()
    val readers = FakeReaders()
    val heads = FakeHeads()
    val files = DriveFiles()
    val own = FakeFiles(files)
    val db = Room.inMemoryDatabaseBuilder(app, ShowtimeDatabase::class.java).build()
    var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val storage = shadowOf(app.getSystemService(StorageManager::class.java))
    private val drives = LinkedHashMap<String, StorageVolume>()

    /** Added to the clock the library goes by, so a test need not sit out its waiting times. */
    @Volatile var later = 0L

    /** The clock on the wall, for the marks of films that are missing. */
    @Volatile var today = 1_800_000_000_000L
    val marks = File(app.filesDir, "library/hidden.json")

    init {
        put("primary", primary = true)
        allow()
    }

    private fun marksFile() = HiddenFilms(marks) { today }
    var hidden = marksFile()
    var store = RoomVideoStore(db.videos(), hidden.all, files.going)
    private fun newLibrary() = RealLibrary(
        app, scope, db, store, files, readers, patience, heads, now = { System.nanoTime() / 1_000_000 + later },
        hidden = hidden, fileWalker = own,
    )

    var library = newLibrary()

    /** The system ends the app, and later someone opens it again. */
    fun restart() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        hidden = marksFile()
        store = RoomVideoStore(db.videos(), hidden.all, files.going)
        library = newLibrary()
        library.start()
        await("the first scan after a start") { library.scan.value == ScanState.Done }
    }

    fun allow() = shadowOf(app).grantPermissions(*videoPermissions().take(1).toTypedArray())
    /** What Android 10 wants for deleting. */
    fun allowDelete() = shadowOf(app).grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    fun deny() = shadowOf(app).denyPermissions(*videoPermissions())

    fun put(
        uuid: String, description: String = "SanDisk USB drive", primary: Boolean = false, state: String = Environment.MEDIA_MOUNTED,
        at: File = File(if (primary) "/storage/emulated/0" else "/storage/$uuid"),
    ) {
        drives[uuid] = StorageVolumeBuilder(uuid, at, description, Process.myUserHandle(), state)
            .setIsPrimary(primary).setIsEmulated(primary).setIsRemovable(!primary)
            .apply { if (!primary) setFsUuid(uuid) }.build()
        list()
    }

    /** Off the system's list, with no word to anyone. */
    fun vanish(uuid: String) {
        offTheList(uuid)
        documents.gone += uuid
    }

    fun offTheList(uuid: String) {
        drives -= uuid
        list()
    }

    fun plugIn(uuid: String, description: String = "SanDisk USB drive") {
        put(uuid, description)
        documents.gone -= uuid
        tell(Intent.ACTION_MEDIA_MOUNTED, uuid)
    }

    fun pullOut(uuid: String) {
        vanish(uuid)
        tell(Intent.ACTION_MEDIA_EJECT, uuid)
    }

    private fun list() {
        storage.resetStorageVolumeList()
        drives.values.forEach(storage::addStorageVolume)
    }

    fun tell(action: String, uuid: String) {
        app.sendBroadcast(Intent(action, Uri.parse("file:///storage/$uuid")))
        shadowOf(Looper.getMainLooper()).idle()
    }

    fun video(volume: String, path: String, vararg values: Pair<String, Any?>) = FakeMediaProvider.Row(
        volume, path.substringBeforeLast('/', "").let { if (it.isEmpty()) "/" else "$it/" }, path.substringAfterLast('/'), mapOf(*values),
    ).also { media.rows += it }

    suspend fun paths(volume: String) = db.videos().observe(volume).first().map { it.path }.toSet()

    /** What the pages show. */
    suspend fun shown(volume: String? = null) =
        library.videos(volume).first().map { if (it.folder == null) it.fileName else "${it.folder}/${it.fileName}" }.toSet()
    suspend fun find(path: String) = db.videos().observe(null).first().find { it.path == path }

    fun await(what: String, seconds: Int = 8, condition: suspend () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (runBlocking { condition() }) return
            Thread.sleep(15)
        }
        throw AssertionError("Waited in vain: $what. State ${library.scan.value}, volumes ${library.volumes.value}")
    }

    /** One more scan, to its end. */
    fun scan() = runBlocking { library.rescan() }

    fun close() = runBlocking {
        readers.letGo.countDown()
        scope.coroutineContext.job.cancelAndJoin()
        db.close()
    }

    companion object {
        val quick = Patience(settleMs = 20, graceMs = 250, trustMs = 250, limitMs = 3_000, pollMs = 20, readFilmMs = 2_000, emptyMs = 150, goneMs = 100, listAgainMs = 100, walkAgainMs = 400, openingMs = 150)
        fun tree(id: String): Uri = DocumentsContract.buildTreeDocumentUri(DRIVES_AUTHORITY, id)
        val newDelete get() = Build.VERSION.SDK_INT >= 30
        val finished = setOf(ScanState.Done, ScanState.NeedsPermission)
    }
}
