package app.showtime.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.showtime.R

/** How wide a player panel is: 560, or 480 on the small canvas. */
val panelWidth @Composable get() = if (LocalCompact.current) 480.dp else 560.dp

/**
 * A panel at the far side of the player. It slides in against the edge, so only its inner corners are round.
 * Either a Close button at the end, or [onBack] for a page inside a panel such as Audio track.
 */
@Composable
fun PanelFrame(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val side = if (LocalCompact.current) 20.dp else 28.dp
    Column(
        modifier
            .width(panelWidth)
            .fillMaxHeight()
            .background(LocalColors.current.s1, RoundedCornerShape(topStart = 36.dp, bottomStart = 36.dp))
            .semantics { paneTitle = title }
            .padding(horizontal = side, vertical = if (LocalCompact.current) 16.dp else 24.dp),
    ) {
        PanelHeader(title, onClose, onBack)
        Spacer(Modifier.height(if (LocalCompact.current) 10.dp else 16.dp))
        content()
    }
}

@Composable
private fun PanelHeader(title: String, onClose: () -> Unit, onBack: (() -> Unit)?) =
    Row(Modifier.fillMaxWidth().height(84.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(R.drawable.ic_back, stringResource(R.string.back), onBack, width = 84.dp, height = 84.dp)
        }
        Words(title, ShowtimeType.panelTitle, Modifier.weight(1f).semantics { heading() }, maxLines = 1)
        if (onBack == null) {
            IconButton(R.drawable.ic_close, stringResource(R.string.close), onClose, width = 84.dp, height = 84.dp)
        }
    }

/** The top of a page: Back, its name, a second line, and up to one button at the far end. */
@Composable
fun PageHeader(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onBack: (() -> Unit)? = null,
    backLabel: String = stringResource(R.string.back),
    titleStyle: TextStyle = ShowtimeType.pageTitle,
    end: @Composable RowScope.() -> Unit = {},
) = Row(modifier.fillMaxWidth().height(96.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
    if (onBack != null) IconButton(R.drawable.ic_back, backLabel, onBack)
    Column(Modifier.weight(1f)) {
        Words(title, titleStyle, Modifier.semantics { heading() }, maxLines = 1)
        if (detail != null) Words(detail, ShowtimeType.bigDetail, color = LocalColors.current.dim, maxLines = 1)
    }
    end()
}

/** The dark sign around the big picture at Home. Its picture is 12 in from the edge, with corners of 6. [seen] is how much of the sign is there. */
@Composable
fun SignFrame(modifier: Modifier = Modifier, seen: () -> Float = { 1f }, content: @Composable () -> Unit) {
    val dark = LocalColors.current.frame
    Box(
        modifier.drawBehind { drawRoundRect(dark, cornerRadius = CornerRadius(16.dp.toPx()), alpha = seen()) }.padding(12.dp),
        propagateMinConstraints = true,
    ) { content() }
}
