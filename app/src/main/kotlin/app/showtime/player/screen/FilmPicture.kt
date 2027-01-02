package app.showtime.player.screen

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.TextureView
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import app.showtime.core.model.PictureColours
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.Showtime
import app.showtime.player.film.LastPicture

/** Draws the film itself. Tests put a picture here. */
typealias FilmSurface = @Composable (player: Player?, colours: PictureColours, modifier: Modifier) -> Unit

/** The view the film is drawn on, to take a picture of it as it closes. */
class FilmShot {
    internal var view: TextureView? = null

    /** The film that has been on it. A view that never showed this one has nothing to give. */
    var of: Long? = null

    /** How much light is taken from the film at this moment. */
    internal var dark: () -> Float = { 0f }

    /**
     * Also just after the player has let go of the view: that keeps its last picture until it goes itself, and VLC puts it in
     * [LastPicture]. The view's own colours are in it, on every Android from 10 on.
     */
    fun take(film: Long?): ImageBitmap? {
        val from = view?.takeIf { film != null && film == of } ?: return null
        return LastPicture.of(from)?.asImageBitmap()
    }
}

val LocalFilmShot = staticCompositionLocalOf { FilmShot() }

/**
 * The film on a view that can shrink, get round corners and change its colours together with everything else on screen,
 * which the faster SurfaceView cannot.
 */
val RealFilmSurface: FilmSurface = { player, colours, modifier ->
    val shot = LocalFilmShot.current
    AndroidView(
        factory = { context -> TextureView(context).also { shot.view = it } },
        modifier,
        onRelease = {
            it.tag = null
            if (shot.view === it) shot.view = null
        },
        update = { view ->
            val before = view.tag as? Player
            if (before !== player) {
                before?.clearVideoTextureView(view)
                if (player != null) {
                    // From here on it is empty, until this player shows something.
                    LastPicture.forget(view)
                    shot.of = null
                    player.setVideoTextureView(view)
                }
                view.tag = player
            }
            view.setLayerType(View.LAYER_TYPE_HARDWARE, if (colours == PictureColours.VIVID) VIVID else null)
        },
    )
}

/** A quarter more colour and a little more contrast. */
private val VIVID = Paint().apply {
    val more = 1.06f
    val middle = (1 - more) * 128
    colorFilter = ColorMatrixColorFilter(
        ColorMatrix().apply {
            setSaturation(1.25f)
            postConcat(ColorMatrix(floatArrayOf(more, 0f, 0f, 0f, middle, 0f, more, 0f, 0f, middle, 0f, 0f, more, 0f, middle, 0f, 0f, 0f, 1f, 0f)))
        },
    )
}

/** How much of the film's light is taken away. The pictures in the design keep 42 percent of it while paused. */
object Dimming {
    private const val PAUSED = 0.58f

    /** Enough to be easy on the eyes in a dark car, and everything can still be seen. */
    private const val NIGHT = 0.2f

    fun of(paused: Boolean, whenPaused: Boolean, night: Boolean, atNight: Boolean): Float = maxOf(
        if (paused && whenPaused) PAUSED else 0f,
        if (night && atNight) NIGHT else 0f,
    )
}

/**
 * The film in its place. It is laid out once for the whole screen and then only moved and made smaller, by [beside]: 0 is
 * the whole screen and 1 is next to a panel.
 */
@Composable
fun FilmPicture(
    surface: FilmSurface,
    player: Player?,
    colours: PictureColours,
    visible: Boolean,
    full: FilmLayout,
    small: FilmLayout,
    beside: () -> Float,
    dim: Float,
    preview: Bitmap?,
    previewing: Boolean,
    /** The film of the preview. */
    film: Any?,
    /** Something else has been in its place until now, so it need not come out of the black. */
    atOnce: Boolean = false,
) {
    val reduced = LocalReducedMotion.current
    // The first film may come paused, and is dark from the start then.
    val known = remember { booleanArrayOf(false) }
    val comes = !known[0] && film != null
    SideEffect { if (film != null) known[0] = true }
    val dark by animateFloatAsState(
        dim,
        when {
            previewing || comes -> Motion.pauseDim.copy(ms = 0).spec()
            reduced -> Motion.Reduced.dim.spec()
            else -> Motion.pauseDim.spec()
        },
        label = "dim",
    )
    val shade = LocalFilmShot.current
    SideEffect { shade.dark = { dark } }
    val black by animateFloatAsState(
        if (visible) 0f else 1f,
        when {
            atOnce -> Motion.NextFilm.into.copy(ms = 0, after = 0)
            visible -> Motion.NextFilm.into.copy(after = 0)
            else -> Motion.NextFilm.out
        }.spec(),
        label = "film comes",
    )
    // The last picture stays a moment longer, until the film itself has got there.
    val over by animateFloatAsState(
        if (previewing) 1f else 0f,
        if (previewing) Motion.dragEnds.copy(ms = 0).spec() else Motion.dragEnds.copy(after = 200).spec(),
        label = "preview",
    )
    var last by remember(film) { mutableStateOf<Bitmap?>(null) }
    if (preview != null) last = preview
    val gone = !previewing && over == 0f
    LaunchedEffect(gone) { if (gone) last = null }

    Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        Box(
            Modifier
                .graphicsLayer {
                    val t = beside()
                    val scale = lerp(1f, small.outer.width / full.outer.width, t)
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = lerp(full.outer.left, small.outer.left, t) * density
                    translationY = lerp(full.outer.top, small.outer.top, t) * density
                    scaleX = scale
                    scaleY = scale
                    clip = true
                    shape = RoundedCornerShape((24 * t / scale).dp)
                }
                .requiredSize(full.outer.width.dp, full.outer.height.dp)
                .background(Color.Black),
            contentAlignment = AbsoluteAlignment.TopLeft,
        ) {
            val place = Modifier
                .absoluteOffset((full.picture.left - full.outer.left).dp, (full.picture.top - full.outer.top).dp)
                .requiredSize(full.picture.width.dp, full.picture.height.dp)
            surface(player, colours, place)
            val shot = last
            if (shot != null && over > 0f) {
                Image(
                    remember(shot) { shot.asImageBitmap() }, null,
                    place.graphicsLayer { alpha = over },
                    contentScale = ContentScale.Crop,
                )
            }
            Box(
                Modifier.fillMaxSize().drawBehind {
                    if (dark > 0f) drawRect(Color.Black, alpha = dark)
                    if (black > 0f) drawRect(Color.Black, alpha = black)
                },
            )
        }
    }
}

/** Black behind the film, and the page's own colour beside a panel. */
@Composable
fun Stage(beside: () -> Float) {
    val page = Showtime.colors.bg
    Box(
        Modifier.fillMaxSize().drawBehind {
            drawRect(Color.Black)
            drawRect(page, alpha = beside().coerceIn(0f, 1f))
        },
    )
}
