package app.showtime.player.screen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.clock
import app.showtime.core.ui.focusOutline
import app.showtime.player.chapters.Chapters
import kotlinx.coroutines.flow.collectLatest

/** The two sizes of the seek bar. Across the whole screen the track lies low, with the times above it. */
enum class SeekBarLook(val track: Float, val handle: Size) {
    WIDE(16f, Size(16f, 44f)),
    BESIDE_PANEL(14f, Size(14f, 48f)),
}

/** How the chapters lie along the bar. Chapters that would be too narrow to see are not drawn apart. */
internal object Segments {
    fun of(chapters: Chapters, width: Float, gap: Float, narrowest: Float): List<ClosedFloatingPointRange<Float>> {
        val n = chapters.size
        val room = width - gap * (n - 1)
        if (n < 2 || room <= 0) return listOf(0f..width)
        val lengths = (0 until n).map { (chapters.endOf(it) - chapters.startOf(it)).toFloat() / chapters.durationMs * room }
        // A few short ones are fine. When most of them are specks, one clean bar says more.
        if (room / n < narrowest) return listOf(0f..width)
        var x = 0f
        return lengths.map { length -> (x..x + length).also { x += length + gap } }
    }
}

/**
 * The seek bar. It always runs from left to right. A drag can go on anywhere on the screen; sliding up past the bar cancels.
 * Only the drawing reads the position, so the rest of the screen does not notice time going by.
 */
