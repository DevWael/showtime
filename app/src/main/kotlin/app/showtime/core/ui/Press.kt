package app.showtime.core.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Keeps a double tap from pressing what has just slid under the finger. The navigator calls [viewChanged] by itself;
 * the player calls it when controls appear or a panel opens.
 */
class TapGuard(private val now: () -> Long = SystemClock::uptimeMillis) {
    private var changedAt = NEVER
    private var lastAt = NEVER
    private var last = Offset.Zero

    fun viewChanged() {
        changedAt = now()
    }

    /** True when a finger going down here counts. [reach] is how far apart two taps in the same spot can be. */
    fun allows(position: Offset, reach: Float): Boolean {
        val at = now()
        val justChanged = at - changedAt < Motion.TAP_GUARD_MS
        val byThatTap = changedAt - lastAt in 0..1_000
        if (justChanged && byThatTap && (position - last).getDistance() <= reach) return false
        last = position
        lastAt = at
        return true
    }

    private companion object {
        const val NEVER = -1_000_000L
    }
}

/** Goes round the whole app. A tap that is ignored is swallowed before anything below can show a press. */
fun Modifier.guardTaps(guard: TapGuard): Modifier = pointerInput(guard) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!guard.allows(down.position, 48.dp.toPx())) {
            down.consume()
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}

/**
 * Keeps every touch from what is inside while [blocked]. A finger that is down when that starts loses its press, and
 * one that went down meanwhile does nothing until all fingers are up, also when [blocked] has ended by then.
 */
@Composable
fun Modifier.blockTouch(blocked: Boolean): Modifier {
    val now by rememberUpdatedState(blocked)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            var swallow = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (now) swallow = true
                if (swallow) event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) swallow = false
            }
        }
    }
}

/**
 * Makes something a button: it shrinks under the finger, or brightens with reduced motion, and shows an outline for
 * a keyboard or the unit's dial. Put it before the background. [radius] is the corner of what is pressed.
 *
 * @param label what a screen reader says, when the words inside do not say it.
 * @param brighten false for the film itself, which never changes brightness.
 */
@Composable
fun Modifier.press(
    onClick: () -> Unit,
    radius: Dp,
    label: String? = null,
    role: Role = Role.Button,
    enabled: Boolean = true,
    brighten: Boolean = true,
    onClickLabel: String? = null,
): Modifier {
    val source = remember { MutableInteractionSource() }
    return pressLook(source, radius, brighten)
        .clickable(source, null, enabled, onClickLabel, role, onClick)
        .spoken(label)
}

/** One of several, such as a tab or a row in a list. */
@Composable
fun Modifier.pressToPick(
    picked: Boolean,
    onClick: () -> Unit,
    radius: Dp,
    label: String? = null,
    role: Role = Role.RadioButton,
): Modifier {
    val source = remember { MutableInteractionSource() }
    return pressLook(source, radius).selectable(picked, source, null, true, role, onClick).spoken(label)
}

@Composable
fun Modifier.pressToSwitch(on: Boolean, onChange: (Boolean) -> Unit, radius: Dp): Modifier {
    val source = remember { MutableInteractionSource() }
    return pressLook(source, radius).toggleable(on, source, null, true, Role.Switch, onChange)
}

private fun Modifier.spoken(label: String?) =
    if (label == null) this else semantics { contentDescription = label }

@Composable
private fun Modifier.pressLook(source: MutableInteractionSource, radius: Dp, brighten: Boolean = true): Modifier {
    val pressed = pressAmount(source)
    val focused by source.collectIsFocusedAsState()
    val look = if (!LocalReducedMotion.current) {
        graphicsLayer {
            val scale = 1f - (1f - Motion.Press.SCALE) * pressed.value
            scaleX = scale
            scaleY = scale
        }
    } else if (brighten) {
        brightened { pressed.value }
    } else {
        this
    }
    return look.focusOutline(focused, radius)
}

/** 0 at rest, 1 fully pressed. A quick tap still goes all the way in before it comes back. */
@Composable
fun pressAmount(source: MutableInteractionSource): State<Float> {
    val amount = remember { Animatable(0f) }
    LaunchedEffect(source) {
        var running: Job? = null
        source.interactions.collect { change: Interaction ->
            when (change) {
                is PressInteraction.Press -> {
                    running?.cancel()
                    running = launch { amount.animateTo(1f, Motion.Press.down.spec()) }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    val goingIn = running
                    running = launch {
                        goingIn?.join()
                        amount.animateTo(0f, Motion.Press.up.spec())
                    }
                }
            }
        }
    }
    return amount.asState()
}

/** CSS brightness(1.25), but only while it is needed. */
private fun Modifier.brightened(amount: () -> Float) = drawWithContent {
    val a = amount()
    if (a == 0f) {
        drawContent()
    } else {
        val b = 1f + (Motion.Press.BRIGHTEN - 1f) * a
        val paint = Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(b, b, b, 1f) }) }
        drawIntoCanvas {
            it.saveLayer(Rect(Offset.Zero, size).inflate(12.dp.toPx()), paint)
            drawContent()
            it.restore()
        }
    }
}

/** 5 wide, 4 away from the control. Only shown for a keyboard or dial: touching never gives focus. */
@Composable
fun Modifier.focusOutline(focused: Boolean, radius: Dp): Modifier {
    val color = LocalColors.current.focus
    return if (!focused) this else drawWithContent {
        drawContent()
        val out = 6.5.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(-out, -out),
            size = Size(size.width + 2 * out, size.height + 2 * out),
            cornerRadius = CornerRadius(radius.toPx() + out),
            style = Stroke(5.dp.toPx()),
        )
    }
}
