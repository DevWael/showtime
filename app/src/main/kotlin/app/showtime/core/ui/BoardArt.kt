package app.showtime.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density

/**
 * A drawing on a billboard, in the coordinates of the 1280 by 720 picture it comes from. [left] and [right] are its
 * edges: for right-hand drive it moves to the other side of the board but is not itself mirrored.
 */
class BoardArt(val left: Float, val right: Float, val draw: DrawScope.(BillboardColors) -> Unit)

/** The drawings the full-screen messages use. */
object BoardArts {
    /** Reading: a drive in its socket. */
    val drivePlugged = BoardArt(896f, 1116f) { c ->
        socket(896f, 38f, c)
        at(942f, 112f) { usbDrive(DriveMood.RED) }
    }

    /** EmptyDrive: the same drive, grey and sad. */
    val driveEmpty = BoardArt(896f, 1116f) { c ->
        socket(896f, 38f, c)
        at(942f, 112f) { usbDrive(DriveMood.SAD) }
    }

    /** Unplugged: the socket empty, the drive below it. */
    val driveOut = BoardArt(870f, 1116f) { c ->
        socket(896f, 38f, c, empty = true)
        at(922f, 206f, 14f) { usbDrive(DriveMood.RED) }
    }

    /** Welcome. */
    val driveWelcome = BoardArt(864f, 1016f) { at(916f, 158f, 14f) { usbDrive(DriveMood.RED) } }

    /** Permission. */
    val padlock = BoardArt(906f, 1126f) { at(906f, 140f) { padlock() } }

    /** QueueEnd. */
    val filmStrip = BoardArt(898f, 1167f) { c -> at(898f, -70f, -6f) { filmStrip(6, c) } }

    /** QueueEmpty, on its own page beside the menu. */
    val filmStripOnPage = BoardArt(958f, 1239f) { c -> at(958f, -60f, -6f) { filmStrip(7, c) } }

    /** CantPlay, for a damaged file. */
    val tornFilm = BoardArt(850f, 1134f) { c ->
        at(898f, -50f, -7f) {
            drawPath(tornTop, c.paper)
            frame(0, RED_DARK, c)
            frame(1, RED, c)
        }
        at(926f, 342f, 9f) {
            drawPath(tornBottom, c.paper)
            frame(1, RED, c)
            frame(2, RED_DARK, c)
        }
    }

    /** CantPlayKind: what the film is, and under the cross what this unit can do. "8K" over "4K". */
    @Composable
    fun tooMuch(film: String, unit: String): BoardArt {
        val measurer = rememberTextMeasurer()
        return remember(film, unit, measurer) {
            BoardArt(874f, 1144f) { c -> at(874f, 116f) { tooMuch(film, unit, measurer, c) } }
        }
    }
}

private val RED = Color(0xFFFF5C3E)
private val RED_DARK = Color(0xFFC7331A)
private val METAL = Color(0xFFB9AEB0)
private val METAL_LIGHT = Color(0xFFD8CFD0)
private val DARK = Color(0xFF2A0F12)
private val CREAM = Color(0xFFFFF6F0)

private fun DrawScope.at(x: Float, y: Float, degrees: Float = 0f, draw: DrawScope.() -> Unit) = withTransform({
    translate(x, y)
    rotate(degrees, Offset.Zero)
}) { draw() }

private fun DrawScope.box(x: Number, y: Number, w: Number, h: Number, r: Number, color: Color) = drawRoundRect(
    color,
    Offset(x.toFloat(), y.toFloat()),
    Size(w.toFloat(), h.toFloat()),
    CornerRadius(r.toFloat()),
)

private fun DrawScope.socket(x: Float, y: Float, c: BillboardColors, empty: Boolean = false) = translate(x, y) {
    box(0, 0, 220, 96, 20, Color(0xFF5D5154))
    box(0, 0, 220, 22, 11, Color(0xFF7D7073))
    box(52, 56, 116, 40, 6, c.frame)
    if (empty) box(66, 66, 88, 12, 0, METAL)
}

private enum class DriveMood { RED, SAD }

