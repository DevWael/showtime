package app.showtime.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.showtime.core.model.PictureFit
import kotlin.math.max
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The way from a page into the film and back. The navigator says where the app is; this only follows, a few moments
 * later. Each part goes from 0, at the page, to 1, in the film. A tap half-way turns every part round where it is.
 *
 * [inFilm]: the app starts with a film open, for example after the system stopped it.
 *
 * What lies on top of what: the page, black, the picture in the air, the player.
 *
 * For the player:
 * - Set [playerLetsThrough] once its film and its black ground leave their place open while [filmThere] is below 1.
 *   Until then the whole player fades in over the picture after that has landed, and fades out as it leaves.
 * - Its controls and subtitles follow [controls] and [subtitle].
 * - It calls [filmShown] with the first picture of the film. Until then the one from the card stays.
 * - [lastPicture] hands over what the film shows when it closes, and [place] is where the film is on screen.
 */
class FilmFlight(inFilm: Boolean = false) {
    private val start = if (inFilm) 1f else 0f
    private val parts = mutableListOf<Part>()

    inner class Part(internal val opens: Move, internal val closes: Move) {
        internal val amount: Animatable<Float, AnimationVector1D> = Animatable(start)
        val value: Float get() = amount.value

        init {
            parts += this
        }
    }

    /** Where the picture is: in its card, or filling the screen. */
    val film = Part(Motion.HomeToFilm.film, Motion.FilmToHome.film)
    val backdrop = Part(Motion.HomeToFilm.backdrop, Motion.HomeToFilm.backdrop)
    val title = Part(Motion.HomeToFilm.title, Motion.FilmToHome.title)
    val shade = Part(Motion.HomeToFilm.shade, Motion.FilmToHome.shade)
    val frame = Part(Motion.HomeToFilm.frame, Motion.FilmToHome.frame)

    /** How far the menu and cards have moved off, and how much they have faded. */
    val page = Part(Motion.HomeToFilm.menuAndCards, Motion.FilmToHome.menuAndCards)
    val pageFade = Part(Motion.HomeToFilm.menuAndCards.fade, Motion.FilmToHome.menuAndCards.fade)
    val controls = Part(Motion.HomeToFilm.controls, Motion.FilmToHome.controls)
    val subtitle = Part(Motion.HomeToFilm.subtitle, Motion.FilmToHome.subtitle)

    /** The film itself over the picture in the air, or the whole player when nothing flies. */
    private val cover = Animatable(start)

    private class Picture(val spot: FilmSpot, val videoId: Long, val from: Rect, val screen: Size, val painter: Painter)

    private var picture by mutableStateOf<Picture?>(null)
    private var shown by mutableStateOf(false)
    private var screen: LayoutCoordinates? = null

    var playerLetsThrough by mutableStateOf(false)

    /** Gives what is on screen of the film at this moment, or null. */
    var lastPicture: (() -> ImageBitmap?)? = null

    /** Where the film is, in pixels of the whole screen. Null: worked out from the shape of the picture. */
    var place: Rect? = null

    /** From 0 to 1 the film takes the place of the picture in the air. Always 1 when nothing flies. */
    val filmThere: Float get() = if (picture == null) 1f else cover.value

    /** The first picture of the film is on screen, or will be by the next frame. */
    fun filmShown() {
        shown = true
    }

    /** How much of the player is to be seen. */
    internal val player: Float get() = if (picture != null && playerLetsThrough) 1f else cover.value

    /** False while the player is still on its way out. */
    internal val playerGone: Boolean
        get() = cover.value == 0f && (picture == null || !playerLetsThrough || controls.value == 0f && subtitle.value == 0f)

    /** The page cannot be seen yet, or not any more. */
    internal val pageHidden: Boolean get() = if (picture != null) pageFade.value == 1f else cover.value == 1f
    internal val pageCovered: Boolean get() = if (picture != null) backdrop.value == 1f && pageFade.value == 1f else cover.value == 1f

