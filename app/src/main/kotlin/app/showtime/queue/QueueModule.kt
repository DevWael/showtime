package app.showtime.queue

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.FeatureModule

/** Up next, as a page and inside the player. */
class QueueModule(private val graph: AppGraph) : FeatureModule {
    @Composable fun Queue() = QueuePage(graph)

    /** The inside of the player's Up next panel: the list, undo, and the two rows below. The player owns the frame. */
    @Composable
    fun UpNextPanel(modifier: Modifier) = UpNextInPlayer(graph, modifier)
}
