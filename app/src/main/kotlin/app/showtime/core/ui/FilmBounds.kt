package app.showtime.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp

/**
 * Where each film's picture is on screen, so it can grow into the player and shrink back into the same card.
 * A film may have several pictures (Home's big one and a card), so the one tapped last wins.
 */
class FilmBounds {
    data class Place(val rect: Rect, val radius: Dp)

    private class Spot(val videoId: Long, var place: Place?)

    private val spots = LinkedHashMap<Any, Spot>()
    private var tapped: Any? = null

    /** Null when no picture of this film is on screen; then crossfade. */
    fun of(videoId: Long): Place? =
        spots[tapped]?.takeIf { it.videoId == videoId }?.place
            ?: spots.values.lastOrNull { it.videoId == videoId && it.place != null }?.place

    internal fun put(key: Any, videoId: Long, place: Place) {
        spots[key] = Spot(videoId, place.takeIf { it.rect.width > 0 && it.rect.height > 0 })
    }

    internal fun tap(key: Any) {
        tapped = key
    }

    internal fun remove(key: Any) {
        spots.remove(key)
        if (tapped == key) tapped = null
    }
}

val LocalFilmBounds = staticCompositionLocalOf { FilmBounds() }

/** One picture's place in [FilmBounds]. Call [tapped] before opening the player from it. */
class FilmSpot internal constructor(private val bounds: FilmBounds, private val videoId: Long?) {
    fun tapped() = bounds.tap(this)
    internal fun at(rect: Rect, radius: Dp) {
        if (videoId != null) bounds.put(this, videoId, FilmBounds.Place(rect, radius))
    }

    internal fun forget() = bounds.remove(this)
}

/** Goes on the picture itself. [radius] is the corner it has there. */
fun Modifier.filmSpot(spot: FilmSpot, radius: Dp): Modifier =
    onGloballyPositioned { spot.at(it.boundsInRoot(), radius) }

@Composable
fun rememberFilmSpot(videoId: Long?): FilmSpot {
    val bounds = LocalFilmBounds.current
    val spot = remember(bounds, videoId) { FilmSpot(bounds, videoId) }
    DisposableEffect(spot) { onDispose { spot.forget() } }
    return spot
}
