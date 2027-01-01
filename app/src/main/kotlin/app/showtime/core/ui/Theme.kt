package app.showtime.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil

val LocalColors = staticCompositionLocalOf { NightColors }

/** The colour of words and icons here. Buttons and picked rows set it for what is inside them. */
val LocalInk = compositionLocalOf { NightColors.ink }

/** True when the driver sits on the right and the layout is mirrored. */
val LocalRightHand = staticCompositionLocalOf { false }

object Showtime {
    val colors: ShowtimeColors @Composable @ReadOnlyComposable get() = LocalColors.current
    val board: BillboardColors @Composable @ReadOnlyComposable
        get() = if (LocalColors.current.isDay) DayBillboard else NightBillboard

    /** The 1024 by 600 canvas. */
    val compact: Boolean @Composable @ReadOnlyComposable get() = LocalCompact.current
    val rightHand: Boolean @Composable @ReadOnlyComposable get() = LocalRightHand.current
}

/** [rightHand] mirrors rows, paddings and corners by turning the layout direction round. */
@Composable
fun ShowtimeTheme(
    day: Boolean = false,
    rightHand: Boolean = false,
    reducedMotion: Boolean = LocalReducedMotion.current,
    content: @Composable () -> Unit,
) {
    val colors = if (day) DayColors else NightColors
    CompositionLocalProvider(
        LocalColors provides colors,
        LocalInk provides colors.ink,
        LocalRightHand provides rightHand,
        LocalReducedMotion provides reducedMotion,
        LocalLayoutDirection provides if (rightHand) LayoutDirection.Rtl else LayoutDirection.Ltr,
        content = content,
    )
}

/**
 * For what keeps its order on either side: film cards and their row, seek bars, the group of skip buttons, tabs,
 * and the inside of a button. See HomeRight and PlayerRight.
 */
@Composable
fun LeftToRight(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/**
 * Plain text. One line starts at the driver's side of its box. Several lines are flush left on either side, as in
 * HomeRight; put them in a [TextBlock]. [fitDownTo] lets one line shrink to that size before it is cut
 * with dots.
 */
@Composable
fun Words(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalInk.current,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Unspecified,
    fitDownTo: TextUnit? = null,
) = Words(AnnotatedString(text), style, modifier, color, maxLines, align, fitDownTo)

@Composable
fun Words(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalInk.current,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Unspecified,
    fitDownTo: TextUnit? = null,
) {
    val side = when {
        align != TextAlign.Unspecified -> align
        maxLines == 1 && LocalLayoutDirection.current == LayoutDirection.Rtl -> TextAlign.Right
        else -> TextAlign.Left
    }
    BasicText(
        text = text,
        modifier = modifier,
        style = style.merge(TextStyle(color = color, textAlign = side)),
        overflow = TextOverflow.Ellipsis,
        softWrap = maxLines != 1,
        maxLines = maxLines,
        autoSize = fitDownTo?.let { TextAutoSize.StepBased(it, style.fontSize, 1.sp) },
    )
}

/** For a name of more than one line next to its picture, which stands at the driver's side: flush with the picture. */
val driverSide: TextAlign
    @Composable get() = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left

/**
 * A heading, a few lines and buttons that belong together. The words are flush left, and the block as a whole stands
 * at the driver's side, no wider than its widest line. Put the buttons in a [ButtonRow].
 */
@Composable
fun TextBlock(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val turned = LocalLayoutDirection.current
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        LeftToRight {
            CompositionLocalProvider(LocalOuterDirection provides turned) { Column(content = content) }
        }
    }
}

/** Buttons of a [TextBlock]. The first one is nearest the driver. */
@Composable
fun ColumnScope.ButtonRow(content: @Composable RowScope.() -> Unit) {
    val turned = LocalOuterDirection.current
    val side = if (turned == LayoutDirection.Rtl) Alignment.End else Alignment.Start
    Box(Modifier.align(side)) {
        CompositionLocalProvider(LocalLayoutDirection provides turned) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), content = content)
        }
    }
}

private val LocalOuterDirection = compositionLocalOf { LayoutDirection.Ltr }

/** Several lines, as wide as the longest of them and not as the room they were given. For inside a [TextBlock]. */
@Composable
fun SnugWords(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = LocalInk.current) {
    val lines = remember { arrayOfNulls<TextLayoutResult>(1) }
    BasicText(
        text,
        modifier.layout { measurable, constraints ->
            val placed = measurable.measure(constraints)
            val longest = lines[0]?.let { r -> (0 until r.lineCount).maxOfOrNull { r.getLineRight(it) } } ?: 0f
            val width = ceil(longest).toInt().coerceIn(constraints.minWidth, placed.width.coerceAtLeast(constraints.minWidth))
            layout(width, placed.height) { placed.place(0, 0) }
        },
        style.merge(TextStyle(color = color, textAlign = TextAlign.Left)),
        onTextLayout = { lines[0] = it },
    )
}
