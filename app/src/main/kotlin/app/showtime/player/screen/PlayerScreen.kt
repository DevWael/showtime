package app.showtime.player.screen

import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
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
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.nav.LocalAppGraph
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
    val film by control.film.collectAsStateWithLifecycle()
    val player by control.player.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val position = control.positionMs.collectAsStateWithLifecycle()
    val lines by control.lines.collectAsStateWithLifecycle()
    val compact = Showtime.compact
    val rightHand = Showtime.rightHand
    val reduced = LocalReducedMotion.current
    val panelWide = panelWidth

    val ended = film.ending != null
    LaunchedEffect(film.playing, ended) { if (ended) ui.filmEnded() else ui.watch() }
    LaunchedEffect(film.video?.id) { ui.newFilm() }
    val flight = LocalFilmFlight.current
    LaunchedEffect(flight.waits, film.visible || ended) { if (flight.waits && (film.visible || ended)) flight.filmShown() }
    BackHandler(ui.panel != null) { ui.back() }

    val dial = remember { Dial() }
    dial.Follow(ui, ended)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(dial.keys(ui, ended))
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
                reduced -> Motion.Reduced.panel.copy(after = Motion.Reduced.panel.ms)
                panel != null -> Motion.PanelOpens.film
                else -> Motion.PanelCloses.film
            }.spec(),
            label = "film",
        )
        val (big, little) = rememberFrames(film)
        val drag = ui.seek.drag
        if (drag != null) LaunchedEffect(drag.atMs / BIG_STEP_MS) { big.want(listOf(drag.atMs / BIG_STEP_MS * BIG_STEP_MS)) }
        LaunchedEffect(drag == null) { if (drag == null) big.stop() }

        // Under the end page everything is only a picture.
        Box(Modifier.fillMaxSize().then(if (ended) Modifier.clearAndSetSemantics {} else Modifier)) {
            Stage { beside.value }
            FilmPicture(
                surface, player, settings.colours, film.visible, full, small, { beside.value },
                dim = Dimming.of(
                    // While searching for the right moment the picture has to be clear.
                    paused = !film.playing && drag == null && ui.seek.jump == null, settings.dimWhenPaused,
                    night = !Showtime.colors.isDay, settings.dimAtNight,
                ),
                preview = drag?.let { big[it.atMs / BIG_STEP_MS * BIG_STEP_MS] },
                previewing = drag != null,
                film = film.video?.id,
            )
            if (!ended) FilmTaps(ui, film, Modifier.zIndex(Layer.FILM_TAPS))

            // Words on the film keep their place when the controls come and go.
            val isBeside = panel != null
            val seen = if (isBeside) small else full
            val bottom = if (isBeside) small.outer.bottom - 18f else minOf(full.outer.bottom, height - FilmPlaces.BAR) - 28f
            Box(Modifier.fillMaxSize().zIndex(Layer.NOTES)) {
                val size = (if (isBeside) 32f else if (compact) 36f else 40f) * settings.subtitleSize.scale
                if (!(drag != null && !isBeside)) {
                    Lines(lines, maxOf(size, 24f), settings.subtitleBackground, seen.picture, seen.outer, bottom)
                }
                SkipNote(ui, seen.outer, isBeside)
                DragNotes(ui, seen.outer, bottom, isBeside)
                if (!isBeside) StepNote(ui, seen.outer)
                VolumePill(ui, full.outer, height)
            }

            Controls(ui, film, position, little, overFilm = full.outer.top < 60f, dial.bar)
            PanelSide(ui, film, position, FilmPlaces.fitMatters(width, height, film.shape), dial.beside)
        }

        val ending = film.ending
        val over by animateFloatAsState(if (ended) 1f else 0f, (if (ended) Motion.NextFilm.into else Motion.NextFilm.out).spec(), label = "ended")
        var lastEnding by remember { mutableStateOf(ending) }
        if (ending != null) lastEnding = ending
        val shownEnding = lastEnding
        if (shownEnding != null && (ended || over > 0f)) {
            // What no button takes ends here, and does not reach the film below.
            val takes = if (ended) Modifier.pointerInput(Unit) { swallow() } else Modifier
            EndedPage(shownEnding, dial.end, control::playNext, control::stopHere, takes.graphicsLayer { alpha = over })
        }
    }
}

private const val BIG_STEP_MS = 1_000L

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
    val fromPanel = ui.before != null
    fun move(comes: Move): Move = when {
        reduced -> if (ui.panel != null || fromPanel) Motion.Reduced.panel else Motion.Reduced.controls
        on -> comes
        ui.panel != null -> Motion.PanelOpens.bars
        else -> Motion.Controls.hide
    }
    val top = animateFloatAsState(if (on) 1f else 0f, move(if (fromPanel) Motion.PanelCloses.topBar else Motion.Controls.show).spec(), label = "top bar")
    val low = animateFloatAsState(if (on) 1f else 0f, move(if (fromPanel) Motion.PanelCloses.playButtons else Motion.Controls.show).spec(), label = "bottom bar")
    val face = if (overFilm) Showtime.colors.bg.copy(alpha = 0.97f) else Showtime.colors.bg
    val layer = if (on) Layer.CONTROLS else Layer.LEAVING
    // What is on its way out is not read out either.
    val quiet = if (on) Modifier else Modifier.clearAndSetSemantics {}

    fun Modifier.slides(amount: () -> Float, by: Int) = graphicsLayer {
        if (reduced) alpha = amount() else translationY = (1 - amount()) * by * density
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
        if (isSilent() && ui.seek.drag == null && ui.seek.jump == null) {
            SoundIsOff(
                ui,
                Modifier.zIndex(layer).then(quiet).align(Alignment.TopCenter).padding(top = (FilmPlaces.BAR + 24).dp).graphicsLayer { alpha = top.value },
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
    fun of(opens: Move, closes: Move) = (if (reduced) Motion.Reduced.panel else if (open) opens else closes)
    val target = if (open) 1f else 0f
    val side = animateFloatAsState(target, of(Motion.PanelOpens.panel, Motion.PanelCloses.panel).spec(), label = "panel")
    val rise = animateFloatAsState(target, of(Motion.PanelOpens.buttonsRise, Motion.PanelCloses.buttons).spec(), label = "buttons rise")
    val fade = animateFloatAsState(target, of(Motion.PanelOpens.buttonsFade, Motion.PanelCloses.buttons).spec(), label = "buttons fade")
    val name = animateFloatAsState(target, of(Motion.PanelOpens.name, Motion.PanelCloses.buttons).spec(), label = "name")
    val shown = ui.panel ?: ui.before ?: return
    if (!open && side.value == 0f && fade.value == 0f) return

    val pictures = rememberChapterPictures(film)
    val layer = Modifier.zIndex(if (open) Layer.CONTROLS else Layer.LEAVING).then(if (open) Modifier else Modifier.clearAndSetSemantics {})
    val turned = LocalLayoutDirection.current == LayoutDirection.Rtl
    BesidePanel(
        ui, film, position, shown, play, { name.value },
        layer.graphicsLayer {
            alpha = fade.value
            translationY = if (reduced) 0f else (1 - rise.value) * Motion.LEFT_BUTTONS_DISTANCE * density
        },
    )
    key(film.video?.id) {
        PanelBeside(
            ui, film, position, shown, pictures, fitMatters,
            layer.align(Alignment.CenterEnd)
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