@Composable
fun SeekBar(ui: PlayerUi, position: State<Long>, chapters: Chapters, durationMs: Long, look: SeekBarLook, modifier: Modifier = Modifier) =
    LeftToRight {
        val c = Showtime.colors
        val seek = ui.seek
        val source = remember { MutableInteractionSource() }
        val focused by source.collectIsFocusedAsState()
        val glide = rememberGlide(position, ui)
        val length by rememberUpdatedState(durationMs)

        // Where the drag began stays marked, and the mark leaves together with the hint and the badge.
        var startedAt by remember { mutableFloatStateOf(0f) }
        var wentTo by remember { mutableFloatStateOf(0f) }
        val drag = seek.drag
        if (drag != null && durationMs > 0) {
            startedAt = drag.startMs.toFloat() / durationMs
            wentTo = drag.atMs.toFloat() / durationMs
        }
        val marked by animateFloatAsState(
            if (drag != null) 1f else 0f,
            when {
                drag != null -> Motion.dragEnds.copy(ms = 0)
                LocalReducedMotion.current -> Motion.Reduced.badgeOut
                else -> Motion.dragEnds
            }.spec(),
            label = "start mark",
        )
        val name = stringResource(R.string.player_position)
        val second by remember(position) { derivedStateOf { position.value / 1_000 } }
        val says = stringResource(R.string.player_position_of, clock(second * 1_000), clock(durationMs))
        val soft = if (c.isDay) c.red.copy(alpha = 0.35f) else SOFT
        val trackFace = if (c.isDay) c.bg else c.s1

        Box(
            modifier
                .fillMaxWidth()
                .height(76.dp)
                .focusOutline(focused, 20.dp)
                .semantics {
                    contentDescription = name
                    stateDescription = says
                    progressBarRangeInfo = ProgressBarRangeInfo(second.toFloat(), 0f..(durationMs / 1_000f).coerceAtLeast(1f))
                    setProgress { to ->
                        ui.control.seekTo((to * 1_000).toLong().coerceIn(0, (length - 500).coerceAtLeast(0)))
                        true
                    }
                }
                .onKeyEvent { event ->
                    val by = when (event.key) {
                        Key.DirectionLeft -> -10
                        Key.DirectionRight -> 10
                        else -> return@onKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown) ui.skip(by)
                    true
                }
                .focusable(interactionSource = source)
                .pointerInput(seek) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        seek.grab(down.position.x / size.width)
                        var done = false
                        try {
                            while (!done) {
                                val finger = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                // Android took the finger away: nobody let go.
                                if (!finger.pressed && finger.isConsumed) break
                                finger.consume()
                                if (finger.pressed) {
                                    seek.move(finger.position.x / size.width, finger.position.y < -60.dp.toPx())
                                } else {
                                    done = true
                                    ui.release()
                                }
                            }
                        } finally {
                            if (!done) seek.cancel()
                        }
                    }
                }
                .drawBehind {
                    val px = density
                    val thick = look.track * px
                    val top = if (look == SeekBarLook.WIDE) 46 * px else (size.height - thick) / 2
                    val round = CornerRadius(thick / 2)
                    val all = length.coerceAtLeast(1).toFloat()
                    val now = (seek.drag?.atMs?.toFloat() ?: (position.value + glide.value)) / all
                    val at = (now * size.width).coerceIn(0f, size.width)
                    val from = startedAt * size.width
                    val red = if (seek.drag != null) minOf(at, from) else at
                    val until = if (marked > 0f) maxOf(wentTo * size.width, from) else 0f
                    for (part in Segments.of(chapters, size.width, 6 * px, 8 * px)) {
                        val r = Rect(part.start, top, part.endInclusive, top + thick)
                        clipPath(Path().apply { addRoundRect(RoundRect(r, round)) }) {
                            drawRect(trackFace, r.topLeft, r.size)
                            drawRoundRect(c.track, r.topLeft + Offset(px, px), Size(r.width - 2 * px, r.height - 2 * px), round, Stroke(2 * px))
                            if (until > r.left) drawRect(soft, r.topLeft, Size(until - r.left, thick), alpha = marked)
                            if (red > r.left) drawRect(c.red, r.topLeft, Size(red - r.left, thick))
                        }
                    }
                    if (marked > 0f && look == SeekBarLook.BESIDE_PANEL) {
                        val w = 6 * px
                        drawRoundRect(soft, Offset(from - w / 2, size.height - 16 * px), Size(w, 12 * px), CornerRadius(w / 2), alpha = marked)
                    }
                    val handle = Size(look.handle.width * px, look.handle.height * px)
                    val handleTop = if (look == SeekBarLook.WIDE) 32 * px else (size.height - handle.height) / 2
                    val edge = 6 * px
                    drawRoundRect(
                        c.bg,
                        Offset(at - handle.width / 2 - edge, handleTop - edge),
                        Size(handle.width + 2 * edge, handle.height + 2 * edge),
                        CornerRadius(handle.width / 2 + edge),
                    )
                    drawRoundRect(c.ink, Offset(at - handle.width / 2, handleTop), handle, CornerRadius(handle.width / 2))
                },
        )
    }

private val SOFT = androidx.compose.ui.graphics.Color(0xFFFFD3C8)

/** After a jump the handle glides to its new place. The value is how far behind it still is, in milliseconds. */
@Composable
private fun rememberGlide(position: State<Long>, ui: PlayerUi): State<Float> {
    val behind = remember { Animatable(0f) }
    val reduced = LocalReducedMotion.current
    LaunchedEffect(position, reduced) {
        var last = position.value
        var held = false
        androidx.compose.runtime.snapshotFlow { position.value to (ui.seek.drag != null) }.collectLatest { (now, dragging) ->
            val jumped = last - now
            last = now
            // The finger has taken the handle there already.
            val byHand = dragging || held
            held = dragging
            if (reduced || byHand) return@collectLatest behind.snapTo(0f)
            if (jumped in -JUMP_MS..JUMP_MS) {
                if (behind.value != 0f) behind.animateTo(0f, Motion.Skip.handle.spec())
                return@collectLatest
            }
            behind.snapTo(behind.value + jumped)
            behind.animateTo(0f, Motion.Skip.handle.spec())
        }
    }
    return behind.asState()
}

private const val JUMP_MS = 1_500L
