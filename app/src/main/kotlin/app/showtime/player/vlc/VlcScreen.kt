package app.showtime.player.vlc

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView

/** The view VLC draws on, and when it can. Main thread only. */
class VlcScreen(val view: TextureView, private val listener: Listener) : TextureView.SurfaceTextureListener {
    interface Listener {
        fun screenCame(surface: Surface, width: Int, height: Int)
        fun screenSized(width: Int, height: Int)

        /** A picture reached the screen. */
        fun screenDrew()
        fun screenWent()
    }

    var surface: Surface? = null
        private set
    val width get() = view.width
    val height get() = view.height

    fun follow() {
        view.surfaceTextureListener = this
        view.surfaceTexture?.let { onSurfaceTextureAvailable(it, view.width, view.height) }
    }

    /**
     * Gives the view back. VLC needs a moment to stop drawing, and until it has, nobody else can draw on the same
     * texture. So the view gets a new one, and the next player does not have to wait.
     */
    fun letGo() {
        if (view.surfaceTextureListener === this) {
            view.surfaceTextureListener = null
            if (view.isAvailable) view.setSurfaceTexture(SurfaceTexture(false))
        }
        forget()
    }

    private fun forget() {
        val old = surface ?: return
        surface = null
        listener.screenWent()
        old.release()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        forget()
        surface = Surface(texture).also { listener.screenCame(it, width, height) }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = listener.screenSized(width, height)
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = listener.screenDrew()

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        forget()
        return true
    }
}
