package app.showtime.player.screen

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.nav.Destination
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.nav.StackEntry
import app.showtime.core.ui.FilmFlight
import app.showtime.core.ui.LocalFilmFlight
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.Move
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.panelWidth
import app.showtime.player.film.FilmControl
import app.showtime.player.film.FilmState
import app.showtime.player.panel.BesidePanel
import app.showtime.player.panel.PanelBeside
import app.showtime.player.panel.smallFilmBox
import kotlin.math.abs
import kotlinx.coroutines.flow.StateFlow

/** What lies on top of what. While the controls leave, the film is above them, so a tap already counts for the film. */
private object Layer {
    const val LEAVING = 1f
    const val FILM_TAPS = 2f
    const val NOTES = 3f
    const val CONTROLS = 4f
}

@Composable
fun rememberPlayerUi(control: FilmControl): PlayerUi {
    val graph = LocalAppGraph.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    return remember(control) {
        // People who need more time can ask Android for it, and the screen reader does so by itself.
        val access = context.getSystemService(AccessibilityManager::class.java)
        val stays = access?.getRecommendedTimeoutMillis(Motion.Controls.STAY_MS.toInt(), AccessibilityManager.FLAG_CONTENT_CONTROLS)
        PlayerUi(control, graph, scope, android.os.SystemClock::uptimeMillis, stays?.toLong() ?: Motion.Controls.STAY_MS)
    }
}

