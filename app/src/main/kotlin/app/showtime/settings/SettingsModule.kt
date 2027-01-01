package app.showtime.settings

import androidx.compose.runtime.Composable
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule

/** Every settings page, and Storage. */
class SettingsModule(private val graph: AppGraph) : FeatureModule {
    internal val ejecting by lazy {
        val reading = graph.modules.search.indexer
        Ejecting(graph.ejector, graph.player, graph.library, graph.scope, reading::keepOff, reading::allow)
    }

    /** [d] changes in place from page to page, so the list beside it can stay. */
    @Composable fun Settings(d: Destination.Settings) = SettingsFrame(graph, d.page)
}
