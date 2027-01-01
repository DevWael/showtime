package app.showtime.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Turns a place along the slider into 0 to 100 and back. At 0 a short end stays, so there is a handle to hold. */
internal object LevelMath {
    fun end(level: Int, width: Float, stub: Float) = stub + (width - stub) * level.coerceIn(0, 100) / 100f

    /** The finger holds the middle of the handle, [grip] before the end. */
    fun level(x: Float, width: Float, stub: Float, grip: Float): Int =
        ((x + grip - stub) / (width - stub).coerceAtLeast(1f) * 100f).roundToInt().coerceIn(0, 100)
}

private val STUB = 36.dp
private val GRIP = 18.dp

/**
 * Brightness and volume, 0 to 100: a large fill with a handle at its end. Touch anywhere or drag. Runs left to right
 * on both sides, like the seek bar.
 */
@Composable
fun LevelSlider(
    level: Int,
    onChange: (Int) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    height: Dp = 88.dp,
    onDone: () -> Unit = {},
) = LeftToRight {
    val c = LocalColors.current
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val now by rememberUpdatedState(level)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val mark = icon?.let { painterResource(it) }
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .focusOutline(focused, 28.dp)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(level.toFloat(), 0f..100f)
                setProgress { to -> change(to.roundToInt().coerceIn(0, 100)); done(); true }
            }
            .onKeyEvent { event ->
                val step = when (event.key) {
                    Key.DirectionRight, Key.Plus -> 5
                    Key.DirectionLeft, Key.Minus -> -5
                    else -> return@onKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) change((now + step).coerceIn(0, 100)) else done()
                true
            }
            .focusable(interactionSource = source)
            .pointerInput(Unit) {
                val stub = STUB.toPx()
                val grip = GRIP.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    change(LevelMath.level(down.position.x, size.width.toFloat(), stub, grip))
                    do {
                        val event = awaitPointerEvent()
                        val finger = event.changes.firstOrNull { it.id == down.id } ?: break
                        // Something above took the finger, for instance the player opening over this page.
                        if (finger.isConsumed) break
                        if (finger.position != finger.previousPosition) {
                            change(LevelMath.level(finger.position.x, size.width.toFloat(), stub, grip))
                        }
                        finger.consume()
                    } while (finger.pressed)
                    done()
                }
            }
            .clip(RoundedCornerShape(28.dp))
            .drawBehind {
                val end = LevelMath.end(level, size.width, STUB.toPx())
                drawRect(c.s3)
                drawRect(c.ink, size = Size(end, size.height))
                if (mark != null) {
                    // Dark on the fill, light beside it.
                    clipRect(right = end - 30.dp.toPx()) { mark(mark, c.bg) }
                    clipRect(left = end) { mark(mark, c.ink) }
                }
                val handle = Size(8.dp.toPx(), 40.dp.toPx())
                drawRoundRect(
                    c.bg,
                    Offset(end - GRIP.toPx() - handle.width / 2, (size.height - handle.height) / 2),
                    handle,
                    CornerRadius(handle.width / 2),
                )
            },
    )
}

private fun DrawScope.mark(painter: Painter, color: androidx.compose.ui.graphics.Color) {
    val side = 44.dp.toPx()
    translate(22.dp.toPx(), (size.height - side) / 2) {
        with(painter) { draw(Size(side, side), colorFilter = ColorFilter.tint(color)) }
    }
}

/** The slider with its number. */
@Composable
fun LevelRow(
    level: Int,
    onChange: (Int) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    onDone: () -> Unit = {},
) = Row(modifier, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
    LevelSlider(level, onChange, label, Modifier.weight(1f), icon, onDone = onDone)
    // Wide enough for 100.
    Words(
        level.toString(),
        ShowtimeType.level,
        Modifier.width(80.dp).silent(),
        maxLines = 1,
        align = TextAlign.End,
    )
}
