package app.showtime.player.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.clock
import app.showtime.core.ui.heading
import app.showtime.core.ui.silent
import app.showtime.core.ui.type
import app.showtime.player.film.FilmState

@Composable
private fun barButtons() = if (Showtime.compact) {
    ButtonSizes(96.dp, 84.dp, 92.dp, 76.dp, 10.dp, 27.dp, 26.dp, 58.dp, 58.dp, 66.dp)
} else {
    ButtonSizes(112.dp, 92.dp, 104.dp, 76.dp, 14.dp, 27.dp, 26.dp, 58.dp, 58.dp, 66.dp)
}

/** Play buttons and the seek bar. Under a finger the buttons make room for the time in large numbers. */
@Composable
fun BottomBar(ui: PlayerUi, film: FilmState, position: State<Long>, play: FocusRequester, modifier: Modifier = Modifier) {
    val compact = Showtime.compact
    Row(
        modifier.fillMaxWidth().height(100.dp).padding(horizontal = if (compact) 24.dp else 32.dp, vertical = 12.dp),
        Arrangement.spacedBy(if (compact) 20.dp else 30.dp),
        Alignment.CenterVertically,
    ) {
        Box(Modifier.width(if (compact) 386.dp else 442.dp)) {
            if (ui.seek.drag == null) PlayButtons(ui, film, play, barButtons()) else UnderFinger(ui, film)
        }
        Box(Modifier.weight(1f).height(76.dp)) {
            LeftToRight { Times(ui, film, position) }
            if (film.durationMs > 0 && film.seekBar) SeekBar(ui, position, film.chapters, film.durationMs, SeekBarLook.WIDE)
        }
    }
}

/** The time under the finger in whole seconds, so the words only change once a second. */
@Composable
fun rememberSecond(ui: PlayerUi, position: State<Long>): State<Long> =
    remember(ui, position) { derivedStateOf { (ui.seek.drag?.atMs ?: position.value) / 1_000 * 1_000 } }

@Composable
fun TimeNow(ui: PlayerUi, position: State<Long>, style: TextStyle, modifier: Modifier = Modifier) {
    val second by rememberSecond(ui, position)
    Words(clock(second), style, modifier, maxLines = 1)
}

@Composable
fun TimeLeft(ui: PlayerUi, film: FilmState, position: State<Long>, style: TextStyle, modifier: Modifier = Modifier) {
    if (film.durationMs <= 0) return
    val second by rememberSecond(ui, position)
    Words(
        stringResource(R.string.player_time_left, clock(film.durationMs / 1_000 * 1_000 - second)),
        style,
        modifier,
        color = Showtime.colors.dim,
        maxLines = 1,
    )
}

@Composable
private fun Times(ui: PlayerUi, film: FilmState, position: State<Long>) =
    Row(Modifier.fillMaxWidth().height(30.dp).silent(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (ui.seek.drag == null) TimeNow(ui, position, heading(28, 30, 750, tabular = true))
            if (ui.seek.jump != null && !film.chapters.isEmpty) {
                val index by rememberChapterIndex(ui, film, position)
                Words(chapterWords(film, index), type(28, 30, 600), Modifier.padding(start = 18.dp, end = 12.dp), maxLines = 1)
            }
        }
        TimeLeft(ui, film, position, type(28, 30, 550, tabular = true))
    }

@Composable
private fun UnderFinger(ui: PlayerUi, film: FilmState) {
    val drag = ui.seek.drag ?: return
    val compact = Showtime.compact
    Row(Modifier.fillMaxWidth().height(76.dp).silent(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Where(film, drag)
        Words(
            clock(drag.atMs),
            heading(if (compact) 64 else 80, 76, 750, tabular = true),
            Modifier.offset(y = (-4).dp).widthIn(max = if (compact) 240.dp else 280.dp),
            maxLines = 1,
            fitDownTo = 40.sp,
        )
    }
}

@Composable
private fun RowScope.Where(film: FilmState, drag: Drag) = Column(Modifier.weight(1f)) {
    val index = film.chapters.indexAt(drag.atMs)
    if (index >= 0) {
        val name = film.chapters.list[index].title ?: stringResource(R.string.player_chapter, index + 1)
        Words(name, type(31, 40, 700), Modifier.fillMaxWidth(), maxLines = 1, fitDownTo = 24.sp)
    }
    // Slid up: nothing has moved.
    if (!drag.away) Words(
        distance(drag.movedMs),
        if (index >= 0) type(29, 36, 600, tabular = true) else type(34, 42, 600, tabular = true),
        Modifier.fillMaxWidth(),
        color = Showtime.colors.dim,
        maxLines = 1,
    )
}
