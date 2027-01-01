package app.showtime.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.model.Page

/**
 * Up, "1 to 6 / of 21" on two lines, down. Give it the height of the list beside it. With one page only, leave it out.
 */
@Composable
fun PageColumn(
    page: Page,
    onTurn: (Page) -> Unit,
    modifier: Modifier = Modifier,
    buttonHeight: Dp = 177.dp,
    counted: Counted = Counted(page.first, page.last, page.total),
) {
    val all = stringResource(R.string.page_count, counted.first, counted.last, counted.total)
    Column(modifier.width(80.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
        Turn(true, page.hasPrevious, 80.dp, buttonHeight) { onTurn(page.previous()) }
        Words(
            stringResource(R.string.page_first_line, counted.first, counted.last) + "\n" +
                stringResource(R.string.page_second_line, counted.total),
            ShowtimeType.count,
            Modifier.semantics {
                contentDescription = all
                liveRegion = LiveRegionMode.Polite
            },
            align = TextAlign.Center,
        )
        Turn(false, page.hasNext, 80.dp, buttonHeight) { onTurn(page.next()) }
    }
}

/** What "1 to 3 of 7" says, where not every place on a page is a film. */
data class Counted(val first: Int, val last: Int, val total: Int)

/** The same under a list in a panel: up, "2 to 6 of 7", down. */
@Composable
fun PageRow(
    page: Page,
    onTurn: (Page) -> Unit,
    modifier: Modifier = Modifier,
    counted: Counted = Counted(page.first, page.last, page.total),
) =
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Turn(true, page.hasPrevious, 128.dp, 80.dp) { onTurn(page.previous()) }
        Words(
            stringResource(R.string.page_count, counted.first, counted.last, counted.total),
            type(28, 35, 650, tabular = true),
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            maxLines = 1,
            align = TextAlign.Center,
        )
        Turn(false, page.hasNext, 128.dp, 80.dp) { onTurn(page.next()) }
    }

@Composable
private fun Turn(up: Boolean, enabled: Boolean, width: Dp, height: Dp, onClick: () -> Unit) = IconButton(
    if (up) R.drawable.ic_page_up else R.drawable.ic_page_down,
    stringResource(if (up) R.string.page_up else R.string.page_down),
    onClick,
    width = width,
    height = height,
    radius = 28.dp,
    iconSize = if (width > 100.dp) 52.dp else 56.dp,
    enabled = enabled,
)
