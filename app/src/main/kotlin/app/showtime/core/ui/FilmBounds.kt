package app.showtime.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The pictures of films that are on screen, so one can grow into the player and shrink back into the same card.
 * A film may have several pictures (Home's big one and a card), so the one tapped last wins.
 */
class FilmBounds {
    private val spots = LinkedHashSet<FilmSpot>()
    private var tapped: FilmSpot? = null

    /** What moves between them and the player. */
    internal var flight: FilmFlight? = null

    /** Null when no picture of this film is whole inside [screen]; then crossfade. */
    internal fun of(videoId: Long, screen: LayoutCoordinates): FilmSpot? =
        (listOfNotNull(tapped) + spots.toList().asReversed())
            .firstOrNull { it.videoId == videoId && it.picture != null && it.seenIn(screen) }

    internal fun put(spot: FilmSpot) {
        spots += spot
    }

    internal fun tap(spot: FilmSpot) {
        tapped = spot
    }

    internal fun remove(spot: FilmSpot) {
        spots -= spot
        if (tapped == spot) tapped = null
    }
}

val LocalFilmBounds = staticCompositionLocalOf { FilmBounds() }

/** One picture's place in [FilmBounds]. Call [tapped] before opening the player from it. */
class FilmSpot internal constructor(
    private val bounds: FilmBounds,
    private val flight: FilmFlight,
    internal val videoId: Long?,
    private val moved: () -> Float,
) {
    internal var at: LayoutCoordinates? = null
    internal var radius: Dp = 0.dp

    /** What is in it. Null until it is loaded: then there is nothing to fly. */
    internal var picture: Painter? = null

    /** How far the picture stands off inside its own edges, with dark beside it: to the right, or below 0 to the left. */
    internal var aside: Dp = 0.dp

    /** Drawn over the picture as it comes back, such as the shade behind the words at Home. */
    internal var over: (DrawScope.() -> Unit)? = null

    fun tapped() = bounds.tap(this)

    /** True while the picture is in the air, so that it is not seen twice. */
    val away: Boolean get() = flight.inTheAir(this)

    /** How much there is of the words and marks on it: 1 at rest, 0 while its picture is away. */
    val words: Float get() = if (flight.isOf(this)) 1f - flight.title.value else 1f
    val shade: Float get() = if (flight.isOf(this)) 1f - flight.shade.value else 1f
    val frame: Float get() = if (flight.isOf(this)) 1f - flight.frame.value else 1f

    /** True when the film opens from here or comes back to here. */
    val flying: Boolean get() = flight.isOf(this)

    /** Where it is at rest, also while the cards around it are still on their way. */
    internal fun rect(screen: LayoutCoordinates): Rect? = at?.takeIf { it.isAttached && screen.isAttached }
        ?.let { screen.localBoundingBoxOf(it, clipBounds = false).translate(0f, -moved()) }
        ?.takeIf { it.width > 0 && it.height > 0 }

    internal fun seenIn(screen: LayoutCoordinates): Boolean {
        val whole = rect(screen) ?: return false
        val seen = screen.localBoundingBoxOf(at ?: return false, clipBounds = true)
        return seen.width > whole.width - 2 && seen.height > whole.height - 2 && whole.left > -2 && whole.top > -2 &&
            whole.right < screen.size.width + 2 && whole.bottom < screen.size.height + 2
    }

    internal fun appear() {
        if (videoId != null) bounds.put(this)
    }

    internal fun forget() = bounds.remove(this)
}

/** Goes on the picture itself. [radius] is the corner it has there. */
internal fun Modifier.filmSpot(spot: FilmSpot, radius: Dp): Modifier = onGloballyPositioned {
    spot.at = it
    spot.radius = radius
}

@Composable
fun rememberFilmSpot(videoId: Long?): FilmSpot {
    val bounds = LocalFilmBounds.current
    val flight = LocalFilmFlight.current
    val moved = LocalMoved.current
    val spot = remember(bounds, flight, videoId, moved) { FilmSpot(bounds, flight, videoId, moved) }
    DisposableEffect(spot) {
        spot.appear()
        onDispose { spot.forget() }
    }
    return spot
}
