package app.showtime.core.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import app.showtime.R
import app.showtime.core.model.VolumeKind

/**
 * One of the `R.drawable.ic_…` icons, made from the design by tools/extract_icons.py. Never mirrored: back points
 * left and next points right on both sides. It says nothing to a screen reader; the button around it does.
 */
@Composable
fun Icon(@DrawableRes icon: Int, size: Dp, modifier: Modifier = Modifier, color: Color = LocalInk.current) =
    Image(painterResource(icon), contentDescription = null, modifier.size(size), colorFilter = ColorFilter.tint(color))

@get:DrawableRes
val VolumeKind.icon: Int
    get() = when (this) {
        VolumeKind.USB -> R.drawable.ic_usb
        VolumeKind.SD -> R.drawable.ic_sd_card
        VolumeKind.TABLET -> R.drawable.ic_tablet
    }
