package app.showtime.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.showtime.core.data.LibraryRepository
import app.showtime.core.data.Thumbnails
import app.showtime.core.model.ScanState
import app.showtime.core.model.VideoAccess
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Drives, scanning, pictures, and the pages about them. */
class LibraryModule(private val graph: AppGraph) : FeatureModule {
    private val files get() = graph.driveFiles
    private val readers by lazy { SystemFilmReaders(graph.context.contentResolver) }

    /** Read at once: until then neither the library nor Up next nor search knows what to show. */
    internal val hidden by lazy {
        HiddenFilms(File(graph.context.filesDir, "library/hidden.json")).also { graph.scope.launch(Dispatchers.IO) { it.load() } }
    }
    private val library by lazy {
        RealLibrary(
            graph.context, graph.scope, graph.database, graph.videos, files, readers, hidden = hidden,
            onLeaving = { pictures.forget(it) },
        )
    }
    private val pictures by lazy {
        FilmPictures(
            PictureFiles(File(graph.context.cacheDir, "pictures"), PICTURES_BYTES), files, readers, graph.scope,
            stampOf = { v -> graph.database.videos().find(v.id)?.let { "${it.volumeId}/${it.path}/${it.sizeBytes}/${it.modifiedAt}" } },
        )
    }

    val repository: LibraryRepository get() = library
    val thumbnails: Thumbnails get() = pictures

    /** Nothing to wait for until the library has been started. */
    private val ready = MutableStateFlow(true)
    override val readyForHome: StateFlow<Boolean> = ready

    override fun onAppStart() {
        ready.value = false
        library.start()
        graph.scope.launch {
            // Whatever goes wrong, the start picture does not wait for it for ever.
            withTimeoutOrNull(READY_AT_MOST_MS) {
                library.drivesKnown.first { it }
                // From then on Home has something to show: films, the search for them, or what is in the way.
                combine(library.videos(null), library.scan, library.access) { films, scan, access ->
                    films.isNotEmpty() || access == VideoAccess.NONE || scan !is ScanState.Idle
                }.first { it }
            }
            ready.value = true
        }
    }

    override fun onForeground() = library.onForeground()
    override fun onBackground() = library.onBackground()

    /** The sort panel lies over the menu too, so it is drawn in [Overlay]. */
    internal var sortOpen by mutableStateOf(false)

    internal fun openSort() {
        sortOpen = true
        graph.tapGuard.viewChanged()
    }

    internal fun closeSort() {
        sortOpen = false
        graph.tapGuard.viewChanged()
    }

    /** Home opened Reading for the search that is going on. Who comes back from there is not sent there again. */
    internal var showedReading by mutableStateOf(false)

    /** The drive someone asked for before the question about permission came between. */
    internal var wanted: String? = null

    /** The question after the permission was taken away is asked once, not at every turn. */
    internal var askedForLostAccess = false

    @Composable override fun Overlay() = SortPanel(graph, this)

    @Composable fun Home() = HomeScreen(graph, this)
    @Composable fun Library(d: Destination.Library) = LibraryScreen(graph, this, d)
    @Composable fun Folder(d: Destination.Folder) = FolderScreen(graph, d)
    @Composable fun Film(d: Destination.Film) = FilmScreen(graph, d)

    // Full screens without the main menu.
    @Composable fun Delete(d: Destination.Delete) = DeleteScreen(graph, d)
    @Composable fun Welcome() = WelcomeScreen(graph, this)
    @Composable fun Permission() = PermissionScreen(graph, this)
    @Composable fun Reading(d: Destination.Reading) = ReadingScreen(graph, d)
    @Composable fun EmptyDrive(d: Destination.EmptyDrive) = EmptyDriveScreen(graph, d)

    private companion object {
        const val PICTURES_BYTES = 120L shl 20
        const val READY_AT_MOST_MS = 5_000L
    }
}
