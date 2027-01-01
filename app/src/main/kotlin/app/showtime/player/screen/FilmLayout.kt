package app.showtime.player.screen

import androidx.compose.ui.geometry.Rect
import app.showtime.core.model.PictureFit

/**
 * Where the film is, in dp of the design canvas. [outer] is what can be seen of it; the picture itself can be larger and
 * is cut off there. Beside a panel it is a small version of the same, so "Fill screen" shows its effect there too.
 */
data class FilmLayout(val outer: Rect, val picture: Rect)

object FilmPlaces {
    /** The bar above and below. */
    const val BAR = 100f

    /** [shape] is width over height of the film. */
    fun full(width: Float, height: Float, shape: Float, fit: PictureFit): FilmLayout {
        val screen = Rect(0f, 0f, width, height)
        return if (fit == PictureFit.WHOLE_FILM) {
            inside(screen, shape).let { FilmLayout(it, it) }
        } else {
            FilmLayout(screen, around(screen, shape))
        }
    }

    /** Beside a panel: the same picture, as large as fits in [box]. */
    fun small(full: FilmLayout, box: Rect): FilmLayout {
        val outer = inside(box, full.outer.width / full.outer.height)
        val s = outer.width / full.outer.width
        return FilmLayout(
            outer,
            Rect(
                outer.left + (full.picture.left - full.outer.left) * s,
                outer.top + (full.picture.top - full.outer.top) * s,
                outer.left + (full.picture.right - full.outer.left) * s,
                outer.top + (full.picture.bottom - full.outer.top) * s,
            ),
        )
    }

    /** False when the film has the shape of the screen: then both ways to fit it are the same. */
    fun fitMatters(width: Float, height: Float, shape: Float) = kotlin.math.abs(shape / (width / height) - 1f) > 0.01f

    private fun inside(box: Rect, shape: Float): Rect {
        val w = minOf(box.width, box.height * shape)
        return centred(box, w, w / shape)
    }

    private fun around(box: Rect, shape: Float): Rect {
        val w = maxOf(box.width, box.height * shape)
        return centred(box, w, w / shape)
    }

    private fun centred(box: Rect, w: Float, h: Float): Rect {
        val x = box.left + (box.width - w) / 2
        val y = box.top + (box.height - h) / 2
        return Rect(x, y, x + w, y + h)
    }
}
