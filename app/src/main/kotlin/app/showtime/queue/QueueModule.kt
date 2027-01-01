package app.showtime.queue

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.showtime.R
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.NotReady
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.Words

/** Up next. Package 4 fills this folder. */
class QueueModule(@Suppress("unused") private val graph: AppGraph) : FeatureModule {
    @Composable fun Queue() = NotReady("Up next")

    /** The inside of the player's Up next panel: the list, undo, and the two rows below. The player owns the frame. */
    @Composable
    fun UpNextPanel(modifier: Modifier) =
        Words(stringResource(R.string.not_ready), ShowtimeType.boardText, modifier, Showtime.colors.dim)
}
