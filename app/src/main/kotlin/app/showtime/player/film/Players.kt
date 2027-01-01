@file:OptIn(UnstableApi::class)

package app.showtime.player.film

import android.content.Context
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import app.showtime.player.subtitles.CueRenderer
import app.showtime.player.subtitles.CueStore

/** Makes the player. Tests put in one that needs no screen or loudspeaker. */
fun interface Players {
    fun make(context: Context, files: DataSource.Factory, inside: CueStore): ExoPlayer
}

object RealPlayers : Players {
    override fun make(context: Context, files: DataSource.Factory, inside: CueStore): ExoPlayer =
        ExoPlayer.Builder(context, FilmRenderers(context, inside), DefaultMediaSourceFactory(files, FilmExtractors()))
            // Navigation that speaks up, a call, another app: Media3 turns the film down or stops it.
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
}

/** Media3's renderers, with ours for the subtitles. */
class FilmRenderers(context: Context, private val inside: CueStore) : DefaultRenderersFactory(context) {
    init {
        // A unit may list a decoder that then fails to start. Another one often works.
        setEnableDecoderFallback(true)
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        out += CueRenderer(inside)
    }
}