/** Everything over and around the film. */
@Composable
fun PlayerScreen(control: FilmControl, ui: PlayerUi = rememberPlayerUi(control), surface: FilmSurface = RealFilmSurface) {
    val graph = LocalAppGraph.current
    val stack by graph.navigator.stack.collectAsStateWithLifecycle()
    // The session forgets the film the moment it closes, and the player still needs it until it has gone.
    val closed = { control.film.value.video == null && graph.navigator.stack.value.last().destination !is Destination.Player }
    val film by control.film.keptWhileLeaving(stack.last(), closed)
    val player by control.player.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val position = control.positionMs.keptWhileLeaving(stack.last(), closed)
    val lines by control.lines.keptWhileLeaving(stack.last(), closed)
    val compact = Showtime.compact
    val rightHand = Showtime.rightHand
    val reduced = LocalReducedMotion.current
    val panelWide = panelWidth

    val ended = film.ending != null
    LaunchedEffect(film.playing, ended) { if (ended) ui.filmEnded() else ui.watch() }
    LaunchedEffect(film.video?.id) { ui.newFilm() }
    LaunchedEffect(film.canJump) { if (!film.canJump) ui.cannotJump() }
    val flight = LocalFilmFlight.current
    LaunchedEffect(flight.waits, film.visible || ended) { if (flight.waits && (film.visible || ended)) flight.filmShown() }
    SideEffect { flight.playerLetsThrough = true }
    val unseen by remember(flight) { derivedStateOf { flight.playerUnseen } }
    LaunchedEffect(unseen) { ui.seen(!unseen) }
    val flies by remember(flight) { derivedStateOf { flight.filmThere < 1f } }
    val shot = remember { FilmShot() }
    SideEffect { if (film.visible) shot.of = film.video?.id }
    BackHandler(ui.panel != null) { ui.back() }

    val dial = remember { Dial() }
    dial.Follow(ui, ended, unseen)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(dial.keys(ui, ended, unseen))
            .then(if (film.playing && film.ending == null) Modifier.keepScreenOn() else Modifier)
            .pointerInput(ui) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    ui.touched()
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                    } while (event.changes.any { it.pressed })
                    ui.touched()
                }
            },
    ) {
        val width = maxWidth.value
        val height = maxHeight.value
        val full = FilmPlaces.full(width, height, film.shape, settings.fit)
        val small = FilmPlaces.small(full, smallFilmBox(width, panelWide, compact, rightHand))
        val panel = ui.panel

        val beside = animateFloatAsState(
            if (panel != null) 1f else 0f,
            when {
                // At once, in between: what was there has gone, and what comes is not there yet.
                reduced -> snap(Motion.Reduced.panel.ms)
                panel != null -> Motion.PanelOpens.film.spec()
                else -> Motion.PanelCloses.film.spec()
            },
            label = "film",
        )
        val (big, little) = rememberFrames(film)
        val drag = ui.seek.drag
        if (drag != null) LaunchedEffect(drag.atMs / BIG_STEP_MS) { big.want(listOf(drag.atMs / BIG_STEP_MS * BIG_STEP_MS)) }
        LaunchedEffect(drag == null) { if (drag == null) big.stop() }

        val ending = film.ending
        val over = animateFloatAsState(if (ended) 1f else 0f, (if (ended) Motion.NextFilm.into else Motion.NextFilm.out).spec(), label = "ended")
        FilmInFlight(flight, film, shot, LocalDensity.current.density, { full.outer }, { small.outer }, { beside.value }) { over.value > 0f }

        // Under the end page everything is only a picture.
        Box(
            Modifier.fillMaxSize().focusProperties { canFocus = !unseen }.then(if (ended) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            // While the picture of its card is in the air, that is the film.
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = maxOf(flight.filmThere, DRAWN) }) {
                Stage { beside.value }
                CompositionLocalProvider(LocalFilmShot provides shot) {
                    FilmPicture(
                        surface, player, settings.colours, film.visible, full, small, { beside.value },
                        dim = Dimming.of(
                            // While searching for the right moment the picture has to be clear.
                            paused = film.video != null && !film.playing && drag == null && ui.seek.jump == null, settings.dimWhenPaused,
                            night = !Showtime.colors.isDay, settings.dimAtNight,
                        ),
                        preview = drag?.let { big[it.atMs / BIG_STEP_MS * BIG_STEP_MS] },
                        previewing = drag != null,
                        film = film.video?.id,
                        atOnce = flies,
                    )
                }
            }
            if (!ended) FilmTaps(ui, film, Modifier.zIndex(Layer.FILM_TAPS))

            // Words on the film keep their place when the controls come and go.
            val isBeside = panel != null
            val seen = if (isBeside) small else full
            val bottom = if (isBeside) small.outer.bottom - 18f else minOf(full.outer.bottom, height - FilmPlaces.BAR) - 28f
            Box(Modifier.fillMaxSize().zIndex(Layer.NOTES).graphicsLayer { alpha = flight.subtitleSeen }) {
                val size = (if (isBeside) 32f else if (compact) 36f else 40f) * settings.subtitleSize.scale
                if (!(drag != null && !isBeside)) {
                    val there = Modifier.withTheFilm(
                        isBeside, { beside.value }, lines.any { it.bitmap != null }, full, small, width, height,
                        fullSize = maxOf((if (compact) 36f else 40f) * settings.subtitleSize.scale, 24f), smallSize = maxOf(32f * settings.subtitleSize.scale, 24f),
                        fullBottom = minOf(full.outer.bottom, height - FilmPlaces.BAR) - 28f, smallBottom = small.outer.bottom - 18f,
                    )
                    Lines(lines, maxOf(size, 24f), settings.subtitleBackground, seen.picture, seen.outer, bottom, there)
                }
                SkipNote(ui, seen.outer, isBeside)
                DragNotes(ui, seen.outer, bottom, isBeside)
                if (!isBeside) StepNote(ui, seen.outer)
                VolumePill(ui, full.outer, height)
            }

            Controls(ui, film, position, little, overFilm = full.outer.top < 60f, dial.bar)
            PanelSide(ui, film, position, FilmPlaces.fitMatters(width, height, film.shape), dial.beside)
        }

        var lastEnding by remember { mutableStateOf(ending) }
        if (ending != null) lastEnding = ending
        val shownEnding = lastEnding
        if (shownEnding != null && (ended || over.value > 0f)) {
            // What no button takes ends here, and does not reach the film below.
            val takes = if (ended) Modifier.pointerInput(Unit) { swallow() } else Modifier
            EndedPage(shownEnding, dial.end, control::playNext, control::stopHere, takes.focusProperties { canFocus = !unseen }.graphicsLayer { alpha = over.value })
        }
    }
}

