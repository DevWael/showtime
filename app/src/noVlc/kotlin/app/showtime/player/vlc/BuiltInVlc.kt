package app.showtime.player.vlc

import android.content.Context

/** This build has no VLC. The other file with this name is in `src/vlc`. */
object BuiltInVlc : VlcSource {
    override val there = false
    override fun load(context: Context): VlcLibrary? = null
}
