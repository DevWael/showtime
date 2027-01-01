package app.showtime.core.nav

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.core.ui.DuskBackground
import app.showtime.core.ui.MainMenu
import app.showtime.core.ui.Motion
import app.showtime.core.ui.blockTouch

/**
 * Shows the last place on the stack. The player is a layer over the page it was opened from, and that page stays
 * alive underneath, so a film can grow out of its card and shrink back into it (see `FilmBounds`).
 */
@Composable
fun NavHost(graph: AppGraph) {
    val stack by graph.navigator.stack.collectAsStateWithLifecycle()
    BackHandler(stack.size > 1) { graph.navigator.back() }

    val film = stack.last().takeIf { it.destination is Destination.Player }
    val page = stack.last { it.destination !is Destination.Player }
    var lastFilm by remember { mutableStateOf(film) }
    if (film != null) lastFilm = film
    val cover by animateFloatAsState(if (film != null) 1f else 0f, Motion.page.spec(), label = "player")

    val kept = rememberSaveableStateHolder()
    val known = remember { mutableSetOf<Int>() }
    LaunchedEffect(stack) {
        val now = stack.mapTo(HashSet()) { it.id }
        (known - now).forEach(kept::removeState)
        known.clear()
        known += now
    }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().blockTouch(film != null).coveredBy(film != null) { cover == 1f }) {
            Pages(graph, page) { kept.SaveableStateProvider(it.id) { Page(graph.modules, it.destination) } }
        }
        val shown = film ?: lastFilm
        if (shown != null && (film != null || cover > 0f)) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover }) {
                graph.modules.player.Player(shown.destination as Destination.Player)
            }
        }
        graph.modules.all.forEach { it.Overlay() }
    }
}

@Composable
private fun Pages(graph: AppGraph, page: StackEntry, show: @Composable (StackEntry) -> Unit) {
    // The menu and the dusk stay put while only the page beside them changes.
    var withMenu by remember { mutableStateOf(page) }
    var without by remember { mutableStateOf(page) }
    if (page.destination.menu != null) withMenu = page else without = page
    Crossfade(page.destination.menu != null, animationSpec = Motion.page.spec(), label = "menu") { menu ->
        if (menu) {
            val waiting by graph.queue.entries.collectAsStateWithLifecycle()
            MenuShell(
                here = withMenu.destination.menu,
                waiting = waiting.size,
                waitingOut = waiting.isNotEmpty() && waiting.none { it.video.available },
                onGo = graph.navigator::goTo,
            ) {
                Changing(withMenu, Modifier.weight(1f).fillMaxHeight(), show)
            }
        } else {
            Changing(without, Modifier.fillMaxSize(), show)
        }
    }
}

@Composable
private fun Changing(entry: StackEntry, modifier: Modifier, show: @Composable (StackEntry) -> Unit) {
    updateTransition(entry, label = "page").Crossfade(modifier, Motion.page.spec(), contentKey = { it.id }) { show(it) }
}

/** Dusk, the main menu on the driver's side, and room for a page: 1152 wide on the large canvas, 908 on the small. */
@Composable
fun MenuShell(
    here: MenuItem?,
    waiting: Int,
    waitingOut: Boolean,
    onGo: (MenuItem) -> Unit,
    page: @Composable RowScope.() -> Unit,
) = Box(Modifier.fillMaxSize()) {
    DuskBackground()
    Row(Modifier.fillMaxSize()) {
        MainMenu(here, waiting, waitingOut, onGo)
        page()
    }
}

@Composable
private fun Page(modules: Modules, d: Destination) {
    when (d) {
        Destination.Home -> modules.library.Home()
        is Destination.Library -> modules.library.Library(d)
        is Destination.Folder -> modules.library.Folder(d)
        is Destination.Film -> modules.library.Film(d)
        is Destination.Delete -> modules.library.Delete(d)
        Destination.Welcome -> modules.library.Welcome()
        Destination.Permission -> modules.library.Permission()
        is Destination.Reading -> modules.library.Reading(d)
        is Destination.EmptyDrive -> modules.library.EmptyDrive(d)
        Destination.Queue -> modules.queue.Queue()
        is Destination.Search -> modules.search.Search(d)
        Destination.Listening -> modules.voice.Listening()
        is Destination.Settings -> modules.settings.Settings(d)
        is Destination.CantPlay -> modules.player.CantPlay(d)
        is Destination.Unplugged -> modules.player.Unplugged(d)
        is Destination.QueueEnd -> modules.player.QueueEnd(d)
        // Drawn above, over the page.
        is Destination.Player -> Unit
    }
}

/** A page under the player cannot be read out or reached with a dial, and is not drawn once it is fully hidden. */
private fun Modifier.coveredBy(covered: Boolean, hidden: () -> Boolean): Modifier =
    if (!covered) this else this
        .clearAndSetSemantics {}
        .focusProperties { canFocus = false }
        .drawWithContent { if (!hidden()) drawContent() }