/** What this says, and once the film is [closed] what it said last. Begins anew with another page on [top]. */
@Composable
private fun <T> StateFlow<T>.keptWhileLeaving(top: StackEntry, closed: () -> Boolean): State<T> {
    val kept = remember { mutableStateOf(value) }
    LaunchedEffect(this, top) { collect { if (!closed()) kept.value = it } }
    return kept
}

private const val BIG_STEP_MS = 1_000L

/** Too little to see. A view that is not drawn at all never gets a film to show. */
private const val DRAWN = 0.005f

/** Tells the flight where the film is, so that its picture sets off from there. */
@Composable
private fun FilmInFlight(
    flight: FilmFlight, film: FilmState, shot: FilmShot, density: Float,
    full: () -> Rect, small: () -> Rect, beside: () -> Float, covered: () -> Boolean,
) {
    val id by rememberUpdatedState(film.video?.id)
    val from by rememberUpdatedState(full())
    val to by rememberUpdatedState(small())
    DisposableEffect(flight, shot, density) {
        val view = object : FilmFlight.View {
            override val videoId get() = id
            override val place get() = lerp(from, to, beside()).let { Rect(it.topLeft * density, it.size * density) }
            override val corner get() = 24f * beside() * density
            override val dim get() = shot.dark()
            override val covered get() = covered()
            override fun picture() = shot.take(id)
        }
        flight.view = view
        onDispose { if (flight.view === view) flight.view = null }
    }
}

/**
 * The words on the film go with it while it shrinks beside a panel and grows back. They are laid out once, for where the
 * film is going, and only moved and scaled. Subtitles that are [pictures] belong to a place in the film's own picture.
 */
private fun Modifier.withTheFilm(
    isBeside: Boolean, beside: () -> Float, pictures: Boolean, full: FilmLayout, small: FilmLayout, width: Float, height: Float,
    fullSize: Float, smallSize: Float, fullBottom: Float, smallBottom: Float,
) = graphicsLayer {
    val t = beside()
    if (t == if (isBeside) 1f else 0f) return@graphicsLayer
    val large = if (pictures) full.picture.width else fullSize
    val little = if (pictures) small.picture.width else smallSize
    val x = if (pictures) full.picture.center.x to small.picture.center.x else full.outer.center.x to small.outer.center.x
    val y = if (pictures) full.picture.bottom to small.picture.bottom else fullBottom to smallBottom
    fun <T> Pair<T, T>.there() = if (isBeside) second else first
    val scale = lerp(large, little, t) / (large to little).there()
    scaleX = scale
    scaleY = scale
    transformOrigin = TransformOrigin(x.there() / width, y.there() / height)
    translationX = (lerp(x.first, x.second, t) - x.there()) * density
    translationY = (lerp(y.first, y.second, t) - y.there()) * density
}

@Composable
private fun rememberFrames(film: FilmState): Pair<Frames, Frames> {
    val thumbnails = LocalAppGraph.current.thumbnails
    val scope = rememberCoroutineScope()
    val px = LocalDensity.current.density
    val video = film.video
    val frames = remember(video?.id, video?.uri, px) {
        fun of(most: Int, rest: Long, width: Int) = Frames(scope, most, rest) { ms -> video?.let { thumbnails.frame(it, ms, width) } }
        // The large one is stretched a little: made quickly is worth more than sharp while a finger moves.
        of(most = 3, rest = 60, (960 * px).toInt()) to of(most = 60, rest = 10, (182 * px).toInt())
    }
    DisposableEffect(frames) {
        onDispose {
            frames.first.clear()
            frames.second.clear()
        }
    }
    return frames
}

