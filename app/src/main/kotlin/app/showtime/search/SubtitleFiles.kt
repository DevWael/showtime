package app.showtime.search

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import app.showtime.core.device.DriveFiles
import app.showtime.core.device.filesIn
import app.showtime.core.device.volumeOf
import java.io.File
import java.util.Locale

/** A subtitle file next to a film. [language] is a tag such as "en", or null when the name does not say. */
data class SubtitleFile(
    val uri: Uri,
    val name: String,
    val language: String?,
    val sizeBytes: Long,
    val modifiedAt: Long,
) {
    val extension get() = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
}

/**
 * Finds the `.srt`, `.ass` and `.ssa` files that belong to a film. What an app may see differs (from the source of
 * Android's MediaProvider and StorageManagerService):
 *
 * - **Film from a folder the viewer opened** (document uri): every file in it, on every version.
 * - **Film the app found by itself** (file uri, Android 10 only): every file in its folder.
 * - **Android 10**: MediaStore only tells about videos, sound and pictures. With `requestLegacyExternalStorage` and
 *   the permission to read, the folder itself can be listed, where the unit lets apps see the drive at all. Android
 *   itself does so for SD cards; for USB drives it is up to the unit.
 * - **Android 11 and up**: `.srt` is a subtitle to MediaStore, and whoever may read all videos may read those.
 *   `.ass` and `.ssa` are unknown to it, and hidden. They only work with an opened folder.
 * - **Android 14 and up, "selected videos only"**: only the videos picked. No subtitle file next to them.
 *
 * Call it off the main thread.
 */
class SubtitleFiles(private val context: Context, private val onDrives: DriveFiles = DriveFiles()) {
    private val resolver: ContentResolver get() = context.contentResolver
    private var lastFolder: Triple<Uri, Long, List<Found>>? = null

    /**
     * Null when the film itself cannot be reached now, for instance because its drive has just come out. That is not
     * the same as a film without subtitles.
     */
    fun besides(film: Uri): List<SubtitleFile>? = try {
        when {
            onDrives.isGoing(volumeOf(film)) -> null
            film.scheme == ContentResolver.SCHEME_FILE -> File(film.path.orEmpty()).let { file ->
                if (file.exists()) pick(file.name, inFolder(file.parentFile)) else null
            }
            // By its shape. DocumentsContract.isDocumentUri asks for the provider's app, which may be hidden from us.
            film.pathSegments.firstOrNull() in listOf("document", "tree") -> ofDocument(film)
            film.authority == MediaStore.AUTHORITY -> ofMedia(film)
            else -> emptyList()
        }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        // A drive MediaStore no longer knows, or a folder that is gone.
        null
    } catch (_: IllegalStateException) {
        null
    } catch (_: UnsupportedOperationException) {
        emptyList()
    }

    private class Found(val uri: Uri, val name: String, val size: Long, val modified: Long)

    private fun pick(film: String, files: List<Found>) = files
        .mapNotNull { file ->
            SubtitleNames.belongs(film, file.name)?.let { SubtitleFile(file.uri, file.name, it.language, file.size, file.modified) }
        }
        .distinctBy { it.name.lowercase(Locale.ROOT) }
        .sortedBy { it.name }

    private fun ofMedia(film: Uri): List<SubtitleFile>? {
        val columns = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH, DATA, MediaStore.MediaColumns.VOLUME_NAME,
        )
        val (name, folder, path, volume) = resolver.query(film, columns, null, null, null)?.use {
            if (it.moveToFirst()) List(4, it::getString) else null
        } ?: return null
        if (name == null) return emptyList()

        val files = mutableListOf<Found>()
        if (folder != null) {
            val table = MediaStore.Files.getContentUri(volume ?: film.pathSegments.first())
            val about = arrayOf(FileColumns._ID, FileColumns.DISPLAY_NAME, FileColumns.SIZE, FileColumns.DATE_MODIFIED)
            // By name, not by kind: it is for Android to say what may be seen, and units differ in what they call it.
            val where = "${FileColumns.RELATIVE_PATH} = ? AND (" +
                SubtitleNames.extensions.joinToString(" OR ") { "${FileColumns.DISPLAY_NAME} LIKE '%.$it'" } + ")"
            resolver.query(table, about, where, arrayOf(folder), null)?.use {
                while (it.moveToNext() && files.size < MOST_FILES) {
                    val uri = Uri.withAppendedPath(table, it.getLong(0).toString())
                    files += Found(uri, it.getString(1) ?: continue, it.getLong(2), it.getLong(3))
                }
            }
        }
        // From Android 11 a folder shows an app no more than MediaStore does.
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && path != null) files += inFolder(File(path).parentFile)
        return pick(name, files)
    }

    private fun inFolder(folder: File?): List<Found> = folder
        ?.let(onDrives::filesIn).orEmpty()
        .filter { SubtitleNames.isSubtitle(it.name) }
        .take(MOST_FILES)
        .filter { it.canRead() }
        .map { Found(Uri.fromFile(it), it.name, it.length(), it.lastModified()) }

    private fun ofDocument(film: Uri): List<SubtitleFile>? {
        val name = resolver.query(film, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: return null
        // One film opened by itself says nothing about its neighbours.
        if (!DocumentsContract.isTreeUri(film)) return emptyList()
        val parent = parentOf(film) ?: return emptyList()
        return pick(name, children(DocumentsContract.buildChildDocumentsUriUsingTree(film, parent)) ?: return null)
    }

    private fun parentOf(film: Uri): String? {
        val path = try {
            DocumentsContract.findDocumentPath(resolver, film)?.path
        } catch (_: Exception) {
            null
        }
        if (path != null && path.size >= 2) return path[path.size - 2]
        // Android's own provider for drives: "1A2B-3C4D:Films/Sintel.mkv".
        val id = DocumentsContract.getDocumentId(film)
        return when {
            '/' in id -> id.substringBeforeLast('/')
            ':' in id -> id.substringBefore(':') + ":"
            else -> null
        }
    }

    /** Listing a large folder on a slow drive takes a while, and all films in it ask for the same one. */
    private fun children(folder: Uri): List<Found>? {
        val now = System.nanoTime() / 1_000_000
        lastFolder?.let { (uri, at, files) -> if (uri == folder && now - at < KEEP_MS) return files }
        val about = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )
        val files = mutableListOf<Found>()
        resolver.query(folder, about, null, null, null)?.use {
            while (it.moveToNext()) {
                val name = it.getString(1) ?: continue
                if (!SubtitleNames.isSubtitle(name) || files.size >= MOST_FILES) continue
                files += Found(DocumentsContract.buildDocumentUriUsingTree(folder, it.getString(0)), name, it.number(2), it.number(3))
            }
        } ?: return null
        lastFolder = Triple(folder, now, files)
        return files
    }

    private fun Cursor.number(column: Int) = if (isNull(column)) 0 else getLong(column)

    private companion object {
        @Suppress("DEPRECATION") const val DATA = MediaStore.MediaColumns.DATA
        const val MOST_FILES = 5_000
        const val KEEP_MS = 20_000L
    }
}

