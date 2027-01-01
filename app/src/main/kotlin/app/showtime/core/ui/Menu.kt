package app.showtime.core.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.nav.MenuItem

@get:StringRes
val MenuItem.title: Int
    get() = when (this) {
        MenuItem.HOME -> R.string.menu_home
        MenuItem.LIBRARY -> R.string.menu_library
        MenuItem.UP_NEXT -> R.string.menu_up_next
        MenuItem.SEARCH -> R.string.menu_search
        MenuItem.SETTINGS -> R.string.menu_settings
    }

@get:DrawableRes
val MenuItem.icon: Int
    get() = when (this) {
        MenuItem.HOME -> R.drawable.ic_home
        MenuItem.LIBRARY -> R.drawable.ic_library
        MenuItem.UP_NEXT -> R.drawable.ic_up_next
        MenuItem.SEARCH -> R.drawable.ic_search
        MenuItem.SETTINGS -> R.drawable.ic_settings
    }

/**
 * The main menu down the driver's side.
 *
 * @param waiting films in Up next. 0 shows no badge.
 * @param waitingOut true when none of them can play because their drive is out: the badge turns grey.
 */
@Composable
fun MainMenu(
    here: MenuItem?,
    waiting: Int,
    waitingOut: Boolean,
    onGo: (MenuItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val compact = LocalCompact.current
    Column(
        modifier
            .width(if (compact) 116.dp else 128.dp)
            .fillMaxHeight()
            .padding(vertical = if (compact) 16.dp else 24.dp)
            .selectableGroup(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (item in MenuItem.entries) {
            Item(item, item == here, if (item == MenuItem.UP_NEXT) waiting else 0, waitingOut, compact) { onGo(item) }
        }
    }
}

@Composable
private fun Item(
    item: MenuItem,
    here: Boolean,
    waiting: Int,
    waitingOut: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) = LeftToRight {
    val c = LocalColors.current
    val name = stringResource(item.title)
    val label = if (waiting > 0) "$name, ${pluralStringResource(R.plurals.films, waiting, waiting)}" else name
    Column(
        Modifier
            .size(if (compact) 104.dp else 116.dp, if (compact) 108.dp else 130.dp)
            .pressToPick(here, onClick, radius = 30.dp, role = Role.Tab),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(96.dp, if (compact) 56.dp else 62.dp)
                .background(if (here) c.red else Color.Transparent, RoundedCornerShape(31.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(item.icon, 46.dp, color = if (here) c.onRed else c.ink)
            if (waiting > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(y = (-6).dp)
                        .height(36.dp)
                        .widthIn(min = 36.dp)
                        .background(if (waitingOut) c.badgeOut else c.ink, RoundedCornerShape(18.dp))
                        .padding(horizontal = 4.dp)
                        .silent(),
                    contentAlignment = Alignment.Center,
                ) {
                    Words(
                        if (waiting > 99) "99+" else waiting.toString(),
                        type(24, 36, 750),
                        color = if (waitingOut) c.onBadgeOut else c.bg,
                        maxLines = 1,
                    )
                }
            }
        }
        Words(
            name,
            type(26, 32, if (here) 700 else 600),
            Modifier.semantics { contentDescription = label },
            maxLines = 1,
        )
    }
}
