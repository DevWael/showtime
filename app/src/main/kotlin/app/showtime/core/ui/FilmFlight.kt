package app.showtime.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.util.lerp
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
 * - Its controls and subtitles follow [controlsSeen] and [subtitleSeen], and nobody can use it while [playerUnseen].
 * - It calls [filmShown] with the first picture of the film. Until then the one from the card stays.
 * - [view] says where its film is on screen, and hands over what it shows when it closes.
 */
class FilmFlight(inFilm: Boolean = false) {
    private val atFirst = if (inFilm) 1f else 0f
    private val parts = mutableListOf<Part>()

    inner class Part(internal val opens: Move, internal val closes: Move) {
        internal val amount: Animatable<Float, AnimationVector1D> = Animatable(atFirst)
        val value: Float get() = amount.value

        init {
            parts += this
        }
    }

    /** Where the picture is: in its card, or filling the screen. */
    val film = Part(Motion.HomeToFilm.film, Motion.FilmToHome.film)
    val backdrop = Part(Motion.HomeToFilm.backdrop, Motion.FilmToHome.backdrop)
    val title = Part(Motion.HomeToFilm.title, Motion.FilmToHome.title)
    val shade = Part(Motion.HomeToFilm.shade, Motion.FilmToHome.shade)
    val frame = Part(Motion.HomeToFilm.frame, Motion.FilmToHome.frame)

    /** How far the menu and cards have moved off, and how much they have faded. */
    val page = Part(Motion.HomeToFilm.menuAndCards, Motion.FilmToHome.menuAndCards)
    val pageFade = Part(Motion.HomeToFilm.menuAndCards.fade, Motion.FilmToHome.menuAndCards.fade)
    val controls = Part(Motion.HomeToFilm.controls, Motion.FilmToHome.controls)
    val subtitle = Part(Motion.HomeToFilm.subtitle, Motion.FilmToHome.subtitle)

    /** The film itself over the picture in the air, or the whole player when nothing flies. */
    private val cover = Animatable(atFirst)

    /** How much of the picture in the air is to be seen. Less than 1 only when it has nowhere to go any more. */
    private val seen = Animatable(1f)
    internal val pictureSeen: Float get() = seen.value

    /** [end] is how the film was when it closed. While it opens that is not known yet, and asked of the player each time. */
    private class Picture(val spot: FilmSpot, val videoId: Long, val from: Rect, val screen: Size, val painter: Painter, val end: End? = null)

    private class End(val place: Rect, val corner: Float, val dim: Float)

    /** From 0 to 1 the film as it opens takes over from how it was when it closed, after a tap on its way home. */
    private val anew = Animatable(0f)

    /** What the player knows of the film on screen. Sizes are pixels of the whole screen. */
    interface View {
        val videoId: Long?
        val place: Rect
        val corner: Float

        /** How much of its light is taken away. */
        val dim: Float

        /** Something else lies over all of it, such as the end page: then nothing flies. */
        val covered: Boolean

        /** What it shows at this moment, or null when that cannot be had. */
        fun picture(): ImageBitmap?
    }

    var view: View? = null

    private var picture by mutableStateOf<Picture?>(null)
    internal var shown by mutableStateOf(false)
        private set

    /** The picture has landed, and stays until the film calls [filmShown]. */
    var waits by mutableStateOf(false)
        internal set
    private var screen: LayoutCoordinates? = null

    var playerLetsThrough by mutableStateOf(false)

    /** From 0 to 1 the film takes the place of the picture in the air. Always 1 when nothing flies. */
    val filmThere: Float get() = if (picture == null) 1f else cover.value

    /** The first picture of the film is on screen, or will be by the next frame. */
    fun filmShown() {
        shown = true
    }

    val controlsSeen: Float get() = if (picture == null) 1f else controls.value
    val subtitleSeen: Float get() = if (picture == null) 1f else subtitle.value

    /** The player is open, and nothing of it can be seen yet. */
    val playerUnseen: Boolean get() = screen != null && (player == 0f || picture != null && controls.value == 0f)

    /** The film that flies, or null. */
    internal val flyingId: Long? get() = picture?.videoId

