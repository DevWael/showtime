package app.showtime.core.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.core.ui.DuskBackground
import app.showtime.core.ui.Fading
import app.showtime.core.ui.FilmFlight
import app.showtime.core.ui.FlyingPicture
import app.showtime.core.ui.LocalFilmFlight
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.MainMenu
import app.showtime.core.ui.SinksAway
import app.showtime.core.ui.blockTouch
import app.showtime.core.ui.leaving
import app.showtime.core.ui.slidesAside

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
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val reduced by rememberUpdatedState(LocalReducedMotion.current)
    val flight = remember { FilmFlight(inFilm = film != null).also { graph.filmBounds.flight = it } }
    DisposableEffect(flight) {
        onDispose {
            // The graph lives on, and must not keep this window alive.
            flight.on(null)
            if (graph.filmBounds.flight === flight) graph.filmBounds.flight = null
        }
    }
    val before = remember { Before(film != null, page.id) }
    // Follows the navigator. Turning back half-way stops what is running, and goes on from there.
    LaunchedEffect(flight, film != null, page.id) {
        val open = film != null
        val wasOpen = before.open
        val samePage = before.page == page.id
        before.open = open
        before.page = page.id
        val id = (lastFilm?.destination as? Destination.Player)?.videoId
        when {
            id == null -> Unit
            // Also when it was open before: another page below has stopped what was running, if anything was.
            open -> flight.open(id, graph.filmBounds, reduced)
            wasOpen -> flight.close(id, graph.filmBounds, reduced, back = samePage)
            else -> flight.leave()
        }
    }
    val pageHidden by remember { derivedStateOf { flight.pageHidden } }
    val playerUnseen by remember { derivedStateOf { flight.playerUnseen } }
    val playerGone by remember { derivedStateOf { flight.playerGone } }

    val kept = rememberSaveableStateHolder()
    val known = remember { mutableSetOf<Int>() }
    LaunchedEffect(stack) {
        val now = stack.mapTo(HashSet()) { it.id }
        (known - now).forEach(kept::removeState)
        known.clear()
        known += now
    }

    CompositionLocalProvider(LocalFilmFlight provides flight) {
        Box(Modifier.fillMaxSize().onGloballyPositioned(flight::on)) {
            Box(Modifier.fillMaxSize().blockTouch(film != null || pageHidden).coveredBy(film != null) { flight.pageCovered }) {
                Pages(graph, page) { kept.SaveableStateProvider(it.id) { Page(graph.modules, it.destination) } }
            }
            FlyingPicture(flight, settings.fit)
            val shown = film ?: lastFilm
            val plays = (film?.destination as? Destination.Player)?.videoId
            // Another film started meanwhile, and the picture is not of that one.
            LaunchedEffect(plays) { if (plays != null && flight.flyingId != null && plays != flight.flyingId) flight.filmShown() }
            if (shown != null && (film != null || !playerGone)) {
                Box(Modifier.fillMaxSize().leaving(film == null || playerUnseen).graphicsLayer { alpha = maxOf(flight.player, if (film != null) DRAWN else 0f) }) {
                    graph.modules.player.Player(shown.destination as Destination.Player)
                }
            }
            graph.modules.all.forEach { it.Overlay() }
        }
    }
}

/** Too little to see. A player that is not drawn at all has nothing to draw its film on, and would be waited for in vain. */
private const val DRAWN = 0.005f

/** Where the app was when the flight was last told. */
private class Before(var open: Boolean, var page: Int)

@Composable
private fun Pages(graph: AppGraph, page: StackEntry, show: @Composable (StackEntry) -> Unit) {
    // The menu and the dusk stay put while only the page beside them changes.
    var withMenu by remember { mutableStateOf(page) }
    var without by remember { mutableStateOf(page) }
    if (page.destination.menu != null) withMenu = page else without = page
    Fading(page.destination.menu != null) { menu ->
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
    Fading(entry, modifier, id = { it.id }) {
        // Home takes its own parts apart.
        if (it.destination == Destination.Home) show(it) else SinksAway(Modifier.fillMaxSize()) { show(it) }
    }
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
        MainMenu(here, waiting, waitingOut, onGo, Modifier.slidesAside())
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