/** Which subtitle file goes with which film, by name: "Sintel.srt", "Sintel.en.srt", "Sintel (English, forced).ass". */
internal object SubtitleNames {
    val extensions = listOf("srt", "ass", "ssa")

    class Match(val language: String?)

    fun isSubtitle(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions

    /** Null when it belongs to another film. */
    fun belongs(film: String, file: String): Match? {
        if (!isSubtitle(file)) return null
        val title = film.substringBeforeLast('.')
        val rest = file.substringBeforeLast('.').let { if (it.startsWith(title, ignoreCase = true)) it.drop(title.length) else return null }
        if (rest.isEmpty()) return Match(null)
        if (rest.first().isLetterOrDigit()) return null
        // Anything else behind the name, such as "2", makes it another film's.
        var language: String? = null
        for (part in rest.split(Regex("[^\\p{L}\\p{N}\\p{M}]+")).filter { it.isNotEmpty() }) {
            val small = part.lowercase(Locale.ROOT)
            val tag = if (language == null) chinese[small] ?: tagOf(small) else null
            when {
                language == null && tag != null -> language = tag
                small in extra -> Unit
                // "zh.chs"
                language == "zh" && small in chinese -> language = chinese[small]
                // "pt-BR", "zh-Hans"
                language != null && '-' !in language && (small in regions || small in writing) ->
                    language += "-" + if (small in writing) small.replaceFirstChar { it.uppercase() } else small.uppercase(Locale.ROOT)
                // A second subtitle in the same language: "en.2".
                language != null && part.length <= 2 && part.all { it.isDigit() } -> Unit
                else -> return null
            }
        }
        return Match(language)
    }

    /** "en", "eng", "English" and "deutsch" to a tag. */
    fun tagOf(word: String): String? = tags[word.lowercase(Locale.ROOT)]

    /** Three letters, as films have inside ("eng", "ger"), to two where there are two. */
    fun tidyTag(tag: String?): String? {
        if (tag.isNullOrBlank() || tag == "und" || tag == "mis" || tag == "zxx") return null
        val first = tag.substringBefore('-')
        return (tags[first.lowercase(Locale.ROOT)] ?: first.lowercase(Locale.ROOT)) + tag.drop(first.length)
    }

    private val extra = setOf("forced", "sdh", "cc", "hi", "full", "sub", "subs", "subtitle", "subtitles", "default", "signs", "utf8", "utf")

    /** How Chinese subtitles are named. Only for files: "sc" in a film is Sardinian. */
    private val chinese = mapOf(
        "chs" to "zh-Hans", "sc" to "zh-Hans", "gb" to "zh-Hans", "gbk" to "zh-Hans", "gb2312" to "zh-Hans",
        "cht" to "zh-Hant", "tc" to "zh-Hant", "big5" to "zh-Hant",
    )
    private val writing = setOf("hans", "hant", "latn", "cyrl")
    private val regions: Set<String> by lazy { Locale.getISOCountries().mapTo(HashSet()) { it.lowercase(Locale.ROOT) } + "419" }

    private val tags: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        for (code in Locale.getISOLanguages()) {
            // Java still has the old codes for some.
            val tag = Locale.forLanguageTag(code).toLanguageTag()
            val locale = Locale.forLanguageTag(tag)
            map.putIfAbsent(code.lowercase(Locale.ROOT), tag)
            runCatching { locale.isO3Language }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { map.putIfAbsent(it, tag) }
            if (code.length == 2) {
                map.putIfAbsent(locale.getDisplayLanguage(Locale.ENGLISH).lowercase(Locale.ROOT), tag)
                map.putIfAbsent(locale.getDisplayLanguage(locale).lowercase(Locale.ROOT), tag)
            }
        }
        mapOf(
            "fre" to "fr", "ger" to "de", "dut" to "nl", "gre" to "el", "chi" to "zh", "cze" to "cs", "rum" to "ro",
            "per" to "fa", "alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "geo" to "ka", "ice" to "is",
            "mac" to "mk", "may" to "ms", "slo" to "sk", "tib" to "bo", "wel" to "cy", "iw" to "he", "in" to "id",
        ).forEach { (code, tag) -> map[code] = tag }
        // "hi" behind a film's name mostly means "for the hard of hearing", but it is Hindi as well. Leave it out.
        map - "hi"
    }
}
