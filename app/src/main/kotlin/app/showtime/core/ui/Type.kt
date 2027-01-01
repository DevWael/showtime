package app.showtime.core.ui

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.showtime.R
import java.util.concurrent.ConcurrentHashMap

private val families = ConcurrentHashMap<Pair<Int, Int>, FontFamily>()

/** Archivo at one width and weight. Each pair is its own family, so Android never fakes a weight. */
@OptIn(ExperimentalTextApi::class)
private fun archivo(width: Int, weight: Int) = families.getOrPut(width to weight) {
    FontFamily(
        Font(
            R.font.archivo,
            FontWeight(weight),
            variationSettings = FontVariation.Settings(
                FontVariation.width(width.toFloat()),
                FontVariation.weight(weight),
            ),
        ),
    )
}

/**
 * Text as the design gives it: size and line height in the design's px, which are sp here.
 * [tabular] keeps digits the same width, for times and counts that change.
 */
fun type(
    size: Number,
    line: Number = size.toFloat() * 1.25f,
    weight: Int = 500,
    width: Int = 100,
    tabular: Boolean = false,
    spacing: TextUnit = TextUnit.Unspecified,
) = TextStyle(
    fontFamily = archivo(width, weight),
    fontWeight = FontWeight(weight),
    fontSize = size.toFloat().sp,
    lineHeight = line.toFloat().sp,
    letterSpacing = spacing,
    fontFeatureSettings = if (tabular) "tnum" else null,
    // Words read left to right also when the layout is mirrored, unless they are written the other way.
    textDirection = TextDirection.ContentOrLtr,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        LineHeightStyle.Alignment.Center,
        LineHeightStyle.Trim.None,
        LineHeightStyle.Mode.Tight,
    ),
    // Letters stand where the font puts them, not on whole pixels: widths match the design on any screen, and words
    // do not shiver when a button shrinks.
    textMotion = TextMotion.Animated,
)

/** Wide and heavy, for names of pages and films. */
fun heading(size: Number, line: Number = size.toFloat() * 1.08f, weight: Int = 750, tabular: Boolean = false) =
    type(size, line, weight, width = 125, tabular = tabular)

/** The sizes the pictures use again and again. Anything else: [type] or [heading] with the numbers from the HTML. */
object ShowtimeType {
    val pageTitle = heading(44)
    val settingsTitle = heading(40, 84)
    val panelTitle = heading(36, 44)
    val section = heading(32, 40, 700)
    val settingsSection = type(32, 40, 600)
    val panelSection = type(28, 34, 600)
    val button = type(30, 38, 700)
    val smallButton = type(28, 35, 650)
    val row = type(30, 36, 650)
    val rowValue = type(30, 36, 500)
    val cardTitle = type(28, 36, 650)
    val bigCardTitle = type(32, 38, 650)
    val detail = type(26, 30, 500, tabular = true)
    val bigDetail = type(28, 34, 500, tabular = true)
    val count = type(26, 32, 650, tabular = true)
    val level = heading(34, 42, 700, tabular = true)
    val boardTitle = heading(60)
    val boardText = type(34, 44)
}
