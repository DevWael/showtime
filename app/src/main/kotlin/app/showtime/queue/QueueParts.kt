package app.showtime.queue

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.model.Page
import app.showtime.core.model.Video
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.nav.Navigator
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.Counted
import app.showtime.core.ui.Fading
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.leaving
import app.showtime.core.ui.softEdges

@Composable
internal fun rememberQueueRows(graph: AppGraph): QueueRows {
    val scope = rememberCoroutineScope()
    return remember(graph) { QueueRows(graph.queue, graph.videos, graph.scope, scope) }
}

/** A film on a drive that is out cannot start: that leads to the page about plugging it in, and it stays in the list. */
internal fun AppGraph.playFrom(rows: QueueRows, row: QueueRow) {
    if (row.video.available) {
        rows.play(row.entryId, ::start)
    } else {
        navigator.go(Destination.Unplugged(row.video.id, row.video.positionMs))
    }
}

/**
 * A film that is in the player already starts again from the beginning. To carry on from the place reached would change
 * nothing, and its place in the list would be lost for that.
 *
 * The destination is the same each time it is done, so the player must not go by that: it has to look at the id of the
 * entry on the stack, which [Navigator.replace] makes anew, and start from 0 whenever that id is another.
 */
internal fun AppGraph.start(film: Video) {
    val open = navigator.stack.value.last().destination as? Destination.Player
    if (open != null && (open.videoId == film.id || player.state.value.videoId == film.id)) {
        navigator.replace(Destination.Player(film.id, 0))
    } else {
        navigator.go(Destination.Player(film.id))
    }
}

/** What the arrows say: films, without the places kept for Undo. */
internal fun counted(rows: List<QueueRow>, page: Page): Counted {
    val before = rows.take(page.current * page.size).count { !it.removed }
    val last = before + page.of(rows).count { !it.removed }
    return Counted(minOf(before + 1, last), last, rows.count { !it.removed })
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
    val guard = LocalAppGraph.current.tapGuard
    // The second tap of two must not meet what has just come under the finger: Undo, or the button of another film.
    LaunchedEffect(rows.map { it.entryId to it.removed }) { guard.viewChanged() }
    val last = remember { Last() }
    val ids = rows.map { it.entryId }
    if (ids != last.ids) {
        last.closing = !ids.containsAll(last.ids)
        last.ids = ids
    }
    val fade = Motion.RowRemoved.fade
    // First it fades, and then the others close up.
    val move = Motion.RowRemoved.close.let { if (last.closing) it.copy(after = fade.ms) else it }
    val room = rowHeight * page.size + gap * (page.size - 1)
    val turning = updateTransition(page.current, label = "queue page")
    turning.AnimatedContent(
        modifier.fillMaxWidth().height(room).softEdges(turning) { _, _ -> !still },
        transitionSpec = {
            if (still) {
                fadeIn(Motion.Reduced.pageTurn.spec()) togetherWith fadeOut(Motion.Reduced.pageTurn.spec())
            } else {
                val down = if (targetState > initialState) 1 else -1
                slideInVertically(Motion.pageTurn.spec()) { it * down } togetherWith
                    slideOutVertically(Motion.pageTurn.spec()) { -it * down } using SizeTransform(clip = false)
            }
        },
    ) { index ->
        LazyColumn(
            Modifier.fillMaxSize().leaving(transition.targetState != EnterExitState.Visible),
            verticalArrangement = Arrangement.spacedBy(gap),
            userScrollEnabled = false,
        ) {
            items(page.copy(index = index).of(rows), key = { it.entryId }) { item ->
                Fading(
                    item.removed,
                    Modifier.fillMaxWidth().height(rowHeight).animateItem(
                        fadeInSpec = fade.spec(),
                        placementSpec = if (still) null else move.spec(),
                        fadeOutSpec = fade.spec(),
                    ),
                    fade,
                ) { removed ->
                    Box(Modifier.fillMaxSize()) { if (removed) undo(item) else row(item) }
                }
            }
        }
    }
}

/** The list as it was drawn last, and whether something has gone from it since. */
private class Last {
    var ids = emptyList<Long>()
    var closing = false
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
