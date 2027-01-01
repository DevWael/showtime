package app.showtime.core.data

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.Volume
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.StateFlow

/** Made by the library package. */
interface LibraryRepository {
    /** Includes known drives that are out, with `mounted = false`. */
    val volumes: StateFlow<List<Volume>>
    val scan: StateFlow<ScanState>

    /** Without the ones Android hides from us while the viewer allows only some. */
    fun videos(volumeId: String?): Flow<List<Video>>
    suspend fun rescan()
    suspend fun delete(id: Long): DeleteResult

    // The rest has answers for a fake that does not care.

    /** The viewer said no to what [delete] had Android ask. */
    fun keep(id: Long) = Unit

    val access: StateFlow<VideoAccess> get() = FullAccess

    /** Looks again at what Android allows. Call it after asking the viewer. */
    fun checkAccess() = Unit

    /** How many files were looked through on a drive, when that is really known. */
    fun filesSeen(volumeId: String): Int? = null

    /** False while this unit shows us nothing of a drive and no folder on it was opened. Then "no videos" is not known. */
    fun canSee(volumeId: String): Boolean = true

    /** Opens the system's folder picker on this drive. Null when it makes no sense or the unit has no picker. */
    fun folderRequest(volumeId: String): Intent? = null

    /** Drives with a folder that was opened and is still ours to read. Null until known. */
    val folders: StateFlow<Set<String>?> get() = NoFolders

    /** The picker's answer, null when the viewer went back. Anything but "other drive" settles the question. */
    suspend fun useFolder(volumeId: String, folder: Uri?): FolderAnswer = FolderAnswer.FAILED
}

private val NoFolders: StateFlow<Set<String>?> = MutableStateFlow(emptySet())
private val FullAccess: StateFlow<VideoAccess> = MutableStateFlow(VideoAccess.ALL)

/** Made by the library package. Null when there is no picture to be had. */
interface Thumbnails {
    suspend fun poster(v: Video, widthPx: Int): Bitmap?
    suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap?

    /** After [poster] gave nothing: how long until it is worth asking again. Null: not for now. */
    suspend fun posterAgainIn(v: Video): Long? = null
}

/** Made by the search package. */
interface SpokenLineIndex {
    suspend fun index(v: Video)
    suspend fun find(q: String): List<SpokenLine>

    /** A new number each time the lines of a film were read: [find] may know more now. */
    val changes: Flow<Int> get() = flowOf(0)
}
