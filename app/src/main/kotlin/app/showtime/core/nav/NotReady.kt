package app.showtime.core.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.Words

/** Stands in for a page until its package lands. Delete this file with the last call to it. */
@Composable
fun NotReady(title: String) = Column(
    Modifier.fillMaxSize().padding(start = 24.dp, top = 28.dp, end = 32.dp),
    Arrangement.spacedBy(8.dp),
) {
    Words(title, ShowtimeType.pageTitle)
    Words(stringResource(R.string.not_ready), ShowtimeType.boardText, color = Showtime.colors.dim)
}

/** The same for a full screen, with a way back. */
@Composable
fun NotReadyScreen(title: String) {
    val navigator = LocalAppGraph.current.navigator
    Box(Modifier.fillMaxSize().background(Showtime.colors.bg)) {
        NotReady(title)
        IconButton(
            R.drawable.ic_back,
            stringResource(R.string.back),
            navigator::back,
            Modifier.align(Alignment.BottomStart).padding(24.dp),
        )
    }
}
