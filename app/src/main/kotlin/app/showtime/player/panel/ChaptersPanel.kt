package app.showtime.player.panel

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.PickedTick
import app.showtime.core.ui.Pickable
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.clock
import app.showtime.core.ui.type
import app.showtime.player.chapters.Chapter
import app.showtime.player.film.FilmState
import app.showtime.player.screen.ChapterWindow
import app.showtime.player.screen.Frames
import app.showtime.player.screen.PlayerUi
import app.showtime.player.screen.rememberChapterIndex
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val GAP = 6

/** A little into the chapter: its very first picture is often black. */
fun pictureOf(c: Chapter) = c.startMs + 1_000

@Composable
fun ColumnScope.ChaptersPanel(ui: PlayerUi, film: FilmState, position: State<Long>, pictures: Frames) {
    val chapters = film.chapters
    val rowHeight = if (Showtime.compact) 84 else 90
    val all = (panelRoom + GAP) / (rowHeight + GAP)
    val rows = if (chapters.size <= all) chapters.size else (panelRoom - 88 + GAP) / (rowHeight + GAP)
    val now by rememberChapterIndex(ui, film, position)
    val dragging = ui.seek.drag != null

    var window by remember(chapters, rows) { mutableStateOf(ChapterWindow(0, rows, chapters.size).around(now)) }
    // The list holds still under a finger and slides once when it lets go.
    // A drag that is cancelled leaves it as it was, also when it had been turned to other rows.
    var followed by remember(chapters, rows) { mutableIntStateOf(now) }
    LaunchedEffect(now, dragging, chapters, rows) {
        if (!dragging && now != followed) {
            followed = now
            window = window.showing(now)
        }
    }
    LaunchedEffect(window) { pictures.want(chapters.list.subList(window.first, window.last).map(::pictureOf)) }

    val top by animateFloatAsState(
        window.first.toFloat(),
        if (LocalReducedMotion.current) Motion.chapterList.copy(ms = 0).spec() else Motion.chapterList.spec(),
        label = "chapters",
    )
    val step = rowHeight + GAP
    Box(Modifier.fillMaxWidth().height((rows * step - GAP).dp).clipToBounds().selectableGroup()) {
        for (i in floor(top).toInt()..ceil(top + rows - 1).toInt().coerceAtMost(chapters.size - 1)) {
            androidx.compose.runtime.key(i) {
                Row(
                    chapters.list[i], i, i == now, pictures,
                    { ui.control.seekTo(chapters.list[i].startMs); ui.touched() },
                    Modifier.offset { IntOffset(0, ((i - top) * step * density).roundToInt()) }.height(rowHeight.dp),
                )
            }
        }
    }
    if (rows < chapters.size) {
        Spacer(Modifier.weight(1f))
        TurnRow(
            stringResource(R.string.player_rows_of, window.first + 1, window.last, chapters.size),
            { window = window.earlier() }.takeIf { window.hasEarlier },
            { window = window.later() }.takeIf { window.hasLater },
        )
    }
}

@Composable
private fun Row(chapter: Chapter, index: Int, now: Boolean, pictures: Frames, onClick: () -> Unit, modifier: Modifier) {
    val small = Showtime.compact
    Pickable(now, onClick, modifier.fillMaxWidth(), radius = 24.dp) {
        val shot = pictures[pictureOf(chapter)]
        FilmPicture(
            remember(shot) { shot?.let { BitmapPainter(it.asImageBitmap()) } },
            Modifier.padding(start = 7.dp).size(if (small) 100.dp else 114.dp, if (small) 68.dp else 74.dp),
            radius = 18.dp,
        )
        Words(
            chapter.title ?: stringResource(R.string.player_chapter, index + 1),
            type(31, 39, 650),
            Modifier.weight(1f).padding(horizontal = 14.dp),
            maxLines = 1,
            fitDownTo = 26.sp,
        )
        Words(
            clock(chapter.startMs),
            type(31, 39, 500, tabular = true),
            color = if (now) app.showtime.core.ui.LocalInk.current else Showtime.colors.dim,
            maxLines = 1,
        )
        Box(Modifier.padding(start = 14.dp, end = if (small) 12.dp else 22.dp).width(34.dp)) { if (now) PickedTick(34.dp) }
    }
}
