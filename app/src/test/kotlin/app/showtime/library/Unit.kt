package app.showtime.library

import android.app.Application
import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.app.RemoteAction
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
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
import app.showtime.core.model.ScanState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.StorageVolumeBuilder
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** Android's own index of media files, as far as the library asks it. */
class FakeMediaProvider : ContentProvider() {
    class Row(val volume: String, val folder: String, val name: String, val values: Map<String, Any?> = emptyMap()) {
        val id = nextId++
    }

    val rows = CopyOnWriteArrayList<Row>()

    /** Drives the index knows. Any other one is an error, as in Android. */
    val volumes = CopyOnWriteArrayList(listOf("external_primary"))
    @Volatile var scanning: String? = null
    @Volatile var queries = 0
    var allowDelete = false
    var asked = 0

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
        val parts = uri.pathSegments
        if (parts.last() == "media_scanner") {
            return MatrixCursor(columns).apply { if (scanning != null) addRow(arrayOf(scanning)) }
        }
        if (parts[0] !in volumes) throw IllegalArgumentException("Volume ${parts[0]} not found")
        val id = parts.last().toLongOrNull()
        if (parts.size == 3 && parts[1] == "video") queries++
        return MatrixCursor(columns).apply {
            for (r in rows.filter { it.volume == parts[0] && (id == null || it.id == id) }) {
                val all = mapOf(
                    MediaStore.MediaColumns._ID to r.id, MediaStore.MediaColumns.DISPLAY_NAME to r.name,
                    MediaStore.MediaColumns.RELATIVE_PATH to r.folder, MediaStore.MediaColumns.SIZE to 1_000L,
                    "duration" to 60_000L, "width" to 1920, "height" to 1080, "date_added" to 100L, "date_modified" to 200L,
                ) + r.values
                addRow(columns!!.map { all[it] })
            }
        }
    }

    override fun delete(uri: Uri, where: String?, args: Array<String>?): Int {
        if (!allowDelete) throw RecoverableSecurityException(
            SecurityException("no"), "May it?",
            RemoteAction(Icon.createWithResource(context, android.R.drawable.ic_delete), "ok", "ok", consent()),
        )
        return if (rows.removeIf { it.id == uri.lastPathSegment!!.toLong() }) 1 else 0
    }

    private fun consent() = PendingIntent.getActivity(context, 0, Intent("consent"), PendingIntent.FLAG_IMMUTABLE)

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        if (method == "create_delete_request") asked++
        return Bundle().apply { putParcelable("result", consent()) }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "video/mp4"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0

    companion object {
        private var nextId = 1L
    }
}

/** The system's files on a drive, as the folder picker hands them out. */
class FakeDocumentsProvider : ContentProvider() {
    /** "1234-ABCD:Films/a.mp4" and its size. Folders end in "/". */
    val files = CopyOnWriteArrayList<String>()
    val broken = CopyOnWriteArrayList<String>()

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
        val parent = DocumentsContract.getDocumentId(uri)
        if (parent in broken) throw IllegalArgumentException("Cannot read $parent")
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
                        "_size" -> 1_000L
                        "last_modified" -> 200_500L
                        else -> null
                    }
                })
            }
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        @Suppress("DEPRECATION") val uri = extras?.getParcelable<Uri>("uri")
        if (method == "android:deleteDocument" && uri != null) files -= DocumentsContract.getDocumentId(uri)
        return Bundle()
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

/** What a film says about itself. By the end of its uri; a name without an entry cannot be read. */
class FakeReaders(var films: Map<String, Long> = emptyMap()) : FilmReaders {
    val opened = CopyOnWriteArrayList<String>()
    override fun open(uri: String): FilmReader {
        opened += uri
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

/** A car unit with its own storage, sockets for drives, and the real library on top. */
class TestUnit(patience: Patience = quick) {
    val app: Application = ApplicationProvider.getApplicationContext()
    val media: FakeMediaProvider = Robolectric.buildContentProvider(FakeMediaProvider::class.java).create("media").get()
    val documents: FakeDocumentsProvider =
        Robolectric.buildContentProvider(FakeDocumentsProvider::class.java).create(DRIVES_AUTHORITY).get()
    val readers = FakeReaders()
    val files = OpenFiles()
    val db = Room.inMemoryDatabaseBuilder(app, ShowtimeDatabase::class.java).build()
    val store = RoomVideoStore(db.videos())
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val storage = shadowOf(app.getSystemService(StorageManager::class.java))
    private val drives = LinkedHashMap<String, StorageVolume>()

    init {
        put("primary", primary = true)
        allow()
    }

    val library = RealLibrary(
        app, scope, db, store, files, readers, patience, now = { System.nanoTime() / 1_000_000 },
    )

    fun allow() = shadowOf(app).grantPermissions(*videoPermissions().take(1).toTypedArray())
    fun deny() = shadowOf(app).denyPermissions(*videoPermissions())

    fun put(uuid: String, description: String = "SanDisk USB drive", primary: Boolean = false, state: String = Environment.MEDIA_MOUNTED) {
        drives[uuid] = StorageVolumeBuilder(uuid, File(if (primary) "/storage/emulated/0" else "/storage/$uuid"), description, Process.myUserHandle(), state)
            .setIsPrimary(primary).setIsEmulated(primary).setIsRemovable(!primary)
            .apply { if (!primary) setFsUuid(uuid) }.build()
        list()
    }

    fun plugIn(uuid: String, description: String = "SanDisk USB drive") {
        put(uuid, description)
        tell(Intent.ACTION_MEDIA_MOUNTED, uuid)
    }

    fun pullOut(uuid: String) {
        drives -= uuid
        list()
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
        scope.coroutineContext.job.cancelAndJoin()
        db.close()
    }

    companion object {
        val quick = Patience(settleMs = 20, graceMs = 250, trustMs = 250, limitMs = 3_000, pollMs = 20, readFilmMs = 2_000)
        fun tree(id: String): Uri = DocumentsContract.buildTreeDocumentUri(DRIVES_AUTHORITY, id)
        val newDelete get() = Build.VERSION.SDK_INT >= 30
        val finished = setOf(ScanState.Done, ScanState.NeedsPermission)
    }
}
