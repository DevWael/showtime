package app.showtime.player.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.ui.Icon
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LocalInk
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.NightColors
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.clock
import app.showtime.core.ui.heading
import app.showtime.core.ui.press
import app.showtime.core.ui.silent
import app.showtime.core.ui.type
import kotlin.math.abs
import kotlin.math.roundToInt

private val NOTE = Color(0xE0100D0E)

/** Keeps the last words while they fade away. */
@Composable
private fun <T : Any> rememberLast(now: T?): T? {
    var last by remember { mutableStateOf(now) }
    if (now != null) last = now
    return last
}

/** "+30" on the side the film moved to. Always the same side for the same direction. */
@Composable
fun SkipNote(ui: PlayerUi, film: Rect, beside: Boolean) {
    val badge = ui.seek.badge
    val shown by animateFloatAsState(
        if (badge != null) 1f else 0f,
        when {
            badge != null -> Motion.Skip.badgeIn
            LocalReducedMotion.current -> Motion.Reduced.badgeOut
            else -> Motion.Skip.badgeOut
        }.spec(),
        label = "badge",
    )
    val last = rememberLast(badge) ?: return
    if (shown == 0f) return
    val words = when {
        last.seconds == 0L -> stringResource(if (last.forward) R.string.player_the_end else R.string.player_the_start)
        else -> (if (last.seconds > 0) "+" else "−") + abs(last.seconds)
    }
    OverFilm(film) {
        Note(
            Modifier
                .align(if (last.forward) AbsoluteAlignment.CenterRight else AbsoluteAlignment.CenterLeft)
                .absoluteOffset(x = (film.width * 200 / 1280 * if (last.forward) -1 else 1).dp, y = if (beside) 0.dp else (-14).dp)
                .graphicsLayer { alpha = shown },
            beside,
        ) { Words(words, if (beside) heading(30, 34, 750, tabular = true) else heading(56, 64, 750, tabular = true), color = Color.White, maxLines = 1) }
    }
}

/**
 * What letting go will do, and beside a panel also the time, as there is no room for it in large numbers below. They
 * leave together.
 */
@Composable
fun DragNotes(ui: PlayerUi, film: Rect, bottom: Float, beside: Boolean) {
    val drag = ui.seek.drag
    val shown by animateFloatAsState(
        if (drag != null) 1f else 0f,
        when {
            drag != null -> Motion.dragEnds.copy(ms = 0)
            LocalReducedMotion.current -> Motion.Reduced.badgeOut
            else -> Motion.dragEnds
        }.spec(),
        label = "drag",
    )
    val last = rememberLast(drag) ?: return
    if (shown == 0f) return
    val hint = stringResource(if (last.away) R.string.player_let_go_to_stay else R.string.player_let_go_to_play)
    OverFilm(film) {
        if (!beside) {
            Hint(hint, Modifier.align(Alignment.BottomCenter).offset(y = (bottom - film.bottom + 4).dp).graphicsLayer { alpha = shown })
            return@OverFilm
        }
        Hint(hint, Modifier.align(Alignment.TopCenter).offset(y = 12.dp).graphicsLayer { alpha = shown }, small = true)
        Note(Modifier.align(Alignment.Center).graphicsLayer { alpha = shown }, beside = true) {
            if (last.away) {
                Words(stringResource(R.string.player_back_to, clock(last.startMs)), heading(30, 34, 750, tabular = true), color = Color.White, maxLines = 1)
            } else {
                Words(clock(last.atMs), heading(30, 34, 750, tabular = true), color = Color.White, maxLines = 1)
                Words(distance(last.movedMs), heading(26, 34, 600, tabular = true), Modifier.padding(start = 12.dp), color = Color(0xFFFFD3C8), maxLines = 1)
            }
        }
    }
}

/** While steps of a second are made. */
@Composable
fun StepNote(ui: PlayerUi, film: Rect) {
    if (ui.seek.jump?.stepping != true) return
    OverFilm(film) {
        Hint(stringResource(R.string.player_press_play), Modifier.align(Alignment.TopCenter).offset(y = (120 - film.top).coerceAtLeast(20f).dp))
    }
}

@Composable
private fun OverFilm(film: Rect, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) = LeftToRight {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.absoluteOffset(film.left.dp, film.top.dp).size(film.width.dp, film.height.dp).silent(), content = content)
    }
}

@Composable
private fun Note(modifier: Modifier, beside: Boolean, content: @Composable () -> Unit) = Row(
    modifier
        .background(NOTE, RoundedCornerShape(if (beside) 16.dp else 30.dp))
        .padding(horizontal = if (beside) 18.dp else 34.dp, vertical = if (beside) 8.dp else 14.dp),
    verticalAlignment = Alignment.CenterVertically,
) { content() }

