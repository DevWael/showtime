package app.showtime.search

import androidx.compose.runtime.Composable
import app.showtime.core.data.SpokenLineIndex
import app.showtime.core.model.ScanState
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Titles and spoken lines. */
class SearchModule(private val graph: AppGraph) : FeatureModule {
    internal val indexer by lazy {
        SubtitleIndexer(
            graph.database, graph.videos, DeviceSubtitles(graph.context, graph.driveFiles),
            // 0 is also what it says when it does not know.
            room = { graph.context.filesDir.usableSpace.let { if (it == 0L) Long.MAX_VALUE else it } },
        )
    }
    val spokenLines: SpokenLineIndex get() = indexer

    /** Before the first film, so that the app starts undisturbed. Tests do not wait. */
    internal var restMs = 2_000L

    private val inFront = MutableStateFlow(false)

    override fun onAppStart() {
        // Not while a film plays, and not while the library is being read: both need the drive more.
        val allowed = combine(inFront, graph.player.state, graph.library.scan) { front, film, scan ->
            front && !film.playing && scan !is ScanState.Reading
        }
        graph.scope.launch(Dispatchers.Default) { indexer.keepUp(allowed, restMs) }
    }

    override fun onForeground() {
        inFront.value = true
    }

    override fun onBackground() {
        inFront.value = false
    }

    @Composable fun Search(d: Destination.Search) = SearchPage(graph, d)
}
