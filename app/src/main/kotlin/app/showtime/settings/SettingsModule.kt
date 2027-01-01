package app.showtime.settings

import androidx.compose.runtime.Composable
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.FeatureModule
import app.showtime.core.nav.NotReady

/** Every settings page, and Storage. Package 4 fills this folder. */
class SettingsModule(@Suppress("unused") private val graph: AppGraph) : FeatureModule {
    /** [d] changes in place from page to page, so the list beside it can stay. */
    @Composable fun Settings(d: Destination.Settings) = NotReady("Settings")
}
