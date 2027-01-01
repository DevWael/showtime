package app.showtime.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.showtime.R

enum class ButtonLook {
    /** Red. One on a screen. */
    PRIMARY,

    /** On the page. */
    SECONDARY,

    /** On a card or row. */
    ON_CARD,

    /** On a billboard. */
    ON_BOARD,

    /** On a film picture, which is dark by day too. */
    ON_PICTURE,

    /** Warm white at night, black by day: the safe answer, or the tab that is open. */
    LIGHT,

    /** Only an outline. */
    OUTLINED,
}

internal data class ButtonPaint(val surface: Color, val ink: Color, val ring: Color = Color.Transparent)

@Composable
@ReadOnlyComposable
internal fun ButtonLook.paint(): ButtonPaint {
    val c = LocalColors.current
    return when (this) {
        ButtonLook.PRIMARY -> ButtonPaint(c.red, c.onRed)
        ButtonLook.SECONDARY -> ButtonPaint(c.s2, c.ink)
        ButtonLook.ON_CARD -> ButtonPaint(c.s3, c.ink)
        ButtonLook.ON_BOARD -> ButtonPaint(c.onBoard, c.ink)
        ButtonLook.ON_PICTURE -> ButtonPaint(c.pictureButton, Color.White)
        ButtonLook.LIGHT -> ButtonPaint(c.ink, c.bg)
        ButtonLook.OUTLINED -> ButtonPaint(Color.Transparent, c.ink, c.s3)
    }
}

/** A surface with an optional ring drawn inside its edge, and the colour for what is on it. */
internal fun Modifier.surface(paint: ButtonPaint, radius: Dp, ringWidth: Dp): Modifier {
    val shape = RoundedCornerShape(radius)
    val filled = if (paint.surface == Color.Transparent) this else background(paint.surface, shape)
    return if (paint.ring == Color.Transparent) filled else filled.border(ringWidth, paint.ring, shape)
}

/**
 * The large button with words. Without a width it is as wide as its words. Give it a width with [modifier] when the
 * picture has one.
 */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    look: ButtonLook = ButtonLook.PRIMARY,
    height: Dp = if (LocalCompact.current) 84.dp else 96.dp,
    iconColor: Color? = null,
    label: String? = null,
    textStyle: TextStyle = ShowtimeType.button,
    iconSize: Dp = 40.dp,
) {
    val radius = if (look == ButtonLook.PRIMARY) 34.dp else 30.dp
    val paint = look.paint()
    // The play mark has a lot of air of its own.
    val play = icon == R.drawable.ic_play
    CompositionLocalProvider(LocalInk provides paint.ink) {
        LeftToRight {
            Row(
                modifier
                    .height(height)
                    .press(onClick, radius, label)
                    .surface(paint, radius, 4.dp)
                    .padding(start = if (play) 20.dp else 30.dp, end = 24.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) {
                    Icon(icon, if (play) 58.dp else iconSize, color = iconColor ?: paint.ink)
                    Spacer(Modifier.width(if (play) 8.dp else 14.dp))
                }
                Words(text, textStyle, maxLines = 1)
                // The last of the room at the end. It gives way before a word is cut.
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

/** 76 high: Delete and Details on a film's page. */
@Composable
fun SmallButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    look: ButtonLook = ButtonLook.SECONDARY,
    iconSize: Dp = 40.dp,
    gap: Dp = 14.dp,
    label: String? = null,
) {
    val paint = look.paint()
    CompositionLocalProvider(LocalInk provides paint.ink) {
        LeftToRight {
            Row(
                modifier
                    .height(76.dp)
                    .press(onClick, 26.dp, label)
                    .surface(paint, 26.dp, 3.dp)
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) Icon(icon, iconSize)
                Words(text, ShowtimeType.smallButton, maxLines = 1)
            }
        }
    }
}

/**
 * A button with only an icon. [label] is what a screen reader says: "Back", "Take Spring off the list".
 * Not [enabled] means it is at its end, like "up" on the first row: an outline that takes no taps.
 */
@Composable
fun IconButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 96.dp,
    height: Dp = 96.dp,
    radius: Dp = 30.dp,
    iconSize: Dp = 48.dp,
    look: ButtonLook = ButtonLook.SECONDARY,
    enabled: Boolean = true,
) {
    val paint = look.paint().let {
        if (enabled) it else ButtonPaint(Color.Transparent, LocalColors.current.off, ring = it.surface)
    }
    Box(
        modifier
            .size(width, height)
            .press(onClick, radius, label, enabled = enabled)
            .surface(paint, radius, 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, iconSize, color = paint.ink)
    }
}
