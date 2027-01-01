package app.drivein.queue

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.drivein.R
import app.drivein.core.nav.AppGraph
import app.drivein.core.nav.FeatureModule
import app.drivein.core.nav.NotReady
import app.drivein.core.ui.DriveIn
import app.drivein.core.ui.DriveInType
import app.drivein.core.ui.Words

/** Up next. Package 4 fills this folder. */
class QueueModule(@Suppress("unused") private val graph: AppGraph) : FeatureModule {
    @Composable fun Queue() = NotReady("Up next")

    /** The inside of the player's Up next panel: the list, undo, and the two rows below. The player owns the frame. */
    @Composable
    fun UpNextPanel(modifier: Modifier) =
        Words(stringResource(R.string.not_ready), DriveInType.boardText, modifier, DriveIn.colors.dim)
}
