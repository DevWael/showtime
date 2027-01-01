package app.showtime.search

import androidx.compose.runtime.Composable
import app.showtime.core.data.SpokenLineIndex
import app.showtime.core.model.SpokenLine
import app.showtime.core.model.Video
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.NotReady

/** Titles and spoken lines. Package 4 fills this folder. */
class SearchModule(@Suppress("unused") private val graph: AppGraph) : FeatureModule {
    val spokenLines: SpokenLineIndex = object : SpokenLineIndex {
        override suspend fun index(v: Video) = Unit
        override suspend fun find(q: String): List<SpokenLine> = emptyList()
    }

    @Composable fun Search(d: Destination.Search) = NotReady("Search")
}
