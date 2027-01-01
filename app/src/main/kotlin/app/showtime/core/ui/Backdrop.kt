package app.showtime.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser

/** A path exactly as the SVG in design/html has it. */
internal fun svg(data: String): Lazy<Path> = lazy { PathParser().parsePathString(data).toPath() }

private val backHill by svg("M0 590c190-54 350-64 560-34s420 20 720-36v200H0z")
private val frontHill by svg("M0 664c260-38 500-34 720-14s380 2 560-24v94H0z")

/** Dusk, or a pink day, behind every page with the main menu. Stretches with the screen, as the design does. */
@Composable
fun DuskBackground(modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Canvas(modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(c.duskTop, c.duskBottom)))
        scale(size.width / 1280f, size.height / 720f, pivot = Offset.Zero) {
            drawPath(backHill, c.hillBack)
            drawPath(frontHill, c.hillFront)
        }
    }
}