    /** How much of the player is to be seen. */
    internal val player: Float get() = if (picture != null && playerLetsThrough) seen.value else cover.value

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

    /** Null when the app's window is gone. */
    internal fun on(screen: LayoutCoordinates?) {
        this.screen = screen
    }

    /** Also called when it is open already: then it does nothing, or brings to its end what was stopped half-way. */
    internal suspend fun open(videoId: Long, bounds: FilmBounds, reduced: Boolean) {
        val now = picture
        if (now == null && cover.value == 1f && parts.all { it.value == 1f }) return
        if (now == null || now.videoId != videoId) {
            picture = null
            shown = false
            // When a film is still on its way home, what is left of that goes on from where it is.
            for (part in listOf(film, title, shade, frame)) part.amount.snapTo(0f)
            seen.snapTo(1f)
            anew.snapTo(0f)
            if (!reduced && cover.value == 0f) picture = pictureOf(videoId, bounds, null)
        }
        if (picture == null) {
            // Nothing to grow from. The player comes as one, and the page stays as it is below.
            controls.amount.snapTo(1f)
            subtitle.amount.snapTo(1f)
            cover.animateTo(1f, (if (reduced) Motion.Reduced.homeAndFilm else Motion.page).spec())
        } else {
            coroutineScope {
                launch { seen.animateTo(1f, Motion.page.spec()) }
                // What is left of the player from before is black by now.
                launch { cover.animateTo(0f, Motion.page.spec()) }
                for (part in parts) launch { part.amount.animateTo(1f, part.opens.spec()) }
                launch { anew.animateTo(1f, film.opens.spec()) }
            }
            // The player is black until the film has its first picture. The card's own stays until then.
            waits = true
            try {
                withTimeoutOrNull(FILM_AT_MOST_MS) { snapshotFlow { shown }.first { it } }
            } finally {
                waits = false
            }
            cover.animateTo(1f, Motion.page.spec())
        }
        set(1f)
        cover.snapTo(1f)
        picture = null
    }

    /** [back] is false when the film makes way for another page than the one it was opened from. */
    internal suspend fun close(videoId: Long, bounds: FilmBounds, reduced: Boolean, back: Boolean) {
        shown = false
        val now = picture
        val turnsRound = now != null && back && now.videoId == videoId
        when {
            turnsRound -> {
                // Turned round before it had left its old end behind: it is still somewhere between the two.
                val between = now!!.end != null && anew.value < 1f
                val last = if (cover.value > 0f) view?.takeIf { it.videoId == videoId }?.picture() else null
                picture = Picture(now.spot, videoId, now.from, now.screen, last?.let(::BitmapPainter) ?: now.painter, if (between) now.end else endOf(videoId))
                if (!between) anew.snapTo(0f)
            }
            // Half-way into a film, and then another film or page came in between.
            now != null -> return fadeAway()
            cover.value == 1f -> {
                picture = if (back && !reduced && view?.covered != true) pictureOf(videoId, bounds, view?.takeIf { it.videoId == videoId }) else null
                set(if (picture != null) 1f else 0f)
                anew.snapTo(0f)
                seen.snapTo(1f)
            }
        }
        if (picture == null) {
            controls.amount.snapTo(1f)
            subtitle.amount.snapTo(1f)
            coroutineScope {
                for (part in parts - controls - subtitle) launch { part.amount.animateTo(0f, Motion.page.spec()) }
                cover.animateTo(0f, (if (reduced) Motion.Reduced.homeAndFilm else Motion.FilmToHome.crossfade).spec())
            }
        } else {
            coroutineScope {
                launch { seen.animateTo(1f, Motion.page.spec()) }
                if (playerLetsThrough) cover.snapTo(0f) else launch { cover.animateTo(0f, Motion.FilmToHome.controls.spec()) }
                for (part in parts) launch { part.amount.animateTo(0f, part.closes.spec()) }
            }
        }
        rest()
    }

    /** Another page came while the film was on its way back: there is no card for it any more. */
    internal suspend fun leave() = fadeAway()

