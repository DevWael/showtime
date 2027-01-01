package app.showtime.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.showtime.R
import app.showtime.core.model.Page
import app.showtime.core.model.Volume
import app.showtime.core.nav.AppGraph
import app.showtime.core.ui.AmountBar
import app.showtime.core.ui.BrandFooter
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.Icon
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.PageRow
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.Words
import app.showtime.core.ui.icon
import app.showtime.core.ui.paint
import app.showtime.core.ui.press
import app.showtime.core.ui.surface
import app.showtime.core.ui.title
import app.showtime.core.ui.type
import app.showtime.core.ui.wording

/** Storage and Ejected in the design. Drives that are out are left out, except one that was just ejected here. */
@Composable
internal fun StoragePage(graph: AppGraph) = Column(Modifier.fillMaxHeight()) {
    val compact = Showtime.compact
    val ejecting = graph.modules.settings.ejecting
    val states by ejecting.states.collectAsState()
    val volumes by graph.library.volumes.collectAsState()
    DisposableEffect(ejecting) { onDispose { ejecting.forget() } }
    LifecycleStartEffect(ejecting) {
        ejecting.cameBack()
        onStopOrDispose {}
    }

    PageTitle(stringResource(R.string.settings_where))
    Spacer(Modifier.height(if (compact) 0.dp else 8.dp))
    val shown = volumes.filter { it.mounted || states[it.id] in out }
    // Eject goes, and the cards below may move up.
    LaunchedEffect(shown.map { it.id }, states) { graph.tapGuard.viewChanged() }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val page = Page(index, if (shown.size > 3) 2 else 3, shown.size)
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp)) {
        for (volume in page.of(shown)) {
            Drive(graph, volume, states[volume.id], ejecting)
        }
        if (page.count > 1) PageRow(page, { index = it.index })
    }
    // The drawn cards are 180 high and fill the page. They are a little lower, to make room for the name.
    Spacer(Modifier.weight(1f))
    BrandFooter()
    Spacer(Modifier.height(if (compact) 12.dp else 20.dp))
}

private val out = listOf(EjectState.SAFE, EjectState.GONE)

@Composable
private fun Drive(graph: AppGraph, volume: Volume, state: EjectState?, ejecting: Ejecting) {
    val compact = Showtime.compact
    val c = Showtime.colors
    val gone = state in out
    val shape = RoundedCornerShape(36.dp)
    val words = wording()
    Row(
        Modifier
            .fillMaxWidth()
            .height(if (compact) 142.dp else 164.dp)
            .then(if (gone) Modifier.border(4.dp, c.s3, shape) else Modifier.background(c.s2, shape))
            .padding(horizontal = if (compact) 20.dp else 28.dp),
        Arrangement.spacedBy(if (compact) 16.dp else 24.dp),
        Alignment.CenterVertically,
    ) {
        Icon(volume.kind.icon, if (compact) 60.dp else 72.dp, color = if (gone) c.dim else c.ink)
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
            Words(stringResource(volume.kind.title), type(34, 42, 700), maxLines = 1)
            when (state) {
                EjectState.SAFE, EjectState.GONE -> {
                    Words(stringResource(if (state == EjectState.SAFE) R.string.settings_safe else R.string.settings_gone), type(30, 38), color = c.dim, maxLines = 1)
                    val waiting by graph.queue.entries.collectAsState()
                    val count = waiting.count { it.video.volumeId == volume.id }
                    if (count > 0) {
                        Words(pluralStringResource(R.plurals.settings_still_waiting, count, count), type(if (compact) 26 else 30, 38), color = c.dim, maxLines = 1)
                    }
                }
                EjectState.BUSY -> Words(stringResource(R.string.settings_busy), ShowtimeType.bigDetail, color = c.dim, maxLines = 2)
                else -> {
                    val space = words.space(volume.videoCount, volume.usedBytes, volume.totalBytes)
                    Words(space, type(if (compact) 24 else 28, 36, tabular = true), color = c.dim, maxLines = 1)
                    if (volume.totalBytes > 0) {
                        Spacer(Modifier.height(if (compact) 8.dp else 14.dp))
                        AmountBar(volume.usedBytes.toFloat() / volume.totalBytes, space, Modifier.widthIn(max = 428.dp).fillMaxWidth())
                    }
                }
            }
        }
        if (state == EjectState.SAFE) {
            Icon(R.drawable.ic_tick_circle, 72.dp, Modifier.padding(end = if (compact) 0.dp else 20.dp))
        } else if (ejecting.offered(volume)) {
            Eject(volume, state == EjectState.WORKING) { ejecting.eject(volume) }
        }
    }
}

@Composable
private fun Eject(volume: Volume, working: Boolean, onClick: () -> Unit) {
    if (working) {
        // Takes a moment when a film was playing. No button: a second tap would do nothing.
        Box(Modifier.width(176.dp), Alignment.Center) {
            Words(stringResource(R.string.settings_ejecting), ShowtimeType.bigDetail, color = Showtime.colors.dim, maxLines = 1)
        }
        return
    }
    val paint = ButtonLook.ON_CARD.paint()
    LeftToRight {
        Row(
            Modifier
                .size(if (Showtime.compact) 160.dp else 176.dp, 96.dp)
                .press(onClick, 30.dp, stringResource(R.string.settings_eject_drive, stringResource(volume.kind.title)))
                .surface(paint, 30.dp, 0.dp),
            Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            Icon(R.drawable.ic_eject, 44.dp, color = paint.ink)
            Words(stringResource(R.string.settings_eject), ShowtimeType.button, color = paint.ink, maxLines = 1)
        }
    }
}
