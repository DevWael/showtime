package app.showtime.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R

/**
 * Anything that can be the chosen one of several: a row, a tile, a folder's video. At night the chosen one is raised
 * with a red ring; by day it is black. [surface] is what the others stand on, transparent inside a [ListGroup].
 */
@Composable
fun Pickable(
    picked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    radius: Dp = 28.dp,
    ring: Dp = 5.dp,
    surface: Color = Color.Transparent,
    label: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val c = LocalColors.current
    val paint = if (picked) ButtonPaint(c.pickedSurface, c.onPicked, c.pickedRing) else ButtonPaint(surface, c.ink)
    CompositionLocalProvider(LocalInk provides paint.ink) {
        Row(
            modifier.pressToPick(picked, onClick, radius, label).surface(paint, radius, ring),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** The tick of a chosen item. */
@Composable
fun PickedTick(size: Dp, modifier: Modifier = Modifier) =
    Icon(R.drawable.ic_tick, size, modifier, LocalColors.current.pickedTick)

/** The card around a list of [PickRow]s. */
@Composable
fun ListGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier
        .background(LocalColors.current.s2, RoundedCornerShape(34.dp))
        .padding(6.dp)
        .selectableGroup(),
    verticalArrangement = Arrangement.spacedBy(4.dp),
    content = content,
)

/** One line in a list with one answer: a language, a way of sorting. */
@Composable
fun PickRow(
    text: String,
    picked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 84.dp,
) = Pickable(picked, onClick, modifier.fillMaxWidth().height(height)) {
    Words(text, ShowtimeType.row, Modifier.padding(start = 24.dp).weight(1f), maxLines = 1)
    if (picked) PickedTick(44.dp)
    Box(Modifier.width(24.dp))
}

/** A short answer among a few, side by side, such as the seats. Give each a weight in its row. */
@Composable
fun PickTile(text: String, picked: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) =
    Pickable(picked, onClick, modifier.height(92.dp), surface = LocalColors.current.s2) {
        Words(
            text,
            type(25, 31, 650),
            Modifier.padding(start = 16.dp).weight(1f),
            maxLines = 1,
            fitDownTo = 24.sp,
        )
        // The small canvas has no room for it beside the word; ring and surface say it there.
        if (picked && !LocalCompact.current) PickedTick(28.dp)
        Box(Modifier.width(16.dp))
    }

/** The card a settings row stands on. */
@Composable
private fun RowCard(
    modifier: Modifier,
    start: Dp = 22.dp,
    end: Dp = 8.dp,
    content: @Composable RowScope.() -> Unit,
) = Row(
    modifier
        .fillMaxWidth()
        .height(92.dp)
        .background(LocalColors.current.s2, RoundedCornerShape(30.dp))
        .padding(start = start, end = end),
    verticalAlignment = Alignment.CenterVertically,
    content = content,
)

/** A question with two or three short answers next to it. */
@Composable
fun <T> ChoiceRow(
    label: String,
    options: List<Pair<T, String>>,
    chosen: T,
    onChoose: (T) -> Unit,
    modifier: Modifier = Modifier,
    optionsWidth: Dp = if (LocalCompact.current) 348.dp else 456.dp,
) = RowCard(modifier) {
    Words(label, ShowtimeType.row, Modifier.weight(1f).padding(end = 12.dp), maxLines = 1, fitDownTo = 24.sp)
    LeftToRight {
        Row(Modifier.width(optionsWidth).selectableGroup(), Arrangement.spacedBy(12.dp)) {
            for ((value, text) in options) {
                val picked = value == chosen
                val paint = (if (picked) ButtonLook.LIGHT else ButtonLook.ON_CARD).paint()
                Box(
                    Modifier
                        .weight(1f)
                        .height(76.dp)
                        .pressToPick(picked, { onChoose(value) }, 24.dp)
                        .surface(paint, 24.dp, 0.dp)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Words(text, ShowtimeType.smallButton, color = paint.ink, maxLines = 1, fitDownTo = 24.sp)
                }
            }
        }
    }
}

/** The whole row is the switch. */
@Composable
fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalColors.current
    Row(
        modifier
            .fillMaxWidth()
            .height(88.dp)
            .pressToSwitch(on, onChange, 28.dp)
            .background(c.s2, RoundedCornerShape(28.dp))
            .padding(horizontal = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(label, ShowtimeType.row, Modifier.weight(1f), maxLines = 1, fitDownTo = 24.sp)
        // On is always to the right.
        LeftToRight {
            val at by animateFloatAsState(if (on) 1f else 0f, Motion.page.spec())
            val track = if (on) Modifier.background(c.red, CircleShape) else {
                Modifier.background(c.s3, CircleShape).border(3.dp, c.track, CircleShape)
            }
            Box(Modifier.size(84.dp, 48.dp).then(track), contentAlignment = Alignment.CenterStart) {
                Box(
                    Modifier
                        .offset { IntOffset((5.dp + 36.dp * at).roundToPx(), 0) }
                        .size(38.dp)
                        .background(if (on) c.onRed else c.ink, CircleShape),
                )
            }
        }
    }
}

/**
 * Less, the value, more. Null for [onLess] or [onMore] means it is at its end.
 * With [lessWord] and [moreWord] the buttons carry words, "Sooner" and "Later", and no signs.
 * The value has [valueWidth], and between words up to [LONGEST_TIMING] when it needs that. A row as narrow as the panel
 * of the small canvas moves together, and there [valueWidth] does not count: it is 128, enough for "Very large", or
 * [LONGEST_TIMING] between words.
 */
@Composable
fun StepperRow(
    label: String,
    value: String,
    onLess: (() -> Unit)?,
    onMore: (() -> Unit)?,
    lessLabel: String,
    moreLabel: String,
    modifier: Modifier = Modifier,
    lessWord: String? = null,
    moreWord: String? = null,
    valueWidth: Dp = 150.dp,
) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val narrow = maxWidth < 480.dp
    val gap = if (narrow) 4.dp else 6.dp
    val room = when {
        narrow -> Modifier.width(if (lessWord == null) 128.dp else LONGEST_TIMING)
        lessWord == null -> Modifier.width(valueWidth)
        else -> Modifier.widthIn(valueWidth, maxOf(valueWidth, LONGEST_TIMING))
    }
    RowCard(Modifier, start = if (narrow) 14.dp else 22.dp, end = if (narrow) 6.dp else 8.dp) {
        Words(label, ShowtimeType.row, Modifier.weight(1f).padding(end = gap), maxLines = 1, fitDownTo = 24.sp)
        // Less stays left of more, whichever side the driver sits.
        LeftToRight {
            Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                StepButton(R.drawable.ic_minus, lessWord, lessLabel, onLess, narrow)
                Words(
                    value,
                    if (lessWord == null) type(30, 38, 700, tabular = true) else type(26, 32, 700, tabular = true),
                    room.semantics { liveRegion = LiveRegionMode.Polite },
                    maxLines = 1,
                    align = TextAlign.Center,
                    fitDownTo = 24.sp,
                )
                StepButton(R.drawable.ic_plus, moreWord, moreLabel, onMore, narrow)
            }
        }
    }
}

