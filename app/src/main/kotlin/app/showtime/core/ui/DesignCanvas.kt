package app.showtime.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

val LocalCompact = staticCompositionLocalOf { false }

/** How the design lies on a screen of a certain size. One dp is [scale] pixels. */
data class CanvasFit(val compact: Boolean, val scale: Float, val widthDp: Float, val heightDp: Float)

/**
 * 1200 by 660 pixels or more: the 1280 by 720 canvas. Smaller: the 1024 by 600 one. The design always fits whole;
 * a screen of another shape gives extra width or extra height, never less.
 */
fun fitCanvas(widthPx: Int, heightPx: Int): CanvasFit {
    val compact = widthPx < 1200 || heightPx < 660
    val w = if (compact) 1024f else 1280f
    val h = if (compact) 600f else 720f
    val scale = minOf(widthPx / w, heightPx / h).coerceAtLeast(0.1f)
    return CanvasFit(compact, scale, widthPx / scale, heightPx / scale)
}

/**
 * Makes `dp` and `sp` inside mean the numbers in design/html, whatever the unit says its density is. The system's
 * text size is left out on purpose: the smallest text here is 24 already, and the layout has no room to grow.
 */
@Composable
fun DesignCanvas(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val fit = remember(constraints) { fitCanvas(constraints.maxWidth, constraints.maxHeight) }
        CompositionLocalProvider(
            LocalDensity provides Density(fit.scale, fontScale = 1f),
            LocalCompact provides fit.compact,
        ) {
            Box(Modifier.fillMaxSize()) { content() }
        }
    }
}
