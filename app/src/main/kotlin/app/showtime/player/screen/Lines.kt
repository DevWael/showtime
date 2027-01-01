@file:OptIn(UnstableApi::class)

package app.showtime.player.screen

import android.graphics.Typeface
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import app.showtime.core.model.SubtitleBackground
import app.showtime.core.model.SubtitleSize
import app.showtime.core.ui.Words
import app.showtime.core.ui.type
import kotlin.math.roundToInt

/** How large the letters are, as a part of the medium size. */
val SubtitleSize.scale
    get() = when (this) {
        SubtitleSize.SMALL -> 0.8f
        SubtitleSize.MEDIUM -> 1f
        SubtitleSize.LARGE -> 1.25f
        SubtitleSize.VERY_LARGE -> 1.5f
    }

/**
 * The subtitle on screen. Spoken words stand in the middle at the bottom whatever the file says, as they should be easy to
 * find; only what the file puts at the top, because something below must stay free, goes to the top. Subtitles that are
 * pictures keep their place in the film.
 *
 * @param picture where the whole picture of the film is, and [seen] the part of it on screen.
 * @param bottom where the lowest line ends.
 */
@Composable
fun Lines(
    cues: List<Cue>,
    size: Float,
    background: SubtitleBackground,
    picture: Rect,
    seen: Rect,
    bottom: Float,
    modifier: Modifier = Modifier,
) {
    if (cues.isEmpty()) return
    val words = cues.filter { it.bitmap == null && !it.text.isNullOrBlank() }
    val (above, below) = words.partition { it.atTheTop() }
    Box(modifier.fillMaxSize()) {
        cues.forEach { if (it.bitmap != null) PictureLine(it, picture) }
        if (below.isNotEmpty()) TextLines(below, size, background, seen) { _, height -> bottom - height }
        if (above.isNotEmpty()) TextLines(above, size, background, seen) { _, _ -> maxOf(seen.top, 0f) + 20f }
    }
}

private fun Cue.atTheTop(): Boolean = when {
    line == Cue.DIMEN_UNSET -> false
    lineType == Cue.LINE_TYPE_FRACTION -> line < 0.35f
    else -> line >= 0 && line < 4
}

@Composable
private fun TextLines(cues: List<Cue>, size: Float, background: SubtitleBackground, seen: Rect, top: (Float, Float) -> Float) {
    val text = remember(cues) { cues.map { it.text!! }.distinctBy { it.toString() }.map(::styled) }
    val box = background == SubtitleBackground.DARK_BOX
    Layout({
        Box(
            Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .background(if (box) Color.Black.copy(alpha = 0.72f) else Color.Transparent, RoundedCornerShape(12.dp))
                .padding(start = 20.dp, top = 6.dp, end = 20.dp, bottom = 8.dp),
            Alignment.Center,
        ) {
            Words(
                buildAnnotatedString { text.forEachIndexed { i, t -> if (i > 0) append('\n'); append(t) } },
                type(size, size * 1.2f, 600).let {
                    if (box) it else it.copy(shadow = Shadow(Color.Black, Offset(0f, 1f), 10f))
                },
                Modifier.widthIn(max = (seen.width - 80).coerceAtLeast(100f).dp),
                color = Color.White,
                align = TextAlign.Center,
            )
        }
    }) { measurables, constraints ->
        val placed = measurables.single().measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = (seen.center.x.dp.toPx() - placed.width / 2).roundToInt()
            placed.place(x, top(placed.width / density, placed.height / density).dp.toPx().roundToInt())
        }
    }
}

/** Keeps slanted and bold words; colours and fonts of the file are left out, for they can be hard to read in a car. */
private fun styled(text: CharSequence): AnnotatedString = buildAnnotatedString {
    val tidy = text.trimEnd()
    append(tidy.toString())
    if (text is Spanned) {
        for (span in text.getSpans(0, text.length, StyleSpan::class.java)) {
            val from = text.getSpanStart(span)
            val to = text.getSpanEnd(span).coerceAtMost(tidy.length)
            if (span.style and Typeface.ITALIC != 0 && from < to) addStyle(SpanStyle(fontStyle = FontStyle.Italic), from, to)
        }
    }
}

@Composable
private fun PictureLine(cue: Cue, picture: Rect) {
    val bitmap = cue.bitmap ?: return
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Layout({ Image(image, null, contentScale = ContentScale.FillBounds) }) { measurables, constraints ->
        val w = if (cue.size == Cue.DIMEN_UNSET) bitmap.width.toFloat() / 1920 * picture.width else cue.size * picture.width
        val h = if (cue.bitmapHeight == Cue.DIMEN_UNSET) w * bitmap.height / bitmap.width else cue.bitmapHeight * picture.height
        val placed = measurables.single().measure(
            androidx.compose.ui.unit.Constraints.fixed(w.dp.roundToPx().coerceAtLeast(1), h.dp.roundToPx().coerceAtLeast(1)),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = if (cue.position == Cue.DIMEN_UNSET) picture.center.x - w / 2 else picture.left + cue.position * picture.width - anchored(cue.positionAnchor, w)
            val y = if (cue.line == Cue.DIMEN_UNSET) picture.bottom - h else picture.top + cue.line * picture.height - anchored(cue.lineAnchor, h)
            placed.place(x.dp.roundToPx(), y.dp.roundToPx())
        }
    }
}

private fun anchored(anchor: Int, length: Float) = when (anchor) {
    Cue.ANCHOR_TYPE_MIDDLE -> length / 2
    Cue.ANCHOR_TYPE_END -> length
    else -> 0f
}
