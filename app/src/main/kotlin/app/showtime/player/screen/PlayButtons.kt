package app.showtime.player.screen

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.data.nextPlayable
import app.showtime.core.model.Video
import app.showtime.core.nav.LocalAppGraph
import app.showtime.player.film.FilmState
import app.showtime.core.ui.Icon
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LocalInk
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.press
import app.showtime.core.ui.pressToPick
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type

/** Sizes of the play buttons: on the bar, or larger beside a panel. */
class ButtonSizes(
    val play: Dp,
    val skip: Dp,
    val next: Dp,
    val height: Dp,
    val gap: Dp,
    val playRadius: Dp,
    val radius: Dp,
    val pauseIcon: Dp,
    val skipIcon: Dp,
    val playIcon: Dp,
)

/** Play stays nearest the driver. The others keep their order on either side. */
@Composable
fun PlayButtons(ui: PlayerUi, film: FilmState, play: FocusRequester, sizes: ButtonSizes, modifier: Modifier = Modifier) {
    val next = LocalAppGraph.current.queue.entries.collectAsStateWithLifecycle().value.nextPlayable?.video
    Row(modifier, Arrangement.spacedBy(sizes.gap)) {
        PlayPause(ui, film.playing, sizes, Modifier.focusRequester(play))
        LeftToRight {
            Row(horizontalArrangement = Arrangement.spacedBy(sizes.gap)) {
                IconButton(
                    R.drawable.ic_back_10, stringResource(R.string.player_back_10), { ui.skip(-10) },
                    width = sizes.skip, height = sizes.height, radius = sizes.radius, iconSize = sizes.skipIcon, enabled = film.canJump,
                )
                IconButton(
                    R.drawable.ic_forward_30, stringResource(R.string.player_forward_30), { ui.skip(30) },
                    width = sizes.skip, height = sizes.height, radius = sizes.radius, iconSize = sizes.skipIcon, enabled = film.canJump,
                )
                NextFilm(next, ui.control::playNext, sizes)
            }
        }
    }
}

@Composable
private fun PlayPause(ui: PlayerUi, playing: Boolean, sizes: ButtonSizes, modifier: Modifier) {
    val c = Showtime.colors
    Box(
        modifier
            .size(sizes.play, sizes.height)
            .press(ui::toggle, sizes.playRadius, stringResource(if (playing) R.string.player_pause else R.string.player_play))
            .background(c.red, RoundedCornerShape(sizes.playRadius)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (playing) R.drawable.ic_pause else R.drawable.ic_play, if (playing) sizes.pauseIcon else sizes.playIcon, color = c.onRed)
    }
}

@Composable
private fun NextFilm(next: Video?, onClick: () -> Unit, sizes: ButtonSizes) {
    val c = Showtime.colors
    val shape = RoundedCornerShape(26.dp)
    if (next == null) {
        Box(
            Modifier
                .size(sizes.next, sizes.height)
                .press({}, 26.dp, stringResource(R.string.player_no_next_film), enabled = false)
                .border(3.dp, c.s2, shape),
            contentAlignment = Alignment.Center,
        ) { Icon(R.drawable.ic_next_film, 60.dp, color = c.off) }
        return
    }
    val poster = rememberPoster(next, sizes.next)
    Box(
        Modifier
            .size(sizes.next, sizes.height)
            .press(onClick, 26.dp, stringResource(R.string.player_next_film, next.title))
            .clip(shape)
            .background(c.pictureButton),
        contentAlignment = Alignment.Center,
    ) {
        if (poster != null) Image(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Color(0x8008080A)))
        Icon(R.drawable.ic_next_film, 60.dp, color = Color.White)
    }
}

/** The panels this film has. Without chapters there is no button for them. */
fun panelsFor(hasChapters: Boolean) = Panel.entries.filter { it != Panel.AUDIO_TRACK && (hasChapters || it != Panel.CHAPTERS) }

val Panel.title
    get() = when (this) {
        Panel.CHAPTERS -> R.string.player_chapters
        Panel.PICTURE -> R.string.player_picture
        Panel.SUBTITLES -> R.string.player_subtitles
        Panel.SOUND -> R.string.player_sound
        Panel.UP_NEXT -> R.string.player_up_next
        Panel.AUDIO_TRACK -> R.string.player_audio_track
    }

private fun Panel.icon(silent: Boolean) = when (this) {
    Panel.CHAPTERS -> R.drawable.ic_chapters
    Panel.PICTURE -> R.drawable.ic_picture
    Panel.SUBTITLES -> R.drawable.ic_subtitles
    Panel.SOUND, Panel.AUDIO_TRACK -> if (silent) R.drawable.ic_sound_off else R.drawable.ic_sound
    Panel.UP_NEXT -> R.drawable.ic_up_next
}

@Composable
fun isSilent(): Boolean {
    val volume = LocalAppGraph.current.volume
    val muted by volume.muted.collectAsStateWithLifecycle()
    val level by volume.level.collectAsStateWithLifecycle()
    return volume.supported && (muted || level == 0)
}

/** Opens a panel. [open] is null on the bar, and says whether it is the lit one beside a panel. */
@Composable
fun PanelButton(
    panel: Panel,
    onClick: () -> Unit,
    silent: Boolean,
    modifier: Modifier,
    open: Boolean? = null,
    textSize: Int = 26,
    tight: Boolean = true,
) {
    val c = Showtime.colors
    val lit = open == true
    val ink = if (lit) c.bg else c.ink
    val pressed = if (open == null) Modifier.press(onClick, 26.dp) else Modifier.pressToPick(lit, onClick, 26.dp, role = androidx.compose.ui.semantics.Role.Tab)
    CompositionLocalProvider(LocalInk provides ink) {
        Column(
            modifier.then(pressed).background(if (lit) c.ink else c.s2, RoundedCornerShape(26.dp)),
            Arrangement.spacedBy(if (open == null) 0.dp else 4.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            Icon(panel.icon(silent), if (open == null) 34.dp else 40.dp)
            Words(
                stringResource(panel.title),
                type(textSize, 28, 650, spacing = if (tight) (-0.3).sp else 0.sp),
                maxLines = 1,
            )
        }
    }
}
