package app.showtime.queue

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import app.showtime.R
import app.showtime.core.model.Page
import app.showtime.core.model.Video
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import androidx.compose.ui.unit.dp
import app.showtime.core.ui.ButtonLook

@Composable
internal fun rememberQueueRows(graph: AppGraph): QueueRows {
    val scope = rememberCoroutineScope()
    return remember(graph) { QueueRows(graph.queue, graph.videos, graph.scope, scope) }
}

/** A film on a drive that is out cannot start: that leads to the page about plugging it in, and it stays in the list. */
internal fun AppGraph.playFrom(rows: QueueRows, row: QueueRow) {
    if (row.video.available) {
        rows.play(row.entryId) { navigator.go(Destination.Player(it.id)) }
    } else {
        navigator.go(Destination.Unplugged(row.video.id, row.video.positionMs))
    }
}

/** Which page of the list is open. It steps back when the last row of the last page goes. */
@Composable
internal fun rememberPage(size: Int, total: Int): Pair<Page, (Page) -> Unit> {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val page = Page(index, size, total)
    LaunchedEffect(page.current) { index = page.current }
    return page to { index = it.index }
}

/**
 * One page of the list. A row that is taken off fades, and Undo stands in its place for a while; then the others
 * close up. Undo plays the fade backwards. Rows that change places glide.
 */
@Composable
internal fun RowPages(
    rows: List<QueueRow>,
    page: Page,
    rowHeight: Dp,
    gap: Dp,
    modifier: Modifier = Modifier,
    row: @Composable (QueueRow) -> Unit,
    undo: @Composable (QueueRow) -> Unit,
) {
    val still = LocalReducedMotion.current
    val room = rowHeight * page.size + gap * (page.size - 1)
    AnimatedContent(
        page.current,
        modifier.fillMaxWidth().height(room),
        transitionSpec = {
            if (still) {
                fadeIn(Motion.Reduced.pageTurn.spec()) togetherWith fadeOut(Motion.Reduced.pageTurn.spec())
            } else {
                val down = if (targetState > initialState) 1 else -1
                slideInVertically(Motion.pageTurn.spec()) { it * down } togetherWith
                    slideOutVertically(Motion.pageTurn.spec()) { -it * down }
            }
        },
        label = "queue page",
    ) { index ->
        val fade = Motion.RowRemoved.fade
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(gap),
            userScrollEnabled = false,
        ) {
            items(page.copy(index = index).of(rows), key = { it.entryId }) { item ->
                Crossfade(
                    item.removed,
                    Modifier.fillMaxWidth().height(rowHeight).animateItem(
                        fadeInSpec = fade.spec(),
                        placementSpec = if (still) null else Motion.RowRemoved.close.spec(),
                        fadeOutSpec = fade.spec(),
                    ),
                    fade.spec(),
                    label = "queue row",
                ) { removed ->
                    Box(Modifier.fillMaxSize()) { if (removed) undo(item) else row(item) }
                }
            }
        }
    }
}

/** Take off, up and down. Up on the first and down on the last are only outlines. */
@Composable
internal fun RowButtons(rows: QueueRows, row: QueueRow, all: List<QueueRow>, width: Dp, height: Dp, radius: Dp, icon: Dp, look: ButtonLook) {
    val here = all.filter { !it.removed }
    val title = row.video.title
    val first = here.firstOrNull()?.entryId == row.entryId
    val last = here.lastOrNull()?.entryId == row.entryId
    IconButton(
        R.drawable.ic_take_off, stringResource(R.string.queue_take_off, title), { rows.remove(row.entryId) },
        width = width, height = height, radius = radius, iconSize = icon + 2.dp, look = look,
    )
    IconButton(
        R.drawable.ic_move_up, stringResource(if (first) R.string.queue_is_first else R.string.queue_up, title),
        { rows.move(row.entryId, -1) },
        width = width, height = height, radius = radius, iconSize = icon, look = look, enabled = !first,
    )
    IconButton(
        R.drawable.ic_move_down, stringResource(if (last) R.string.queue_is_last else R.string.queue_down, title),
        { rows.move(row.entryId, 1) },
        width = width, height = height, radius = radius, iconSize = icon, look = look, enabled = !last,
    )
}