/** Room for "10.5 s sooner" at 24sp. */
private val LONGEST_TIMING = 158.dp

@Composable
private fun StepButton(@DrawableRes icon: Int, word: String?, label: String, onClick: (() -> Unit)?, narrow: Boolean) {
    if (word == null) {
        IconButton(
            icon, label, onClick ?: {}, width = 76.dp, height = 76.dp, look = ButtonLook.ON_CARD, enabled = onClick != null,
        )
        return
    }
    val c = LocalColors.current
    val paint = if (onClick != null) ButtonPaint(c.s3, c.ink) else ButtonPaint(Color.Transparent, c.off, c.s3)
    Box(
        Modifier
            .height(76.dp)
            .widthIn(min = 76.dp)
            .press(onClick ?: {}, 30.dp, label, enabled = onClick != null)
            .surface(paint, 30.dp, 3.dp)
            .padding(horizontal = if (narrow) 5.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Words(word, if (narrow) type(24, 30, 650) else type(26, 32, 650), color = paint.ink, maxLines = 1)
    }
}

/** A row that opens another page or turns through a few answers. The value stands before the icon. */
@Composable
fun ValueRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int = R.drawable.ic_chevron,
    height: Dp = 88.dp,
) {
    val c = LocalColors.current
    val chevron = icon == R.drawable.ic_chevron
    Row(
        modifier
            .fillMaxWidth()
            .height(height)
            .press(onClick, 28.dp)
            .background(c.s2, RoundedCornerShape(28.dp))
            .padding(start = 22.dp, end = if (chevron) 14.dp else 24.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Words(label, ShowtimeType.row, Modifier.weight(1f), maxLines = 1, fitDownTo = 24.sp)
        Words(value, ShowtimeType.rowValue, color = c.dim, maxLines = 1)
        Icon(icon, if (chevron) 44.dp else 40.dp)
    }
}

/**
 * A bar with a number behind it that is not inside a picture: a drive's space, the search for videos.
 * [words] tells a screen reader, for instance "38 of 64 GB used".
 */
@Composable
fun AmountBar(fraction: Float, words: String, modifier: Modifier = Modifier, height: Dp = 16.dp) {
    val c = LocalColors.current
    val shape = RoundedCornerShape(height / 2)
    LeftToRight {
        Box(
            modifier
                .height(height)
                .semantics { contentDescription = words }
                .background(if (c.isDay) c.s1 else c.bg, shape)
                .border(2.dp, c.track, shape),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(c.red, shape))
        }
    }
}
