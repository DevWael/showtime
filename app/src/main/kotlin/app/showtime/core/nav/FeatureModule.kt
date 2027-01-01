package app.showtime.core.nav

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A feature folder's front door. The app calls these at the right time; a module overrides what it needs.
 * This is how a package hooks into the app without touching [AppGraph] or the NavHost.
 */
interface FeatureModule {
    /** Once, after everything can be reached through the graph. Keep it light: it runs before the first picture. */
    fun onAppStart() = Unit

    /** The app comes to the front. */
    fun onForeground() = Unit

    /** The app leaves the front, or the car is switched off. */
    fun onBackground() = Unit

    /**
     * False while Home would still show nothing. The start picture stays until every module says true, and never longer
     * than [app.showtime.core.ui.Motion.Start.AT_MOST_MS].
     */
    val readyForHome: StateFlow<Boolean> get() = Ready

    /** Drawn over every page and over the player, on the design canvas. */
    @Composable
    fun Overlay() = Unit
}

private val Ready: StateFlow<Boolean> = MutableStateFlow(true)
