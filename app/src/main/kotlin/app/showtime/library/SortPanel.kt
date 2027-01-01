package app.showtime.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.SortOrder
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.Motion
import app.showtime.core.ui.Pickable
import app.showtime.core.ui.PickedTick
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.heading
import app.showtime.core.ui.leaving
import app.showtime.core.ui.type
import kotlinx.coroutines.launch

/** Over everything, the menu too. Closes with Back, the button, a tap beside it, or a choice. */
@Composable
internal fun SortPanel(graph: AppGraph, module: LibraryModule) {
    val stack by graph.navigator.stack.collectAsStateWithLifecycle()
    val onLibrary = stack.last().destination is Destination.Library
    LaunchedEffect(onLibrary) { if (!onLibrary) module.sortOpen = false }
    val open = module.sortOpen
    BackHandler(open) { module.closeSort() }
    AnimatedVisibility(open, enter = fadeIn(Motion.page.spec()), exit = fadeOut(Motion.page.spec())) {
        Box(Modifier.fillMaxSize().leaving(!open)) {
            Box(
                Modifier.fillMaxSize().background(Color(0xFF080607).copy(alpha = .9f))
                    .pointerInput(module) { detectTapGestures { module.closeSort() } },
            )
            Panel(graph, module, Modifier.align(Alignment.TopEnd))
        }
    }
}

@Composable
private fun Panel(graph: AppGraph, module: LibraryModule, modifier: Modifier) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val compact = Showtime.compact
    val r = resources()
    val title = r.getString(R.string.library_sort_by)
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocus() }
    Column(
        modifier
            .padding(end = 29.dp, top = if (compact) 13.dp else 25.dp)
            .width(482.dp)
            .border(3.dp, Showtime.colors.s3, RoundedCornerShape(43.dp))
            .padding(3.dp)
            .background(Showtime.colors.s1, RoundedCornerShape(40.dp))
            // A tap between two rows is not a tap beside the panel.
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = title }
            // A dial goes round in here until the panel closes.
            .focusProperties { onExit = { if (module.sortOpen) cancelFocusChange() } }
            .focusGroup()
            .padding(if (compact) 16.dp else 20.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, bottom = if (compact) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(title, heading(34, 42), Modifier.weight(1f).semantics { heading() }, maxLines = 1)
            IconButton(
                R.drawable.ic_close, r.getString(R.string.close), module::closeSort,
                width = if (compact) 76.dp else 84.dp, height = if (compact) 76.dp else 84.dp,
            )
        }
        Column(Modifier.selectableGroup(), Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
            for (sort in SortOrder.entries) {
                val picked = sort == settings.sort
                Pickable(
                    picked,
                    {
                        scope.launch {
                            graph.settings.update { it.copy(sort = sort) }
                            module.closeSort()
                        }
                    },
                    (if (picked) Modifier.focusRequester(first) else Modifier)
                        .fillMaxWidth().height(if (compact) 84.dp else 96.dp),
                ) {
                    Words(r.getString(sort.title()), type(32, 40, 650), Modifier.padding(start = 24.dp).weight(1f), maxLines = 1)
                    if (picked) PickedTick(44.dp)
                    Box(Modifier.width(24.dp))
                }
            }
        }
    }
}
