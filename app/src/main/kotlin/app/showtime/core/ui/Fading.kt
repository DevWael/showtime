package app.showtime.core.ui

import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * One thing fades into another. Like Crossfade, but what is leaving takes no more taps, and what is arriving lies on top
 * and takes them at once, also when it was only just leaving itself.
 */
@Composable
fun <T> Fading(
    target: T,
    modifier: Modifier = Modifier,
    move: Move = Motion.page,
    id: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    val transition = updateTransition(target, label = "fading")
    val shown = remember { mutableStateListOf(target) }
    // The same place can have new contents, such as another page of the settings.
    val at = shown.indexOfFirst { id(it) == id(target) }
    if (at < 0) shown += target else if (shown[at] != target) shown[at] = target
    LaunchedEffect(transition.isRunning, target) {
        if (transition.currentState == transition.targetState) shown.removeAll { id(it) != id(transition.targetState) }
    }
    Box(modifier) {
        for (one in shown) {
            key(id(one)) {
                val here = id(one) == id(target)
                val seen by transition.animateFloat({ move.spec() }, label = "seen") { if (id(it) == id(one)) 1f else 0f }
                Box(Modifier.zIndex(if (here) 1f else 0f).graphicsLayer { alpha = seen }.leaving(!here)) { content(one) }
            }
        }
    }
}

/** Nothing in here can be tapped, reached with a dial or read out any more once it is [leaving]. */
@Composable
fun Modifier.leaving(leaving: Boolean): Modifier = blockTouch(leaving).then(
    if (!leaving) Modifier else Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false },
)

/** Soft upper and lower edges while the cards of a list move. At rest nothing is clipped, so a focus outline stays whole. */
fun <T> Modifier.softEdges(transition: Transition<T>, turning: (T, T) -> Boolean): Modifier = this
    .graphicsLayer {
        val moving = transition.isRunning
        clip = moving
        compositingStrategy = if (moving) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }
    .drawWithContent {
        drawContent()
        if (transition.isRunning && turning(transition.currentState, transition.targetState)) {
            val edge = 28.dp.toPx()
            drawRect(
                Brush.verticalGradient(listOf(Color.Black, Color.Transparent), 0f, edge),
                size = Size(size.width, edge), blendMode = BlendMode.DstOut,
            )
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black), size.height - edge, size.height),
                Offset(0f, size.height - edge), Size(size.width, edge), blendMode = BlendMode.DstOut,
            )
        }
    }
