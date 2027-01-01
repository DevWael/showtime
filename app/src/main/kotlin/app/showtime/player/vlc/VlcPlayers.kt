@file:OptIn(UnstableApi::class)

package app.showtime.player.vlc

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import app.showtime.core.model.Video
import app.showtime.player.subtitles.CueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** Everything about VLC the session that plays films has to know. [files] are for Media3, which reads the subtitles. */
class VlcPlayers(
    private val context: Context,
    private val files: DataSource.Factory,
    private val source: VlcSource = BuiltInVlc,
    private val held: HeldFiles = HeldFiles(context),
    private val lines: FilmLines = Media3Lines(context, files),
) {
    /** For a drive that may hang: nobody waits for what is left behind here. */
    private val looks = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /** A film that opens gets a new turn, and keeps it until another one opens. */
    suspend fun turnFor(film: Video): EngineTurn {
        val wide = source.there && needsPacketLook(film.fileName) && hasWidePackets(startOf(film))
        return EngineTurn(firstEngine(film.fileName, wide, source.there), source.there)
    }

    private suspend fun startOf(film: Video): ByteArray {
        val look = looks.async { held.start(Uri.parse(film.uri), PACKET_LOOK_BYTES) }
        // A file that cannot be read is for Media3 to complain about.
        return withTimeoutOrNull(LOOK_MS) { look.await() } ?: ByteArray(0)
    }

    fun make(inside: CueStore, turn: EngineTurn): Player = VlcPlayer(context, source, held, lines, inside, turn.software)

    /** True when VLC has let go of every file. Waits for it no longer than [ms]. */
    fun awaitClosed(ms: Long) = held.awaitClosed(ms)

    private companion object {
        const val LOOK_MS = 3_000L
    }
}