private val driveBody by svg(
    "M4 90c0-10 6-16 16-16h88c10 0 16 6 16 16v130c0 34-26 50-60 50s-60-16-60-50z",
)
private val driveLight by svg("M4 90c0-10 6-16 16-16h22v193c-24-6-38-22-38-47z")
private val drivePlay by svg("M50 118l42 29-42 29z")
private val sadMouth by svg("M46 176a20 20 0 0 1 36 0")

private fun DrawScope.usbDrive(mood: DriveMood) {
    drawCircle(METAL, 40f, Offset(64f, 286f), style = Stroke(10f))
    box(22, 0, 84, 74, 6, METAL)
    box(22, 0, 30, 74, 6, METAL_LIGHT)
    box(38, 22, 18, 18, 0, DARK)
    box(72, 22, 18, 18, 0, DARK)
    if (mood == DriveMood.RED) {
        drawPath(driveBody, RED_DARK)
        drawPath(driveLight, RED)
        drawPath(drivePlay, CREAM)
    } else {
        val face = Color(0xFFF8F2EF)
        drawPath(driveBody, Color(0xFF5D5154))
        drawPath(driveLight, Color(0xFF75696C))
        drawPath(sadMouth, face, style = Stroke(8f, cap = StrokeCap.Round))
        drawCircle(face, 7f, Offset(48f, 140f))
        drawCircle(face, 7f, Offset(80f, 140f))
    }
    drawCircle(DARK, 13f, Offset(64f, 240f))
}

private val shackle by svg("M44 150V92a66 66 0 0 1 132 0v58")
private val lockLight by svg("M34 140h40v190H34c-22 0-34-14-34-34V174c0-20 12-34 34-34z")
private val lockPlay by svg("M88 196l70 40-70 40z")

private fun DrawScope.padlock() {
    drawPath(shackle, METAL, style = Stroke(30f))
    box(0, 140, 220, 190, 34, RED_DARK)
    drawPath(lockLight, RED)
    drawPath(lockPlay, CREAM)
}

private val tornTop by svg("M0 0H200V310l-34 26-32-30-36 32-34-28-32 26-32-22z")
private val tornBottom by svg("M0 24l32-22 32 28 34-26 36 30 32-28 34 24V336H0z")

private fun DrawScope.filmStrip(frames: Int, c: BillboardColors) {
    box(0, 0, 200, frames * 112, 0, c.paper)
    repeat(frames) { frame(it, if (it % 2 == 0) RED_DARK else RED, c) }
}

private fun DrawScope.frame(index: Int, color: Color, c: BillboardColors) = translate(0f, index * 112f) {
    box(34, 8, 132, 96, 6, color)
    for (y in listOf(14, 46, 78)) {
        box(9, y, 15, 20, 4, c.hole)
        box(176, y, 15, 20, 4, c.hole)
    }
}

private val cross by svg("M115 200l40 40M155 200l-40 40")

private fun DrawScope.tooMuch(film: String, unit: String, measurer: TextMeasurer, c: BillboardColors) {
    box(0, 0, 270, 176, 18, c.paper)
    box(18, 18, 234, 140, 6, RED_DARK)
    word(film, heading(88, 88, 800), 135f, 118f, 220f, CREAM, measurer)
    drawPath(cross, METAL, style = Stroke(12f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawRoundRect(METAL, Offset(55f, 266f), Size(160f, 100f), CornerRadius(14f), Stroke(12f))
    word(unit, type(44, 44, 800), 135f, 333f, 130f, c.ink, measurer)
}

/** Centred on [x] with its foot on [baseline], smaller when it would be wider than [room]. */
private fun DrawScope.word(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    x: Float,
    baseline: Float,
    room: Float,
    color: Color,
    measurer: TextMeasurer,
) {
    val one = Density(1f)
    val first = measurer.measure(text, style, density = one)
    val fits = if (first.size.width <= room) first else {
        measurer.measure(text, style.copy(fontSize = style.fontSize * (room / first.size.width)), density = one)
    }
    drawText(fits, color, Offset(x - fits.size.width / 2f, baseline - fits.firstBaseline))
}
