package app.showtime.player.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.Words
import app.showtime.core.ui.type

/** The room under a panel's heading: 720 − 48 − 84 − 16, or 600 − 32 − 84 − 10. */
val panelRoom @Composable get() = if (Showtime.compact) 474 else 572

/** Up, "2 to 6 of 7", down, at the foot of a panel. Null means there is no more that way. */
@Composable
fun TurnRow(words: String, onUp: (() -> Unit)?, onDown: (() -> Unit)?, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Turn(R.drawable.ic_page_up, stringResource(R.string.player_earlier), onUp)
        Words(
            words,
            type(28, 35, 650, tabular = true),
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            maxLines = 1,
            align = TextAlign.Center,
        )
        Turn(R.drawable.ic_page_down, stringResource(R.string.player_later), onDown)
    }

@Composable
private fun Turn(icon: Int, label: String, onClick: (() -> Unit)?) = IconButton(
    icon, label, onClick ?: {}, width = 128.dp, height = 80.dp, radius = 28.dp, iconSize = 52.dp, enabled = onClick != null,
)

/** A quiet heading inside a panel. */
@Composable
fun Section(words: String, modifier: Modifier = Modifier) =
    Words(words, ShowtimeType.panelSection, modifier, color = Showtime.colors.dim, maxLines = 1)
