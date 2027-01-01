package app.showtime.search

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Against stand-ins that hide what Android's own MediaProvider hides. They follow its source; only a real unit proves it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [29, 33, 36])
class SubtitleFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val files = SubtitleFiles(context)

    /** MediaStore with one film in "Films/" on an SD card, and what lies beside it. */
    class Media : ContentProvider() {
        var names = listOf("Sintel.en.srt", "Sintel.ar.ass", "Sintel 2.srt", "Spring.srt")
        var directory: File? = null
        var gone = false

        /** "Selected videos only": Android shows nothing but those videos. */
        var selectedOnly = false

        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<out String>?, where: String?, args: Array<out String>?, order: String?): Cursor {
            if (gone) throw IllegalArgumentException("Volume 1a2b-3c4d not found")
            val cursor = MatrixCursor(columns)
            if (uri.path == "/1a2b-3c4d/video/media/7" || uri.path == "/external/video/media/7") {
                cursor.addRow(
                    columns!!.map {
                        when (it) {
                            MediaStore.MediaColumns.DISPLAY_NAME -> "Sintel.mkv"
                            MediaStore.MediaColumns.RELATIVE_PATH -> "Films/"
                            MediaStore.MediaColumns.VOLUME_NAME -> "1a2b-3c4d"
                            else -> directory?.let { dir -> File(dir, "Sintel.mkv").path }
                        }
                    },
                )
            } else if (uri.path == "/1a2b-3c4d/file" && args?.toList() == listOf("Films/") && !selectedOnly) {
                names.forEachIndexed { i, name ->
                    // .srt is a subtitle from Android 11 on. .ass never is, and Android 10 has no such thing.
                    val seen = Build.VERSION.SDK_INT >= 30 && name.endsWith(".srt")
                    if (seen) cursor.addRow(listOf(i + 100L, name, 1_000L + i, 5L))
                }
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, where: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<out String>?) = 0
    }

    private val film: Uri = Uri.parse("content://media/1a2b-3c4d/video/media/7")
    private fun media() = Robolectric.setupContentProvider(Media::class.java, "media")
    private fun found(film: Uri) = files.besides(film)?.map { it.name to it.language }

    private fun onDisk() {
        for (name in listOf("Sintel.mkv", "Sintel.en.srt", "Sintel.ar.ass", "Spring.srt")) folder.newFile(name).writeText("x")
    }

    @Test
    fun besideAFilmOfMediaStore() {
        val media = media()
        onDisk()
        media.directory = folder.root
        if (Build.VERSION.SDK_INT == 29) {
            assertEquals("the folder itself is read", listOf("Sintel.ar.ass" to "ar", "Sintel.en.srt" to "en"), found(film))
            assertEquals("file", files.besides(film)!!.first().uri.scheme)
        } else {
            assertEquals("only what MediaStore shows", listOf("Sintel.en.srt" to "en"), found(film))
            val file = files.besides(film)!!.single()
            assertEquals(Uri.parse("content://media/1a2b-3c4d/file/100"), file.uri)
            assertEquals(1_000L to 5L, file.sizeBytes to file.modifiedAt)
        }
        assertEquals("the same through the address for all drives", found(film), found(Uri.parse("content://media/external/video/media/7")))
    }

    @Test
    fun withOnlySomeVideosSelected() {
        media().selectedOnly = true
        assertEquals(emptyList<Any>(), found(film))
    }

    @Test
    fun aFilmThatIsGoneIsNotAFilmWithoutSubtitles() {
        val media = media()
        assertNull(files.besides(Uri.parse("content://media/1a2b-3c4d/video/media/8")))
        media.gone = true
        assertNull(files.besides(film))
    }

    /** What Android's ExternalStorageProvider answers. */
    class Documents : ContentProvider() {
        var listed = 0
        var gone = false
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<out String>?, where: String?, args: Array<out String>?, order: String?): Cursor {
            if (gone) throw SecurityException("no grant")
            val cursor = MatrixCursor(columns)
            fun add(id: String, name: String) = cursor.addRow(
                columns!!.map {
                    when (it) {
                        Document.COLUMN_DOCUMENT_ID -> id
                        Document.COLUMN_DISPLAY_NAME -> name
                        Document.COLUMN_SIZE -> 12L
                        else -> null
                    }
                },
            )
            if (uri.lastPathSegment == "children") {
                listed++
                val parent = DocumentsContract.getDocumentId(uri)
                val separator = if (parent.endsWith(":")) "" else "/"
                listOf("Sintel.mkv", "Sintel.ar.ass", "Sintel.srt", "Sintel.jpg").forEach { add("$parent$separator$it", it) }
            } else {
                add(DocumentsContract.getDocumentId(uri), DocumentsContract.getDocumentId(uri).substringAfterLast('/').substringAfterLast(':'))
            }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, where: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<out String>?) = 0
    }

    private val authority = "com.android.externalstorage.documents"
    private fun document(id: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(DocumentsContract.buildTreeDocumentUri(authority, "1A2B-3C4D:"), id)

    @Test
    fun besideAFilmInAnOpenedFolder() {
        val documents = Robolectric.setupContentProvider(Documents::class.java, authority)
        for (id in listOf("1A2B-3C4D:Films/Sintel.mkv", "1A2B-3C4D:Sintel.mkv")) {
            val film = document(id)
            assertEquals(listOf("Sintel.ar.ass" to "ar", "Sintel.srt" to null), found(film))
            assertEquals(document(id.replace(".mkv", ".ar.ass")), files.besides(film)!!.first().uri)
        }
        assertEquals("each folder is listed once, not for every film in it", 2, documents.listed)
        documents.gone = true
        assertNull(files.besides(document("1A2B-3C4D:Films/Sintel.mkv")))
    }

    @Test
    fun aFilmOpenedByItselfSaysNothingAboutItsNeighbours() {
        Robolectric.setupContentProvider(Documents::class.java, authority)
        assertEquals(emptyList<Any>(), found(DocumentsContract.buildDocumentUri(authority, "1A2B-3C4D:Films/Sintel.mkv")))
    }

    @Test
    fun besideAPlainFile() {
        onDisk()
        assertEquals(listOf("Sintel.ar.ass" to "ar", "Sintel.en.srt" to "en"), found(Uri.fromFile(File(folder.root, "Sintel.mkv"))))
        assertNull(files.besides(Uri.fromFile(File(folder.root, "Other.mkv"))))
    }

    @Test
    fun addressesOfOtherApps() = assertEquals(emptyList<Any>(), found(Uri.parse("content://some.app/film/3")))
}
