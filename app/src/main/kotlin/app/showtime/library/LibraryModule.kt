package app.showtime.library

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import app.showtime.core.data.LibraryRepository
import app.showtime.core.data.Thumbnails
import app.showtime.core.model.DeleteResult
import app.showtime.core.model.ScanState
import app.showtime.core.model.Video
import app.showtime.core.model.Volume
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.NotReady
import app.showtime.core.nav.NotReadyScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Drives, scanning, pictures, and the pages about them. Package 2 fills this folder. */
class LibraryModule(private val graph: AppGraph) : FeatureModule {
    val repository: LibraryRepository = object : LibraryRepository {
        override val volumes: StateFlow<List<Volume>> = MutableStateFlow(emptyList())
        override val scan: StateFlow<ScanState> = MutableStateFlow(ScanState.Idle)
        override fun videos(volumeId: String?) = graph.videos.observe(volumeId)
        override suspend fun rescan() = Unit
        override suspend fun delete(id: Long): DeleteResult = DeleteResult.Failed
    }

    val thumbnails: Thumbnails = object : Thumbnails {
        override suspend fun poster(v: Video, widthPx: Int): Bitmap? = null
        override suspend fun frame(v: Video, atMs: Long, widthPx: Int): Bitmap? = null
    }

    @Composable fun Home() = NotReady("Home")
    @Composable fun Library(d: Destination.Library) = NotReady("Library")
    @Composable fun Folder(d: Destination.Folder) = NotReady(d.name)
    @Composable fun Film(d: Destination.Film) = NotReady("Film")

    // Full screens without the main menu.
    @Composable fun Delete(d: Destination.Delete) = NotReadyScreen("Delete")
    @Composable fun Welcome() = NotReadyScreen("Welcome")
    @Composable fun Permission() = NotReadyScreen("Permission")
    @Composable fun Reading(d: Destination.Reading) = NotReadyScreen("Reading")
    @Composable fun EmptyDrive(d: Destination.EmptyDrive) = NotReadyScreen("No videos")
}
