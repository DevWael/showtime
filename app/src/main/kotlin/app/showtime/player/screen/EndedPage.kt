package app.showtime.player.screen

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.model.VolumeKind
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
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.silent
import app.showtime.core.ui.type
import app.showtime.player.film.Ending

private val SHADE = Color(0xFF0B0A0C)
private val SHADES = listOf(0f to 1f, .4f to 1f, .46f to .9f, .54f to .68f, .62f to .4f, .7f to .18f, .79f to .05f, .88f to 0f)

/** The film is over and the next one waits. It lies on a film picture, so it looks the same day and night. */
@Composable
fun EndedPage(ending: Ending, play: FocusRequester, onPlay: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val compact = Showtime.compact
    val turned = Showtime.rightHand
    val name = stringResource(R.string.player_up_next)
    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black).semantics { paneTitle = name }) {
        val picture = rememberPoster(ending.next, maxWidth)
        if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(
            Modifier.fillMaxSize().drawBehind {
                val stops = SHADES.map { (at, alpha) -> (if (turned) 1 - at else at) to SHADE.copy(alpha = alpha) }.sortedBy { it.first }
                drawRect(Brush.horizontalGradient(*stops.toTypedArray()))
            },
        )
        val side = if (compact) 48.dp else 64.dp
        Column(
            Modifier.align(Alignment.CenterStart).padding(horizontal = side).fillMaxHeight().widthIn(max = maxWidth * 0.6f),
            Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (ending.seconds != null) Countdown(ending.seconds)
                Words(name, type(36, 45, 600), color = Color.White, maxLines = 1)
            }
            Spacer(Modifier.height(if (compact) 18.dp else 28.dp))
            Title(ending.next.title, if (compact) 88 else 120)
            Spacer(Modifier.height(12.dp))
            val place = stringResource(
                when (ending.next.volumeKind) {
                    VolumeKind.USB -> R.string.player_place_usb
                    VolumeKind.SD -> R.string.player_place_sd
                    VolumeKind.TABLET -> R.string.player_place_tablet
                },
            )
            Words(
                if (ending.next.durationMs > 0) stringResource(R.string.player_length_place, clock(ending.next.durationMs), place)
                else place.replaceFirstChar { it.uppercase() },
                type(32, 40, tabular = true), color = Color(0xFFE5DBD8), maxLines = 1,
            )
            Spacer(Modifier.height(if (compact) 28.dp else 40.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Answer(stringResource(R.string.player_play_now), R.drawable.ic_play, true, onPlay, Modifier.focusRequester(play))
                Answer(stringResource(R.string.player_stop_here), R.drawable.ic_close, false, onStop, Modifier)
            }
        }
    }
}

@Composable
private fun Title(title: String, largest: Int) {
    val style = heading(largest, largest * 1.08f, 750)
    BasicText(
        title,
        Modifier.semantics { heading() }.height((largest * 1.08f).dp),
        style.merge(TextStyle(color = Color.White)).copy(lineHeight = 1.08.em()),
        overflow = TextOverflow.Ellipsis,
        maxLines = 2,
        autoSize = TextAutoSize.StepBased(44.sp, largest.sp, 2.sp),
    )
}

private fun Double.em() = androidx.compose.ui.unit.TextUnit(toFloat(), androidx.compose.ui.unit.TextUnitType.Em)

@Composable
private fun Answer(words: String, icon: Int, first: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val c = NightColors
    val compact = Showtime.compact
    val radius = if (first) 34.dp else 30.dp
    CompositionLocalProvider(LocalInk provides if (first) c.onRed else c.ink) {
        LeftToRight {
            Row(
                modifier
                    .size(if (first) (if (compact) 280.dp else 320.dp) else (if (compact) 260.dp else 280.dp), if (compact) 100.dp else 120.dp)
                    .press(onClick, radius)
                    .background(if (first) c.red else c.s2, RoundedCornerShape(radius))
                    .padding(start = if (first) 20.dp else 22.dp, end = if (first) 32.dp else 24.dp),
                Arrangement.spacedBy(if (first) 8.dp else 14.dp, Alignment.CenterHorizontally),
                Alignment.CenterVertically,
            ) {
                Icon(icon, if (first) 58.dp else 40.dp)
                Words(words, type(if (compact) 32 else 36, 45, 700), maxLines = 1)
            }
        }
    }
}

/** A ring that loses a tenth every second: evenly, or in one step with reduced motion. */
@Composable
private fun Countdown(seconds: Int) {
    val says = pluralStringResource(R.plurals.player_seconds_to_next, seconds, seconds)
    val left by animateFloatAsState(
        seconds.toFloat(),
        if (LocalReducedMotion.current) snap() else tween(Motion.COUNTDOWN_STEP_MS.toInt(), easing = Motion.Even),
        label = "ring",
    )
    Box(
        Modifier.size(112.dp).semantics { contentDescription = says }.drawBehind {
            val line = RING_LINE.dp.toPx()
            val inset = (size.width - 2 * RING_RADIUS.dp.toPx()) / 2
            val box = Size(size.width - 2 * inset, size.height - 2 * inset)
            drawArc(NightColors.off, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(line))
            drawArc(NightColors.red, -90f, 36f * left, false, Offset(inset, inset), box, style = Stroke(line, cap = StrokeCap.Round))
        },
        contentAlignment = Alignment.Center,
    ) {
        Words(seconds.toString(), type(48, 56, 750, tabular = true), Modifier.silent(), color = Color.White, maxLines = 1)
    }
}

private const val RING_RADIUS = 48f
private const val RING_LINE = 10f