    /** Where the picture in the air is: 0 in its card, 1 filling the screen. Null when nothing flies. */
    internal val flying: Float? get() = if (picture == null) null else film.value

    internal fun isOf(spot: FilmSpot) = picture?.spot === spot
    internal fun inTheAir(spot: FilmSpot) = isOf(spot) && film.value > LANDED

    internal fun on(screen: LayoutCoordinates) {
        this.screen = screen
    }

    internal suspend fun open(videoId: Long, bounds: FilmBounds, reduced: Boolean) {
        val now = picture
        if (now == null || now.videoId != videoId) {
            picture = null
            shown = false
            place = null
            // When a film is still on its way home, what is left of that goes on from where it is.
            for (part in listOf(film, title, shade, frame)) part.amount.snapTo(0f)
            if (!reduced && cover.value == 0f) picture = pictureOf(videoId, bounds, null)
        }
        if (picture == null) {
            // Nothing to grow from. The player comes as one, and the page stays as it is below.
            controls.amount.snapTo(1f)
            subtitle.amount.snapTo(1f)
            cover.animateTo(1f, (if (reduced) Motion.Reduced.homeAndFilm else Motion.page).spec())
        } else {
            coroutineScope { for (part in parts) launch { part.amount.animateTo(1f, part.opens.spec()) } }
            if (playerLetsThrough) withTimeoutOrNull(FILM_AT_MOST_MS) { snapshotFlow { shown }.first { it } }
            cover.animateTo(1f, Motion.page.spec())
        }
        set(1f)
        cover.snapTo(1f)
        picture = null
    }

    /** [back] is false when the film makes way for another page than the one it was opened from. */
    internal suspend fun close(videoId: Long, bounds: FilmBounds, reduced: Boolean, back: Boolean) {
        val now = picture
        val turnsRound = now != null && back && now.videoId == videoId
        if (!turnsRound) {
            // From the film itself. Half-way is only possible when another film or page has come in between.
            val next = if (back && !reduced && (now != null || cover.value == 1f)) pictureOf(videoId, bounds, lastPicture?.invoke()) else null
            if (next != null) set(1f)
            picture = next
        } else if (cover.value > 0f) {
            lastPicture?.invoke()?.let { picture = Picture(now.spot, videoId, now.from, now.screen, BitmapPainter(it)) }
        }
        if (picture == null) {
            set(0f)
            controls.amount.snapTo(1f)
            subtitle.amount.snapTo(1f)
            cover.animateTo(0f, (if (reduced) Motion.Reduced.homeAndFilm else Motion.FilmToHome.crossfade).spec())
        } else {
            coroutineScope {
                if (playerLetsThrough) cover.snapTo(0f) else launch { cover.animateTo(0f, Motion.FilmToHome.controls.spec()) }
                for (part in parts) launch { part.amount.animateTo(0f, part.closes.spec()) }
            }
        }
        rest()
    }

    /** Another page came while the picture was on its way back: there is no card for it any more. */
    internal suspend fun leave() {
        picture = null
        cover.snapTo(0f)
        coroutineScope { for (part in parts) launch { part.amount.animateTo(0f, Motion.page.spec()) } }
        rest()
    }

    private suspend fun rest() {
        picture = null
        set(0f)
        cover.snapTo(0f)
    }

    private suspend fun set(value: Float) = parts.forEach { it.amount.snapTo(value) }

    private fun pictureOf(videoId: Long, bounds: FilmBounds, now: ImageBitmap?): Picture? {
        val screen = screen?.takeIf { it.isAttached } ?: return null
        val spot = bounds.of(videoId, screen) ?: return null
        val from = spot.rect(screen) ?: return null
        return Picture(spot, videoId, from, screen.size.toSize(), now?.let(::BitmapPainter) ?: spot.picture ?: return null)
    }