    /** What is in the air fades where it is, with the player, and the page comes back as far as it had gone. */
    private suspend fun fadeAway() {
        if (picture != null || cover.value > 0f || parts.any { it.value > 0f }) {
            coroutineScope {
                launch { seen.animateTo(0f, Motion.page.spec()) }
                launch { cover.animateTo(0f, Motion.page.spec()) }
                for (part in parts - film) launch { part.amount.animateTo(0f, Motion.page.spec()) }
            }
        }
        rest()
    }

    private suspend fun rest() {
        picture = null
        set(0f)
        cover.snapTo(0f)
        seen.snapTo(1f)
    }

    private suspend fun set(value: Float) = parts.forEach { it.amount.snapTo(value) }

    private fun endOf(videoId: Long) = view?.takeIf { it.videoId == videoId }?.let { End(it.place, it.corner, it.dim) }

    private fun pictureOf(videoId: Long, bounds: FilmBounds, now: View?): Picture? {
        val screen = screen?.takeIf { it.isAttached } ?: return null
        val spot = bounds.of(videoId, screen) ?: return null
        val from = spot.rect(screen) ?: return null
        val painter = now?.picture()?.let(::BitmapPainter) ?: spot.picture ?: return null
        return Picture(spot, videoId, from, screen.size.toSize(), painter, if (now != null) endOf(videoId) else null)
    }

    internal fun DrawScope.drawPicture(fit: PictureFit) {
        val now = picture ?: return
        val t = film.value
        if (t <= LANDED) return
        val natural = now.painter.intrinsicSize.takeIf { it.isSpecified && it.width > 0 && it.height > 0 } ?: size
        val live = endOf(now.videoId)
        val full = live?.place ?: landing(natural.width / natural.height, fit)
        val end = now.end?.let {
            End(lerp(it.place, full, anew.value), lerp(it.corner, live?.corner ?: 0f, anew.value), lerp(it.dim, live?.dim ?: 0f, anew.value))
        } ?: live
        val rect = rectOf(now, size, end?.place ?: full)
        val corner = lerp(now.spot.radius.toPx(), end?.corner ?: 0f, t)
        val aside = now.spot.aside.toPx() * (1 - t)
        clipPath(Path().apply { addRoundRect(RoundRect(rect, CornerRadius(corner))) }) {
            drawRect(Color.Black, rect.topLeft, rect.size)
            val scale = max(rect.width / natural.width, rect.height / natural.height)
            val drawn = natural * scale
            translate(rect.left + (rect.width - drawn.width) / 2 + aside, rect.top + (rect.height - drawn.height) / 2) {
                with(now.painter) { draw(drawn) }
            }
            // The film may be dark, because it is paused or because it is night. The card never is.
            if (end != null && end.dim > 0f) drawRect(Color.Black, rect.topLeft, rect.size, alpha = end.dim * t)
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

    /** Between the card and [landing]. When the window changed its size on the way, the card is somewhere else now. */
    private fun rectOf(now: Picture, size: Size, landing: Rect): Rect {
        val from = if (now.screen == size) now.from else screen?.let(now.spot::rect) ?: now.from
        return lerp(from, landing, film.value).also { at = it }
    }

    /** Where it set off, or will land. */
    internal val start: Rect? get() = picture?.from

    /** Where the picture was drawn last. */
    internal var at: Rect? = null
        private set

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
internal fun FlyingPicture(flight: FilmFlight, fit: PictureFit) {
    Canvas(Modifier.fillMaxSize()) {
        if (flight.backdrop.value > 0f) drawRect(Color.Black, alpha = flight.backdrop.value)
    }
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = flight.pictureSeen }) { with(flight) { drawPicture(fit) } }
}

/** [now], but as it was before a film took off for as long as that is in the air: it has to come down in the same place. */
@Composable
fun <T : Any> heldInFlight(now: T?): T? {
    val flight = LocalFilmFlight.current
    val flies by remember(flight) { derivedStateOf { flight.flying != null } }
    val held = remember { arrayOfNulls<Any>(1) }
    if (!flies || held[0] == null) held[0] = now
    @Suppress("UNCHECKED_CAST")
    return held[0] as T?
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
