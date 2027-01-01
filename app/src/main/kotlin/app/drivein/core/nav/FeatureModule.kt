package app.drivein.core.nav

import androidx.compose.runtime.Composable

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

    /** Drawn over every page and over the player, on the design canvas. */
    @Composable
    fun Overlay() = Unit
}
