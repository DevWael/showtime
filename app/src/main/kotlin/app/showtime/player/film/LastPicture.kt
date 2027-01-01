package app.showtime.player.film

import android.graphics.Bitmap
import android.view.TextureView
import app.showtime.R

/** The last picture of a film, on its way back into the card. A player that empties its view as it goes keeps it here first. */
object LastPicture {
    /** More than this is not worth the wait on a slow unit. */
    private const val WIDEST = 1280f

    fun keep(view: TextureView) = view.setTag(R.id.film_last_picture, copy(view))
    fun forget(view: TextureView) = view.setTag(R.id.film_last_picture, null)

    /** What was kept, else what the view shows. */
    fun of(view: TextureView): Bitmap? = view.getTag(R.id.film_last_picture) as? Bitmap ?: copy(view)

    private fun copy(view: TextureView): Bitmap? {
        if (!view.isAvailable || view.width <= 0 || view.height <= 0) return null
        val by = minOf(1f, WIDEST / view.width)
        return runCatching { view.getBitmap((view.width * by).toInt(), (view.height * by).toInt().coerceAtLeast(1)) }.getOrNull()
    }
}