/** A tap anywhere that no control took, and a finger going up or down the film for the volume. */
@Composable
private fun FilmTaps(ui: PlayerUi, film: FilmState, modifier: Modifier) {
    val does = stringResource(
        when {
            ui.panel != null -> R.string.player_close_panel
            !ui.bars.shown -> R.string.player_show_controls
            !film.playing -> R.string.player_play_on
            else -> R.string.player_hide_controls
        },
    )
    Box(
        modifier
            .fillMaxSize()
            .semantics {
                contentDescription = does
                onClick { ui.tap(); true }
            }
            .pointerInput(ui) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var volume = false
                    var from = down.position
                    while (true) {
                        val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!finger.pressed) {
                            if (volume) ui.letGoOfVolume() else if (!finger.isConsumed) ui.tap()
                            finger.consume()
                            return@awaitEachGesture
                        }
                        val moved = finger.position - from
                        if (!volume && ui.panel == null && abs(moved.y) > viewConfiguration.touchSlop * 1.5f && abs(moved.y) > abs(moved.x)) {
                            volume = true
                            from = finger.position
                            ui.grabVolume()
                        } else if (volume) {
                            ui.moveVolume((from.y - finger.position.y) / PILL.dp.toPx() * 100)
                            finger.consume()
                        }
                    }
                    if (volume) ui.letGoOfVolume()
                }
            },
    )
}

/** The bars above and below the film. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.Controls(
    ui: PlayerUi,
    film: FilmState,
    position: androidx.compose.runtime.State<Long>,
    small: Frames,
    overFilm: Boolean,
    play: FocusRequester,
) {
    val reduced = LocalReducedMotion.current
    val on = ui.panel == null && ui.bars.shown && !ui.volumeShown && film.ending == null
    val fromPanel = ui.fromPanel
    val flight = LocalFilmFlight.current
    fun move(comes: Move): Move = when {
        reduced && ui.panel != null -> Motion.Reduced.panel
        // Once the film has its new size.
        reduced && fromPanel -> Motion.Reduced.panel.copy(after = Motion.Reduced.panel.ms)
        reduced -> Motion.Reduced.controls
        on -> comes
        ui.panel != null -> Motion.PanelOpens.bars
        else -> Motion.Controls.hide
    }
    val top = animateFloatAsState(if (on) 1f else 0f, move(if (fromPanel) Motion.PanelCloses.topBar else Motion.Controls.show).spec(), label = "top bar")
    val low = animateFloatAsState(if (on) 1f else 0f, move(if (fromPanel) Motion.PanelCloses.playButtons else Motion.Controls.show).spec(), label = "bottom bar")
    val face = if (overFilm) Showtime.colors.bg.copy(alpha = 0.97f) else Showtime.colors.bg
    val layer = if (on) Layer.CONTROLS else Layer.LEAVING
    // What is on its way out is not read out either.
    val quiet = if (on) Modifier else Modifier.gone()
    val noteSeen by remember { derivedStateOf { top.value > 0f } }

    // With the film out of its card, and off again as it goes back.
    fun Modifier.slides(amount: () -> Float, by: Int) = graphicsLayer {
        if (reduced) alpha = amount()
        translationY = (1 - minOf(if (reduced) 1f else amount(), flight.controlsSeen)) * by * density
    }
    if (top.value > 0f || on) {
        Box(
            Modifier.zIndex(layer).then(quiet).slides({ top.value }, -Motion.BAR_DISTANCE)
                .fillMaxWidth().height(FilmPlaces.BAR.dp).background(face).pointerInput(Unit) { swallow() },
        ) {
            when {
                ui.seek.drag != null -> ScrubStrip(ui, film, small)
                ui.seek.jump != null -> JumpBar(ui, small)
                else -> TopBar(ui, film, position)
            }
        }
        if (noteSeen && isSilent() && ui.seek.drag == null && ui.seek.jump == null) {
            SoundIsOff(
                ui,
                Modifier.zIndex(layer).then(quiet).align(Alignment.TopCenter).padding(top = (FilmPlaces.BAR + 24).dp).graphicsLayer { alpha = minOf(top.value, flight.controlsSeen) },
            )
        }
    }
    if (low.value > 0f || on) {
        Box(
            Modifier.zIndex(layer).then(quiet).align(Alignment.BottomCenter).slides({ low.value }, Motion.BAR_DISTANCE)
                .fillMaxWidth().height(FilmPlaces.BAR.dp).background(face).pointerInput(Unit) { swallow() },
        ) { BottomBar(ui, film, position, play) }
    }
}

/** On its way out: not read out, and not for a dial. */
private fun Modifier.gone() = clearAndSetSemantics {}.focusProperties { canFocus = false }

