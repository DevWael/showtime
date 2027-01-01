package app.showtime.queue

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.model.AppSettings
import app.showtime.core.model.RepeatMode
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.Icon
import app.showtime.core.ui.PageRow
import app.showtime.core.ui.PlayMark
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.SmallButton
import app.showtime.core.ui.SwitchRow
import app.showtime.core.ui.ValueRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.driverSide
import app.showtime.core.ui.heading
import app.showtime.core.ui.press
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import kotlinx.coroutines.launch

/** What is inside the player's Up next panel: UpNext and UpNextEmpty in the design. */
@Composable
internal fun UpNextInPlayer(graph: AppGraph, modifier: Modifier) {
    val model = rememberQueueRows(graph)
    val rows by model.rows.collectAsState()
    val settings by graph.settings.settings.collectAsState()
    fun set(f: (AppSettings) -> AppSettings) {
        graph.scope.launch { graph.settings.update(f) }
    }
    Column(modifier.fillMaxSize()) {
        if (rows.isEmpty()) Nothing(graph, settings.repeat, Modifier.weight(1f)) else BoxWithConstraints(Modifier.weight(1f)) {
            val compact = Showtime.compact
            val height = if (compact) 80.dp else 92.dp
            val fits = (maxHeight / height).toInt().coerceAtLeast(1)
            // The arrows take the place of a row.
            val size = if (rows.size <= fits) fits else ((maxHeight - 80.dp) / height).toInt().coerceAtLeast(1)
            val (page, turn) = rememberPage(size, rows.size)
            Column {
                RowPages(
                    rows, page, height, 0.dp,
                    row = { PanelFilm(graph, model, it, rows) },
                    undo = { Undo(it) { model.undo(it.entryId) } },
                )
                if (page.count > 1) PageRow(page, turn, counted = counted(rows, page))
            }
        }
        // With nothing in the list only Repeat still changes something, and only when it is on.
        if (rows.isNotEmpty()) {
            SwitchRow(stringResource(R.string.queue_one_after_another), settings.playOneAfterAnother, { on -> set { it.copy(playOneAfterAnother = on) } })
            Spacer(Modifier.height(if (Showtime.compact) 8.dp else 10.dp))
        }
        if (rows.isNotEmpty() || settings.repeat != RepeatMode.OFF) {
            ValueRow(
                stringResource(R.string.queue_repeat),
                stringResource(
                    when (settings.repeat) {
                        RepeatMode.OFF -> R.string.queue_repeat_off
                        RepeatMode.ALL -> R.string.queue_repeat_all
                        RepeatMode.ONE -> R.string.queue_repeat_one
                    },
                ),
                { set { it.copy(repeat = it.repeat.next) } },
                icon = R.drawable.ic_repeat,
                height = 80.dp,
            )
        }
    }
}

internal val RepeatMode.next
    get() = when (this) {
        RepeatMode.OFF -> RepeatMode.ALL
        RepeatMode.ALL -> RepeatMode.ONE
        RepeatMode.ONE -> RepeatMode.OFF
    }

/**
 * Three buttons of 76, the picture and the name in 504 (440 on the small canvas): the picture gives way to the name.
 */
@Composable
private fun PanelFilm(graph: AppGraph, model: QueueRows, row: QueueRow, rows: List<QueueRow>) {
    val film = row.video
    val words = wording()
    val compact = Showtime.compact
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(if (compact) 4.dp else 8.dp), Alignment.CenterVertically) {
        RowButtons(model, row, rows, 76.dp, 76.dp, 24.dp, 42.dp, ButtonLook.SECONDARY)
        Row(
            Modifier.weight(1f).press({ graph.playFrom(model, row) }, 16.dp, words.play(film), brighten = false),
            Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
            Alignment.CenterVertically,
        ) {
            FilmPicture(
                rememberPoster(film, 112.dp),
                Modifier.size(if (compact) 60.dp else 92.dp, 76.dp),
                radius = 16.dp,
                progress = film.progress,
                available = film.available,
            ) {
                val up = if (film.progress > 0f) 20.dp else 6.dp
                PlayMark(Modifier.align(androidx.compose.ui.AbsoluteAlignment.BottomLeft).absoluteOffset(6.dp, -up), 40.dp, film.available, film.volumeKind)
            }
            Column(Modifier.weight(1f)) {
                // A short name large on one line, a longer one on two.
                val short = film.title.length <= 8
                if (short) Words(film.title, type(32, 38, 650), maxLines = 1, fitDownTo = 24.sp)
                else Words(film.title, type(24, 26, 650), maxLines = 2, align = driverSide)
                Words(words.detail(film.copy(watched = false)), type(24, 28, tabular = true), color = Showtime.colors.dim, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Undo(row: QueueRow, onUndo: () -> Unit) =
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        SmallButton(
            stringResource(R.string.queue_undo), onUndo, icon = R.drawable.ic_undo, look = ButtonLook.LIGHT, gap = 8.dp,
            label = stringResource(R.string.queue_undo_film, row.video.title),
        )
        Words(
            stringResource(R.string.queue_removed, row.video.title), type(28, 34, 600), Modifier.weight(1f),
            Showtime.colors.dim, maxLines = 2,
        )
    }

@Composable
private fun Nothing(graph: AppGraph, repeat: RepeatMode, modifier: Modifier) = Column(
    modifier.padding(bottom = if (Showtime.compact) 8.dp else 40.dp),
    Arrangement.Center,
) {
    Icon(R.drawable.ic_up_next, 110.dp, Modifier.offset(x = (-12).dp), Showtime.colors.dim)
    Spacer(Modifier.height(20.dp))
    Words(stringResource(R.string.queue_nothing_waiting), heading(40, 48), maxLines = 1, fitDownTo = 32.sp)
    Spacer(Modifier.height(12.dp))
    val add = stringResource(R.string.queue_empty_text)
    Words(
        if (repeat == RepeatMode.OFF) stringResource(R.string.queue_stops_at_end) + " " + add else add,
        type(30, 40),
        color = Showtime.colors.dim,
    )
    Spacer(Modifier.height(32.dp))
    // Over the film, so that Back returns to it.
    ActionButton(stringResource(R.string.queue_find), { graph.navigator.go(Destination.Library()) }, icon = R.drawable.ic_library)
}
