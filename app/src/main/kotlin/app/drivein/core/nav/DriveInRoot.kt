package app.drivein.core.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.drivein.core.model.AppSettings
import app.drivein.core.model.DayNight
import app.drivein.core.model.DriverSide
import app.drivein.core.ui.DesignCanvas
import app.drivein.core.ui.DriveIn
import app.drivein.core.ui.DriveInTheme
import app.drivein.core.ui.LocalFilmBounds
import app.drivein.core.ui.guardTaps
import app.drivein.core.ui.rememberReducedMotion

/** The app, from the window down: settings, theme, design canvas, double-tap guard, pages. */
@Composable
fun DriveInRoot(graph: AppGraph) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val loaded by graph.settings.loaded.collectAsStateWithLifecycle()
    val reduced by rememberReducedMotion()
    DriveInTheme(
        day = settings.isDay(isSystemInDarkTheme()),
        rightHand = settings.driverSide == DriverSide.RIGHT,
        reducedMotion = reduced,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(DriveIn.colors.bg)
                // Nothing when the bars are hidden. A unit that keeps its own bar takes its room here.
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            // A moment of plain background beats a flash of the wrong side or theme.
            if (loaded) {
                DesignCanvas(Modifier.guardTaps(graph.tapGuard)) {
                    CompositionLocalProvider(LocalAppGraph provides graph, LocalFilmBounds provides graph.filmBounds) {
                        NavHost(graph)
                    }
                }
            }
        }
    }
}

fun AppSettings.isDay(systemIsNight: Boolean) = when (dayNight) {
    DayNight.AUTO -> !systemIsNight
    DayNight.DAY -> true
    DayNight.NIGHT -> false
}
