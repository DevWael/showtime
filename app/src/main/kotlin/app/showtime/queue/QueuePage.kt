package app.showtime.queue

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.PageBillboard
import app.showtime.core.ui.PageColumn
import app.showtime.core.ui.PageHeader
import app.showtime.core.ui.PlayMark
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.SmallButton
import app.showtime.core.ui.Words
import app.showtime.core.ui.press
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type
import app.showtime.core.ui.wording

/** Up next, as a page beside the menu: Queue, QueueOut and QueueEmpty in the design. */
@Composable
internal fun QueuePage(graph: AppGraph) {
    val model = rememberQueueRows(graph)
    val rows by model.rows.collectAsState()
    if (rows.isEmpty()) {
        PageBillboard(stringResource(R.string.queue_empty_title), stringResource(R.string.queue_empty_text)) {
            ActionButton(stringResource(R.string.queue_find), { graph.navigator.goTo(MenuItem.LIBRARY) }, icon = R.drawable.ic_library)
        }
        return
    }

    val compact = Showtime.compact
    val edge = if (compact) Modifier.padding(start = 16.dp, top = 16.dp, end = 24.dp) else {
        Modifier.padding(start = 24.dp, top = 28.dp, end = 32.dp)
    }
    val (page, turn) = rememberPage(3, rows.size)
    val gap = if (compact) 14.dp else 16.dp
    Column(Modifier.fillMaxSize().then(edge)) {
        Heading(graph, model, rows)
        Spacer(Modifier.height(if (compact) 24.dp else 32.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 24.dp)) {
            val height = ROW * 3 + gap * 2
            if (page.count > 1) PageColumn(page, turn, Modifier.height(height), buttonHeight = 160.dp)
            RowPages(
                rows, page, ROW, gap, Modifier.weight(1f),
                row = { PageFilm(graph, model, it, rows) },
                undo = { Undo(it) { model.undo(it.entryId) } },
            )
        }
    }
}

private val ROW = 132.dp

@Composable
private fun Heading(graph: AppGraph, model: QueueRows, rows: List<QueueRow>) {
    val words = wording()
    val heading = heading(rows)
    val detail = when (heading) {
        is QueueHeading.Films -> if (heading.count == 0) null else words.filmsAndTime(heading.count, heading.leftMs)
        is QueueHeading.Out -> stringResource(
            when {
                heading.usb && heading.sd -> R.string.queue_plug_in_any
                heading.sd -> R.string.queue_put_in_sd
                else -> R.string.queue_plug_in_usb
            },
        )
    }
    PageHeader(stringResource(R.string.menu_up_next), detail = detail) {
        if (heading is QueueHeading.Films) {
            if (heading.count > 0) {
                ActionButton(
                    stringResource(R.string.queue_play_all),
                    { model.playAll { graph.navigator.go(Destination.Player(it.id)) } },
                    icon = R.drawable.ic_play,
                    height = if (Showtime.compact) 84.dp else 96.dp,
                )
            }
        } else {
            // Only a card that is in, and has something to play.
            val volumes by graph.library.volumes.collectAsState()
            val card = volumes.find { it.kind == VolumeKind.SD && it.mounted && it.videoCount > 0 }
            if (card != null) {
                ActionButton(
                    stringResource(R.string.queue_use_sd),
                    { graph.navigator.go(Destination.Library(card.id)) },
                    icon = R.drawable.ic_sd_card,
                    look = ButtonLook.SECONDARY,
                )
            }
        }
    }
}

@Composable
private fun PageFilm(graph: AppGraph, model: QueueRows, row: QueueRow, rows: List<QueueRow>) {
    val film = row.video
    val words = wording()
    val compact = Showtime.compact
    Row(
        Modifier.fillMaxSize().background(Showtime.colors.s2, RoundedCornerShape(34.dp)).padding(horizontal = 14.dp),
        Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
        Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).press({ graph.playFrom(model, row) }, 20.dp, words.play(film), brighten = false),
            Arrangement.spacedBy(if (compact) 16.dp else 24.dp),
            Alignment.CenterVertically,
        ) {
            FilmPicture(
                rememberPoster(film, 185.dp),
                Modifier.size(if (compact) 150.dp else 185.dp, 104.dp),
                progress = film.progress,
                available = film.available,
            ) {
                val up = if (film.progress > 0f) 24.dp else 14.dp
                PlayMark(Modifier.align(AbsoluteAlignment.BottomLeft).absoluteOffset(10.dp, -up), available = film.available)
            }
            Column(Modifier.weight(1f)) {
                Words(film.title, type(36, 44, 650), maxLines = 1, fitDownTo = 28.sp)
                Words(words.detail(film.copy(watched = false)), ShowtimeType.bigDetail, color = Showtime.colors.dim, maxLines = 1)
            }
        }
        RowButtons(model, row, rows, if (compact) 84.dp else 92.dp, 96.dp, 28.dp, 48.dp, ButtonLook.ON_CARD)
    }
}

/** Where the row was: its name, and the way back under the finger that took it off. */
@Composable
private fun Undo(row: QueueRow, onUndo: () -> Unit) = Row(
    Modifier.fillMaxSize().padding(horizontal = 14.dp),
    Arrangement.spacedBy(20.dp),
    Alignment.CenterVertically,
) {
    Words(
        stringResource(R.string.queue_removed, row.video.title), type(28, 35, 600), Modifier.weight(1f).padding(start = 8.dp),
        Showtime.colors.dim, maxLines = 1,
    )
    SmallButton(
        stringResource(R.string.queue_undo), onUndo, icon = R.drawable.ic_undo, look = ButtonLook.LIGHT,
        label = stringResource(R.string.queue_undo_film, row.video.title),
    )
}
