package app.showtime.core.nav

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.core.model.AppSettings
import app.showtime.core.model.DayNight
import app.showtime.core.model.DriverSide
import app.showtime.core.ui.DesignCanvas
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeTheme
import app.showtime.core.ui.KeepBrightness
import app.showtime.core.ui.LocalFilmBounds
import app.showtime.core.ui.Motion
import app.showtime.core.ui.StartScreen
import app.showtime.core.ui.blockTouch
import app.showtime.core.ui.guardTaps
import app.showtime.core.ui.rememberReducedMotion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The app, from the window down: settings, theme, design canvas, double-tap guard, pages. */
@Composable
fun ShowtimeRoot(graph: AppGraph) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val loaded by graph.settings.loaded.collectAsStateWithLifecycle()
    val reduced by rememberReducedMotion()
    KeepBrightness(settings.brightness)
    ShowtimeTheme(
        day = settings.isDay(isSystemInDarkTheme()),
        rightHand = settings.driverSide == DriverSide.RIGHT,
        reducedMotion = reduced,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Showtime.colors.bg)
                // Nothing when the bars are hidden. A unit that keeps its own bar takes its room here.
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            // Not before the settings are read: that would flash the wrong side or theme.
            if (loaded) {
                DesignCanvas(Modifier.guardTaps(graph.tapGuard)) {
                    CompositionLocalProvider(LocalAppGraph provides graph, LocalFilmBounds provides graph.filmBounds) {
                        NavHost(graph)
                    }
                }
            }
            Start(graph, loaded)
        }
    }
}

/** The start picture, over Home while that gets ready. Once gone it does not come back. */
@Composable
private fun Start(graph: AppGraph, loaded: Boolean) {
    var done by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(loaded) {
        if (!loaded || done) return@LaunchedEffect
        withTimeoutOrNull(Motion.Start.AT_MOST_MS) {
            graph.modules.all.forEach { module -> module.readyForHome.first { it } }
        }
        done = true
    }
    val shown by animateFloatAsState(if (done) 0f else 1f, Motion.page.spec(), label = "start")
    if (shown > 0f) StartScreen(Modifier.blockTouch(true).graphicsLayer { alpha = shown })
}

fun AppSettings.isDay(systemIsNight: Boolean) = when (dayNight) {
    DayNight.AUTO -> !systemIsNight
    DayNight.DAY -> true
    DayNight.NIGHT -> false
}
