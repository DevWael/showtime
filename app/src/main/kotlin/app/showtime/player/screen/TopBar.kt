package app.showtime.player.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import app.showtime.player.film.FilmState

/** Which chapter plays. It follows a finger on the seek bar. */
@Composable
fun rememberChapterIndex(ui: PlayerUi, film: FilmState, position: State<Long>): State<Int> =
    remember(ui, film.chapters, position) { derivedStateOf { film.chapters.indexAt(ui.seek.drag?.atMs ?: position.value) } }

/** "4. Left waiting", or "Chapter 4" when it has no name. */
@Composable
fun chapterWords(film: FilmState, index: Int): String {
    val title = film.chapters.list.getOrNull(index)?.title
    return if (title == null) stringResource(R.string.player_chapter, index + 1) else stringResource(R.string.player_chapter_named, index + 1, title)
}

/** Back, the film and its chapter, and a button for every panel. */
@Composable
fun TopBar(ui: PlayerUi, film: FilmState, position: State<Long>, modifier: Modifier = Modifier) {
    val compact = Showtime.compact
    Row(
        modifier.fillMaxWidth().height(100.dp).padding(horizontal = if (compact) 24.dp else 32.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BackButton(ui)
        Column(Modifier.weight(1f).padding(horizontal = if (compact) 14.dp else 18.dp)) {
            Words(
                film.video?.title.orEmpty(),
                if (compact) type(26, 34, 700) else type(33, 40, 700),
                Modifier.fillMaxWidth().semantics { heading() },
                maxLines = 1,
                fitDownTo = if (compact) 24.sp else 28.sp,
            )
            ChapterLine(ui, film, position)
        }
        LeftToRight {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val silent = isSilent()
                for (panel in panelsFor(!film.chapters.isEmpty)) {
                    PanelButton(
                        panel,
                        { ui.open(panel) },
                        silent,
                        Modifier.size(if (compact) panel.smallWidth else 136.dp, 76.dp),
                        textSize = if (compact) 24 else 26,
                        tight = !compact,
                    )
                }
            }
        }
    }
}

private val Panel.smallWidth: Dp
    get() = when (this) {
        Panel.CHAPTERS, Panel.SUBTITLES -> 122.dp
        Panel.PICTURE -> 104.dp
        Panel.SOUND, Panel.AUDIO_TRACK -> 92.dp
        Panel.UP_NEXT -> 106.dp
    }

@Composable
fun BackButton(ui: PlayerUi, modifier: Modifier = Modifier) = IconButton(
    R.drawable.ic_back,
    stringResource(R.string.back),
    ui.control::stopHere,
    modifier,
    width = if (Showtime.compact) 84.dp else 92.dp,
    height = 76.dp,
    radius = 26.dp,
    iconSize = 46.dp,
)

@Composable
private fun ChapterLine(ui: PlayerUi, film: FilmState, position: State<Long>) {
    val index by rememberChapterIndex(ui, film, position)
    val video = film.video ?: return
    Words(
        if (index < 0) wording().onVolume(video.volumeKind) else chapterWords(film, index),
        if (Showtime.compact) type(25, 30) else type(27, 33),
        Modifier.fillMaxWidth(),
        color = Showtime.colors.dim,
        maxLines = 1,
    )
}