@Composable
private fun Hint(words: String, modifier: Modifier, small: Boolean = false) = Words(
    words,
    if (small) type(25, 32, 600) else type(30, 40, 600),
    modifier.background(NOTE, RoundedCornerShape(14.dp)).padding(horizontal = if (small) 14.dp else 22.dp, vertical = if (small) 4.dp else 8.dp),
    color = Color.White,
    maxLines = 1,
)

/** Shown with the controls for as long as nothing can be heard. */
@Composable
fun SoundIsOff(ui: PlayerUi, modifier: Modifier = Modifier) {
    val c = Showtime.colors
    CompositionLocalProvider(LocalInk provides c.bg) {
        LeftToRight {
            Row(
                modifier
                    .height(88.dp)
                    .press(ui::switchSound, 30.dp)
                    .background(c.ink, RoundedCornerShape(30.dp))
                    .padding(start = 26.dp, end = 34.dp),
                Arrangement.spacedBy(16.dp),
                Alignment.CenterVertically,
            ) {
                Icon(R.drawable.ic_sound_off, 48.dp)
                Words(stringResource(R.string.player_sound_is_off), type(32, 40, 700), maxLines = 1)
            }
        }
    }
}

/** The volume while a finger goes up or down the film. It lies on the film, so it looks the same day and night. */
@Composable
fun VolumePill(ui: PlayerUi, film: Rect, height: Float) {
    val volume = LocalAppGraph.current.volume
    val shown by animateFloatAsState(
        if (ui.volumeShown) 1f else 0f,
        (if (ui.volumeShown) Motion.VolumeLevel.show else Motion.VolumeLevel.hide).spec(),
        label = "volume",
    )
    if (shown == 0f) return
    val c = NightColors
    val level by volume.level.collectAsStateWithLifecycle()
    val muted by volume.muted.collectAsStateWithLifecycle()
    val now = if (muted) 0 else level
    val name = stringResource(R.string.player_volume)
    val compact = Showtime.compact
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = if (compact) 24.dp else 32.dp)
                .size(148.dp, PILL.dp)
                .clip(RoundedCornerShape(48.dp))
                .semantics {
                    contentDescription = name
                    progressBarRangeInfo = ProgressBarRangeInfo(now.toFloat(), 0f..100f)
                    setProgress { volume.set(it.roundToInt()); true }
                }
                .drawBehind {
                    drawRect(c.s2)
                    val top = size.height * (1 - now / 100f)
                    drawRect(c.ink, Offset(0f, top), Size(size.width, size.height - top))
                    // An end to hold, as on the other sliders.
                    val bar = Size(40.dp.toPx(), 8.dp.toPx())
                    val y = (top + 14.dp.toPx()).coerceAtMost(size.height - 22.dp.toPx())
                    if (now > 0) drawRoundRect(c.bg, Offset((size.width - bar.width) / 2, y), bar, CornerRadius(bar.height / 2))
                },
        ) {
            // Loud enough for the fill to reach the number: then it goes below the end of the fill.
            val onFill = now > 76
            val numberAt = if (onFill) PILL * (1 - now / 100f) + 26 else 32f
            Words(
                now.toString(),
                heading(if (now == 100) 60 else 72, 80, 750, tabular = true),
                Modifier.align(Alignment.TopCenter).fillMaxWidth().offset(y = numberAt.dp).silent(),
                color = if (onFill) c.bg else c.ink,
                maxLines = 1,
                align = TextAlign.Center,
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = (-20).dp)
                    .size(108.dp)
                    .press(ui::switchSound, 34.dp, stringResource(if (now == 0) R.string.player_unmute else R.string.player_mute))
                    .background(Color(0xFFD8CDCA), RoundedCornerShape(34.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (now == 0) R.drawable.ic_sound_off else R.drawable.ic_sound, 76.dp, color = Color(0xFF171213))
            }
        }
        // On a film that fills the screen the words need something behind them.
        val overFilm = height - film.bottom < 60
        Words(
            stringResource(R.string.player_drag_for_volume),
            type(if (compact) 26 else 30, 38, 600),
            Modifier
                .align(Alignment.BottomStart)
                .offset(x = if (compact) 24.dp else 32.dp, y = (-27).dp)
                .then(if (overFilm) Modifier.background(NOTE, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 6.dp) else Modifier),
            color = Color.White,
            maxLines = 1,
        )
    }
}

/** As high as the whole way from silent to loud under the finger. */
const val PILL = 416f