    internal fun DrawScope.drawPicture(fit: PictureFit) {
        val now = picture ?: return
        val t = film.value
        if (t <= LANDED) return
        val natural = now.painter.intrinsicSize.takeIf { it.isSpecified && it.width > 0 && it.height > 0 } ?: size
        // The window changed its size on the way: the card is somewhere else now.
        val from = if (now.screen == size) now.from else screen?.let(now.spot::rect) ?: now.from
        val rect = lerp(from, place ?: landing(natural.width / natural.height, fit), t)
        val corner = now.spot.radius.toPx() * (1 - t)
        val aside = now.spot.aside.toPx() * (1 - t)
        clipPath(Path().apply { addRoundRect(RoundRect(rect, CornerRadius(corner))) }) {
            drawRect(Color.Black, rect.topLeft, rect.size)
            val scale = max(rect.width / natural.width, rect.height / natural.height)
            val drawn = natural * scale
            translate(rect.left + (rect.width - drawn.width) / 2 + aside, rect.top + (rect.height - drawn.height) / 2) {
                with(now.painter) { draw(drawn) }
            }
            if (aside != 0f) {
                // The soft edge it has there closes up as the picture fills its place.
                val edge = rect.width * .3f * (1 - t)
                val dark = listOf(Color.Black, Color.Transparent)
                drawRect(
                    if (aside > 0) Brush.horizontalGradient(dark, rect.left + aside, rect.left + aside + edge)
                    else Brush.horizontalGradient(dark.reversed(), rect.right + aside - edge, rect.right + aside),
                    rect.topLeft, rect.size,
                )
            }
            val over = now.spot.over
            if (over != null && shade.value < 1f) inset(rect.left, rect.top, size.width - rect.right, size.height - rect.bottom) { over() }
        }
    }

    private fun DrawScope.landing(shape: Float, fit: PictureFit): Rect {
        if (fit == PictureFit.FILL_SCREEN) return Rect(0f, 0f, size.width, size.height)
        val w = minOf(size.width, size.height * shape)
        val h = w / shape
        return Rect((size.width - w) / 2, (size.height - h) / 2, (size.width + w) / 2, (size.height + h) / 2)
    }

    private companion object {
        /** So near its place that the card can take it back: less than a pixel. */
        const val LANDED = 0.004f

        /** A film that has shown nothing by then is left to the player. */
        const val FILM_AT_MOST_MS = 3_000L
    }
}

private operator fun Size.times(by: Float) = Size(width * by, height * by)

val LocalFilmFlight = staticCompositionLocalOf { FilmFlight() }

/** How far what is in here stands below its own place at this moment, in pixels. */
internal val LocalMoved = staticCompositionLocalOf<() -> Float> { { 0f } }

/** The picture in the air and the black behind it. Taps go through both. */
@Composable
internal fun FlyingPicture(flight: FilmFlight, fit: PictureFit) = Canvas(Modifier.fillMaxSize()) {
    if (flight.backdrop.value > 0f) drawRect(Color.Black, alpha = flight.backdrop.value)
    with(flight) { drawPicture(fit) }
}

/** Cards, or a whole page: they sink a little and fade when a film grows out of one of them. */
@Composable
fun SinksAway(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val flight = LocalFilmFlight.current
    val distance = with(LocalDensity.current) { Motion.CARD_DISTANCE.dp.toPx() }
    val moved = remember(flight, distance) { { flight.page.value * distance } }
    Box(
        modifier.graphicsLayer {
            translationY = moved()
            alpha = 1f - flight.pageFade.value
        },
    ) { CompositionLocalProvider(LocalMoved provides moved, content = content) }
}

/** The main menu slides out at its own side. */
@Composable
internal fun Modifier.slidesAside(): Modifier {
    val flight = LocalFilmFlight.current
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    return graphicsLayer {
        val out = flight.page.value * Motion.MENU_DISTANCE.dp.toPx()
        translationX = if (mirrored) out else -out
        alpha = 1f - flight.pageFade.value
    }
}
