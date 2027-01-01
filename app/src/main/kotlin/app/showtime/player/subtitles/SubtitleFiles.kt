package app.showtime.player.subtitles

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.showtime.core.device.filesIn
import app.showtime.core.device.openUri
import app.showtime.player.film.OpenFiles
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Finds the subtitle files next to a film. How depends on how the film was found: as a plain file, in a folder the viewer
 * opened for us, or in the list Android keeps. Where Android does not let us look, there are simply none.
 */
class SubtitleFiles(
    private val context: Context,
    private val files: OpenFiles = OpenFiles(context),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun find(filmUri: String, fileName: String): List<SubtitleFile> = withContext(io) {
        val uri = Uri.parse(filmUri)
        quietly(emptyList()) {
            when {
                uri.scheme == null || uri.scheme == "file" -> nextToFile(File(uri.path.orEmpty()))
                uri.authority == MediaStore.AUTHORITY -> inMediaStore(uri)
                DocumentsContract.isTreeUri(uri) -> inFolder(uri)
                else -> emptyList()
            }
        }.filter { belongsTo(fileName, it.name) }.sortedBy { it.name }.take(MOST)
    }

    suspend fun read(file: SubtitleFile): CueStore? = withContext(io) {
        quietly(null) {
            val data = files.counting {
                files.onDrives.openUri(context.contentResolver, Uri.parse(file.uri)).whole { open ->
                    FileInputStream(open.fileDescriptor).use { it.readNBytesUpTo(SubtitleText.MAX_BYTES + 1) { isActive } }
                }
            }
            if (data.size > SubtitleText.MAX_BYTES) null else SubtitleText.parse(file.name, data)
        }
    }

    private fun nextToFile(film: File): List<SubtitleFile> =
        film.parentFile?.let(files.onDrives::filesIn).orEmpty().filter { isSubtitleFile(it.name) }.map { SubtitleFile(Uri.fromFile(it).toString(), it.name) }

    private fun inMediaStore(film: Uri): List<SubtitleFile> {
        val volume = film.pathSegments.firstOrNull() ?: return emptyList()
        @Suppress("DEPRECATION")
        val columns = arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATA)
        val (folder, path) = query(film, columns) { it.getString(0) to it.getString(1) }.firstOrNull() ?: return emptyList()
        // Android 10 keeps quiet about subtitle files, and lets us look into the folder instead.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && path != null) return nextToFile(File(path))
        if (folder == null) return emptyList()
        val table = MediaStore.Files.getContentUri(volume)
        return query(
            table,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf(folder),
        ) { it.getLong(0) to it.getString(1) }
            .filter { (_, name) -> name != null && isSubtitleFile(name) }
            .map { (id, name) -> SubtitleFile(Uri.withAppendedPath(table, id.toString()).toString(), name) }
    }

    private fun inFolder(film: Uri): List<SubtitleFile> {
        // On drives the id is the path: "1234-ABCD:Films/Sintel.mkv".
        val id = DocumentsContract.getDocumentId(film)
        val parent = if ('/' in id) id.substringBeforeLast('/') else id.substringBefore(':') + ":"
        return query(
            DocumentsContract.buildChildDocumentsUriUsingTree(film, parent),
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
        ) { it.getString(0) to it.getString(1) }
            .filter { (_, name) -> name != null && isSubtitleFile(name) }
            .map { (child, name) -> SubtitleFile(DocumentsContract.buildDocumentUriUsingTree(film, child).toString(), name) }
    }

    private fun <T> query(
        uri: Uri,
        columns: Array<String>,
        where: String? = null,
        args: Array<String>? = null,
        row: (Cursor) -> T,
    ): List<T> = context.contentResolver.query(uri, columns, where, args, null)?.use { c ->
        buildList { while (c.moveToNext()) add(row(c)) }
    }.orEmpty()

    private inline fun <T> quietly(otherwise: T, look: () -> T): T = try {
        look()
    } catch (_: IOException) {
        otherwise
    } catch (_: SecurityException) {
        otherwise
    } catch (_: IllegalArgumentException) {
        otherwise
    } catch (_: UnsupportedOperationException) {
        otherwise
    } catch (_: IllegalStateException) {
        otherwise
    }

    private companion object {
        const val MOST = 40
    }
}

/** `InputStream.readNBytes` only came with Android 13. */
internal fun java.io.InputStream.readNBytesUpTo(most: Int, stillWanted: () -> Boolean = { true }): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (out.size() < most && stillWanted()) {
        val got = read(buffer, 0, minOf(buffer.size, most - out.size()))
        if (got < 0) break
        out.write(buffer, 0, got)
    }
    return out.toByteArray()
}