/** Missing a button by a little must not hide the controls or start the film. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.swallow() = awaitEachGesture {
    awaitFirstDown().consume()
}

/** The panel, and what stands under the small film beside it. Both stay until they have left. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.PanelSide(
    ui: PlayerUi,
    film: FilmState,
    position: androidx.compose.runtime.State<Long>,
    fitMatters: Boolean,
    play: FocusRequester,
) {
    val reduced = LocalReducedMotion.current
    val open = ui.panel != null
    fun of(opens: Move, closes: Move) = when {
        // Once the film has its new size.
        reduced && open -> Motion.Reduced.panel.copy(after = Motion.Reduced.panel.ms)
        reduced -> Motion.Reduced.panel
        open -> opens
        else -> closes
    }
    val target = if (open) 1f else 0f
    val side = animateFloatAsState(target, of(Motion.PanelOpens.panel, Motion.PanelCloses.panel).spec(), label = "panel")
    val rise = animateFloatAsState(target, of(Motion.PanelOpens.buttonsRise, Motion.PanelCloses.buttons).spec(), label = "buttons rise")
    val fade = animateFloatAsState(target, of(Motion.PanelOpens.buttonsFade, Motion.PanelCloses.buttons).spec(), label = "buttons fade")
    val name = animateFloatAsState(target, of(Motion.PanelOpens.name, Motion.PanelCloses.buttons).spec(), label = "name")
    val shown = ui.panel ?: ui.before ?: return
    if (!open && side.value == 0f && fade.value == 0f) return

    val pictures = rememberChapterPictures(film)
    fun layer(there: Boolean) = Modifier.zIndex(if (open && there) Layer.CONTROLS else Layer.LEAVING).then(if (open) Modifier else Modifier.gone())
    // Until they can be seen a tap there is one on the film.
    val buttonsSeen by remember { derivedStateOf { fade.value > 0f } }
    val panelSeen by remember { derivedStateOf { side.value > 0f } }
    val turned = LocalLayoutDirection.current == LayoutDirection.Rtl
    BesidePanel(
        ui, film, position, shown, play, { name.value },
        layer(buttonsSeen).graphicsLayer {
            alpha = fade.value
            translationY = if (reduced) 0f else (1 - rise.value) * Motion.LEFT_BUTTONS_DISTANCE * density
        },
    )
    key(film.video?.id) {
        PanelBeside(
            ui, film, position, shown, pictures, fitMatters,
            layer(panelSeen).align(Alignment.CenterEnd)
                .graphicsLayer {
                    if (reduced) alpha = side.value else translationX = (1 - side.value) * size.width * if (turned) -1 else 1
                }
                .pointerInput(Unit) { swallow() },
        )
    }
}

@Composable
private fun rememberChapterPictures(film: FilmState): Frames {
    val thumbnails = LocalAppGraph.current.thumbnails
    val scope = rememberCoroutineScope()
    val width = with(LocalDensity.current) { 114.dp.roundToPx() }
    val video = film.video
    val frames = remember(video?.id, video?.uri, width) {
        Frames(scope, most = 80, restMs = 10) { ms -> video?.let { thumbnails.frame(it, ms, width) } }
    }
    DisposableEffect(frames) { onDispose(frames::clear) }
    return frames
}
