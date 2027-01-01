package app.drivein.search

import androidx.compose.runtime.Composable
import app.drivein.core.data.SpokenLineIndex
import app.drivein.core.model.SpokenLine
import app.drivein.core.model.Video
import app.drivein.core.nav.AppGraph
import app.drivein.core.nav.Destination
import app.drivein.core.nav.FeatureModule
import app.drivein.core.nav.NotReady

/** Titles and spoken lines. Package 4 fills this folder. */
class SearchModule(@Suppress("unused") private val graph: AppGraph) : FeatureModule {
    val spokenLines: SpokenLineIndex = object : SpokenLineIndex {
        override suspend fun index(v: Video) = Unit
        override suspend fun find(q: String): List<SpokenLine> = emptyList()
    }

    @Composable fun Search(d: Destination.Search) = NotReady("Search")
}
