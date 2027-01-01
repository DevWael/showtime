package app.showtime.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.showtime.core.model.Seats

data class CarPaint(
    val body: Color,
    val mirrors: Color,
    val glass: Color,
    val seat: Color,
    val lit: Color,
    val seatEdge: Color,
    val wheel: Color,
) {
    companion object {
        /** On the two big answers of "Put the controls nearest the driver". */
        @Composable
        fun onAnswer(picked: Boolean): CarPaint {
            val c = LocalColors.current
            return when {
                !c.isDay -> CarPaint(
                    Color(0xFFB9AEB0), Color(0xFF8D8083), if (picked) c.s3 else c.s2, Color(0xFF7D7073), c.red,
                    Color(0xFF8D8083), Color(0xFFF8F2EF),
                )
                picked -> CarPaint(
                    c.s3, c.s3, c.pickedSurface, Color(0xFF8D6F68), Color(0xFFFF5C3E), c.s3, Color(0xFFF8F2EF),
                )
                else -> CarPaint(
                    Color(0xFF5D2A2E), Color(0xFF5D2A2E), c.s2, Color(0xFFCFAEA6), c.red, Color(0xFF5D2A2E),
                    Color(0xFF2A0F12),
                )
            }
        }

        /** In the player's Sound panel. */
        @Composable
        fun onPanel(): CarPaint {
            val c = LocalColors.current
            return CarPaint(
                body = if (c.isDay) Color(0xFFB9AEB0) else Color(0xFF50444A),
                mirrors = c.s3,
                glass = c.bg,
                seat = if (c.isDay) Color(0xFF7D7073) else Color(0xFF8D8083),
                lit = c.red,
                seatEdge = c.s1,
                wheel = c.ink,
            )
        }
    }
}

private val mirrors by svg("M14 118c-10 2-14 10-12 20l16 2zM226 118c10 2 14 10 12 20l-16 2z")
private val body by svg(
    "M62 8c36-8 80-8 116 0 26 6 38 26 41 58 5 52 5 280 0 336-3 34-16 50-42 56-36 6-78 6-114 0-26-6-39-22-42-56-5-56" +
        "-5-284 0-336 3-32 15-52 41-58z",
)
private val windscreen by svg("M38 132c50-26 114-26 164 0l-14 44c-42-14-94-14-136 0z")
private val rearWindow by svg("M50 408c44 12 96 12 140 0l10 26c-50 14-110 14-160 0z")
private val sideWindows by svg(
    "M34 148l12 40v196l-10 18c-4-80-4-180-2-254zM206 148l-12 40v196l10 18c4-80 4-180 2-254z",
)

/**
 * The car seen from above, nose up. [lit] seats are red; [wheelRight] puts the wheel on the right. Never mirrored:
 * the driver's side is what it shows.
 */
@Composable
fun CarFromAbove(lit: Seats, wheelRight: Boolean, paint: CarPaint, modifier: Modifier = Modifier, width: Dp = 146.dp) {
    Canvas(modifier.size(width, width * 470 / 240)) {
        scale(size.width / 240f, size.width / 240f, Offset.Zero) {
            drawPath(mirrors, paint.mirrors)
            drawPath(body, paint.body)
            drawPath(windscreen, paint.glass)
            drawPath(rearWindow, paint.glass)
            drawPath(sideWindows, paint.glass)
            fun seat(x: Float, y: Float, w: Float, h: Float, on: Boolean) {
                val color = if (on) paint.lit else paint.seat
                val bench = Size(w - 8f, 26f)
                val at = Offset(x + 4f, y + h - 18f)
                drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(16f))
                drawRoundRect(color, at, bench, CornerRadius(13f))
                drawRoundRect(paint.seatEdge, at, bench, CornerRadius(13f), Stroke(4f))
            }
            val front = lit == Seats.FRONT || lit == Seats.EVERYONE
            val back = lit == Seats.BACK || lit == Seats.EVERYONE
            seat(54f, 206f, 62f, 70f, front || (lit == Seats.DRIVER && !wheelRight))
            seat(124f, 206f, 62f, 70f, front || (lit == Seats.DRIVER && wheelRight))
            for (x in listOf(52f, 98f, 144f)) seat(x, 312f, 44f, 64f, back)
            drawCircle(paint.wheel, 17f, Offset(if (wheelRight) 155f else 85f, 194f), style = Stroke(6f))
        }
    }
}
