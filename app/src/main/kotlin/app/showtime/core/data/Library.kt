package app.showtime.core.data

import android.graphics.Bitmap
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.ScanState
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.Video
import app.showtime.core.model.Volume
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.StateFlow

/** Made by the library package. */
interface LibraryRepository {
    /** Includes known drives that are out, with `mounted = false`. */
    val volumes: StateFlow<List<Volume>>
    val scan: StateFlow<ScanState>
    fun videos(volumeId: String?): Flow<List<Video>>
    suspend fun rescan()
    suspend fun delete(id: Long): DeleteResult
}

/** Made by the library package. Null when there is no picture to be had. */
interface Thumbnails {
    suspend fun poster(v: Video, widthPx: Int): Bitmap?
    suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap?
}

/** Made by the search package. */
interface SpokenLineIndex {
    suspend fun index(v: Video)
    suspend fun find(q: String): List<SpokenLine>

    /** A new number each time the lines of a film were read: [find] may know more now. */
    val changes: Flow<Int> get() = flowOf(0)
}
