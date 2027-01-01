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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.showtime.R
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.Page
import app.showtime.core.model.ScanState
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.AppGraph
import app.showtime.core.ui.AmountBar
import app.showtime.core.ui.BrandFooter
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.Counted
import app.showtime.core.ui.Icon
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.PageRow
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.ValueRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.icon
import app.showtime.core.ui.paint
import app.showtime.core.ui.press
import app.showtime.core.ui.surface
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import app.showtime.library.folderHelp
import app.showtime.library.nameOf
import app.showtime.library.rememberFolderPicker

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
    // One that was just ejected keeps its number while it is here, and so do the others.
    val numbered = shown.map { it.copy(mounted = true) }
    // Android shows apps nothing of the rarer kinds of film. Those are only found through a folder that is opened once.
    val folders by graph.library.folders.collectAsState()
    val scan by graph.library.scan.collectAsState()
    val canOpen = remember(volumes, folders, scan is ScanState.Reading) {
        val opened = folders ?: return@remember emptyList()
        volumes.filter { it.kind != VolumeKind.TABLET && it.id !in opened && graph.library.folderRequest(it.id) != null }.map { it.id }
    }
    fun hasRow(v: Volume) = v.id in canOpen && states[v.id] != EjectState.WORKING && states[v.id] !in out
    // Eject or a row goes, and the cards below may move up.
    LaunchedEffect(shown.map { it.id to hasRow(it) }, states) { graph.tapGuard.viewChanged() }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val sizes = if (compact) SMALL else LARGE
    val pages = inPages(shown, sizes.room, sizes.gap, turn = 80) { sizes.card + if (hasRow(it)) sizes.rowGap + ROW else 0 }
    val page = Page(index, 1, pages.size)
    val here = pages.getOrElse(page.current) { emptyList() }
    Column(verticalArrangement = Arrangement.spacedBy(sizes.gap.dp)) {
        for (volume in here) key(volume.id) {
            Drive(graph, volume, numbered, states[volume.id], ejecting, sizes, hasRow(volume))
        }
        if (page.count > 1) {
            val before = pages.take(page.current).sumOf { it.size }
            PageRow(page, { index = it.index }, counted = Counted(before + 1, before + here.size, shown.size))
        }
    }
    // The drawn cards are 180 high and fill the page. They are a little lower, to make room for the name.
    Spacer(Modifier.weight(1f))
    BrandFooter()
    Spacer(Modifier.height(if (compact) 12.dp else 20.dp))
}

private val out = listOf(EjectState.SAFE, EjectState.GONE)

/** Heights in dp. [room] is what the title and the name at the foot leave. */
private class Sizes(val room: Int, val card: Int, val gap: Int, val rowGap: Int)

private val LARGE = Sizes(room = 552, card = 164, gap = 16, rowGap = 10)
private val SMALL = Sizes(room = 488, card = 142, gap = 10, rowGap = 8)
private const val ROW = 88

/** As many on each page as fit in [room]. With more than one page, the buttons that turn them take [turn]. */
internal fun <T> inPages(all: List<T>, room: Int, gap: Int, turn: Int, height: (T) -> Int): List<List<T>> {
    if (all.sumOf { height(it) + gap } - gap <= room) return listOf(all)
    val pages = mutableListOf(mutableListOf<T>())
    for (one in all) {
        val last = pages.last()
        if (last.isNotEmpty() && (last + one).sumOf { height(it) + gap } + turn > room) pages += mutableListOf(one) else last += one
    }
    return pages
}

/** A drive, and below it the row that opens a folder on it. */
@Composable
private fun Drive(
    graph: AppGraph, volume: Volume, numbered: List<Volume>, state: EjectState?, ejecting: Ejecting, sizes: Sizes, hasRow: Boolean,
) {
    val r = LocalResources.current
    val inList = volume.copy(mounted = true)
    val name = r.nameOf(inList, numbered)
    var elsewhere by rememberSaveable { mutableStateOf(false) }
    val pick = rememberFolderPicker(graph, volume.id) { elsewhere = it == FolderAnswer.OTHER_DRIVE }
    Column(verticalArrangement = Arrangement.spacedBy(sizes.rowGap.dp)) {
        Card(graph, volume, name, state, ejecting, sizes, r.folderHelp(inList, numbered, elsewhere = true).takeIf { elsewhere && hasRow })
        if (hasRow && pick != null) ValueRow(stringResource(R.string.settings_more_films), name, pick, height = ROW.dp)
    }
}

/** @param elsewhere what to say when the folder just chosen is not on this drive. */
@Composable
private fun Card(
    graph: AppGraph, volume: Volume, name: String, state: EjectState?, ejecting: Ejecting, sizes: Sizes, elsewhere: String?,
) {
    val compact = Showtime.compact
    val c = Showtime.colors
    val gone = state in out
    val shape = RoundedCornerShape(36.dp)
    val words = wording()
    Row(
        Modifier
            .fillMaxWidth()
            .height(sizes.card.dp)
            .then(if (gone) Modifier.border(4.dp, c.s3, shape) else Modifier.background(c.s2, shape))
            .padding(horizontal = if (compact) 20.dp else 28.dp),
        Arrangement.spacedBy(if (compact) 16.dp else 24.dp),
        Alignment.CenterVertically,
    ) {
        Icon(volume.kind.icon, if (compact) 60.dp else 72.dp, color = if (gone) c.dim else c.ink)
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
            Words(name, type(34, 42, 700), maxLines = 1)
            if (elsewhere != null && state != EjectState.BUSY) {
                Words(elsewhere, if (compact) type(24, 30) else ShowtimeType.bigDetail, color = c.dim, maxLines = 3)
            } else when (state) {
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
            Eject(name, state == EjectState.WORKING) { ejecting.eject(volume) }
        }
    }
}

@Composable
private fun Eject(name: String, working: Boolean, onClick: () -> Unit) {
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
                .press(onClick, 30.dp, stringResource(R.string.settings_eject_drive, name))
                .surface(paint, 30.dp, 0.dp),
            Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            Icon(R.drawable.ic_eject, 44.dp, color = paint.ink)
            Words(stringResource(R.string.settings_eject), ShowtimeType.button, color = paint.ink, maxLines = 1)
        }
    }
}
