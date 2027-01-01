package app.showtime.player.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.data.nextPlayable
import app.showtime.core.model.Video
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.CantPlayReason
import app.showtime.core.nav.Destination
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.nav.MenuItem
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.BillboardMessage
import app.showtime.core.ui.BoardArts
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.clock
import app.showtime.core.ui.icon
import app.showtime.player.film.sizeName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first

/** What the list says about a film. [video] is null when it is not there; once known, it is kept when the film goes. */
private class Known(val video: Video?) {
    val available get() = video?.available == true
}

/** Null only until the list has answered, which takes a moment. */
@Composable
private fun rememberVideo(id: Long): Known? {
    val videos = LocalAppGraph.current.videos
    return produceState<Known?>(null, id) {
        videos.observeOne(id).collect { value = Known(it ?: value?.video?.copy(available = false)) }
    }.value
}

@Composable
private fun Known.title() = video?.let { short(it.title) } ?: stringResource(R.string.player_this_film)

/** Names of films come from files and can be very long; the sign has room for about two lines. */
private fun short(title: String, most: Int = 44) = if (title.length <= most) title else title.take(most - 1).trimEnd() + "…"

/**
 * A film that will not play, and why.
 *
 * @param limit what the unit can show at most, such as "4K". Null when it is not known.
 */
@Composable
fun CantPlayPage(d: Destination.CantPlay, limit: suspend () -> String?, onPlayNext: () -> Unit) {
    val graph = LocalAppGraph.current
    val known = rememberVideo(d.videoId) ?: return
    val next = graph.queue.entries.collectAsStateWithLifecycle().value.nextPlayable?.video
    val unit = produceState<String?>(null, d) {
        if (d.reason == CantPlayReason.TOO_LARGE) value = withContext(Dispatchers.Default) { limit() }
    }.value
    val film = known.video?.let { sizeName(it.width, it.height) }
    // Only when the two numbers really explain it.
    val sizes = if (d.reason == CantPlayReason.TOO_LARGE && film != null && unit != null && film != unit) film to unit else null

    val name = known.title()
    val (title, text) = when {
        sizes != null -> stringResource(R.string.player_wont_play_here, name) to stringResource(R.string.player_too_large, sizes.first, sizes.second)
        d.reason == CantPlayReason.DAMAGED -> stringResource(R.string.player_wont_play, name) to stringResource(R.string.player_damaged)
        d.reason == CantPlayReason.GONE -> stringResource(R.string.player_wont_play, name) to stringResource(R.string.player_gone)
        else -> stringResource(R.string.player_wont_play_here, name) to stringResource(R.string.player_unknown_kind)
    }
    BillboardMessage(
        title, text,
        art = when {
            sizes != null -> BoardArts.tooMuch(sizes.first, sizes.second)
            d.reason == CantPlayReason.DAMAGED || d.reason == CantPlayReason.GONE -> BoardArts.tornFilm
            else -> BoardArts.filmStrip
        },
    ) {
        if (next != null) {
            ActionButton(stringResource(R.string.player_play_this, short(next.title, 18)), onPlayNext, icon = R.drawable.ic_next_film)
        }
        ActionButton(
            stringResource(R.string.menu_library), { graph.navigator.goTo(MenuItem.LIBRARY) }, icon = R.drawable.ic_library,
            look = if (next != null) ButtonLook.ON_BOARD else ButtonLook.PRIMARY,
        )
    }
}

/** The drive left while the film played. As soon as it is back the film goes on. */
@Composable
fun UnpluggedPage(d: Destination.Unplugged) {
    val graph = LocalAppGraph.current
    LaunchedEffect(d) {
        graph.videos.observeOne(d.videoId).first { it?.available == true }
        graph.navigator.replace(Destination.Player(d.videoId, d.positionMs))
    }
    val known = rememberVideo(d.videoId) ?: return
    val volumes by graph.library.volumes.collectAsStateWithLifecycle()
    val other = remember(volumes, known) { volumes.firstOrNull { it.mounted && it.id != known.video?.volumeId && it.videoCount > 0 } }
    val card = known.video?.volumeKind == VolumeKind.SD
    BillboardMessage(
        stringResource(if (card) R.string.player_sd_out else R.string.player_usb_out),
        stringResource(if (card) R.string.player_sd_out_text else R.string.player_usb_out_text, known.video?.let { short(it.title) } ?: stringResource(R.string.player_it), clock(d.positionMs)),
        art = BoardArts.driveOut,
    ) {
        if (other != null) {
            ActionButton(
                stringResource(
                    when (other.kind) {
                        VolumeKind.USB -> R.string.player_use_usb
                        VolumeKind.SD -> R.string.player_use_sd
                        VolumeKind.TABLET -> R.string.player_use_tablet
                    },
                ),
                { graph.navigator.replace(Destination.Library(other.id)) },
                icon = other.kind.icon,
                look = ButtonLook.ON_BOARD,
            )
        }
        ActionButton(stringResource(R.string.menu_home), { graph.navigator.goTo(MenuItem.HOME) }, icon = R.drawable.ic_home, look = ButtonLook.ON_BOARD)
    }
}

/** The list is empty. */
@Composable
fun QueueEndPage(d: Destination.QueueEnd) {
    val graph = LocalAppGraph.current
    val known = rememberVideo(d.videoId) ?: return
    BillboardMessage(
        stringResource(R.string.player_last_title),
        stringResource(R.string.player_last_text, known.title()),
        art = BoardArts.filmStrip,
    ) {
        ActionButton(stringResource(R.string.player_find_another), { graph.navigator.goTo(MenuItem.LIBRARY) }, icon = R.drawable.ic_library)
        if (known.available) {
            ActionButton(
                stringResource(R.string.player_watch_again), { graph.navigator.replace(Destination.Player(d.videoId, 0)) },
                icon = R.drawable.ic_start_over, look = ButtonLook.ON_BOARD,
            )
        }
    }
}
