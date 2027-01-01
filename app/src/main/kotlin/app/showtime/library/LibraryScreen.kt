package app.showtime.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.Page
import app.showtime.core.model.ScanState
import app.showtime.core.model.SortOrder
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.Volume
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.FilmCard
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.Icon
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.PageColumn
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.Words
import app.showtime.core.ui.blockTouch
import app.showtime.core.ui.icon
import app.showtime.core.ui.press
import app.showtime.core.ui.pressToPick
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import kotlinx.coroutines.launch

@Composable
internal fun LibraryScreen(graph: AppGraph, module: LibraryModule, d: Destination.Library) {
    val volumes = rememberVolumes(graph)
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var picked by rememberSaveable { mutableStateOf(d.volumeId) }
    // Opened without a tap on its tab, the page stays with its drive all the same, also when that goes out.
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    val chosen = picked ?: shown ?: settings.libraryVolumeId
    val tabs = tabs(volumes, chosen)
    val volume = openingVolume(tabs, chosen) ?: return
    // Not with an empty one: when films turn up on another drive, those are what to show.
    LaunchedEffect(volume.id, volume.videoCount > 0) { if (volume.videoCount > 0) shown = volume.id }
    LaunchedEffect(picked) {
        val id = picked
        if (id != null && id != settings.libraryVolumeId) graph.settings.update { it.copy(libraryVolumeId = id) }
    }
    val films = rememberFilms(graph, volume.id)
    Interruptions(graph, module, hasFilms = volumes.any { it.videoCount > 0 })

    val compact = Showtime.compact
    val pad = if (compact) Modifier.padding(start = 16.dp, top = 20.dp, end = 24.dp) else {
        Modifier.padding(start = 24.dp, top = 28.dp, end = 32.dp)
    }
    Column(Modifier.fillMaxSize().under(module.sortOpen).then(pad)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { LeftToRight { Tabs(tabs, volumes, volume) { picked = it.id } } }
            Spacer(Modifier.width(12.dp))
            SortButton(settings.sort) { module.openSort() }
        }
        Spacer(Modifier.height(if (compact) 16.dp else 28.dp))
        if (films != null) Shelf(graph, volume, volumes, films, settings.sort) { scope.launch { graph.library.rescan() } }
    }
}

/** While the sort panel lies over it, the page takes no finger and no dial, and is not read out. */
@Composable
private fun Modifier.under(panel: Boolean): Modifier {
    val deaf = blockTouch(panel)
    return if (panel) deaf.clearAndSetSemantics {}.focusProperties { canFocus = false } else deaf
}

/** How much a tab shows. With little room the counts go first, then the pictures. A name is never cut for either. */
private enum class TabLook(val icon: Boolean, val count: Boolean) { ALL(true, true), NO_COUNT(true, false), NAME(false, false) }

@Composable
private fun Tabs(tabs: List<Volume>, volumes: List<Volume>, open: Volume, onPick: (Volume) -> Unit) = BoxWithConstraints {
    val compact = Showtime.compact
    val c = Showtime.colors
    val r = resources()
    val names = tabs.map { r.nameOf(it, volumes) }
    val numbers = type(26, 32, tabular = true)
    // Four drives are rare. Then the names alone have to do.
    val crowded = tabs.size > 3
    val between = if (crowded) 8.dp else 12.dp
    val inside = if (compact || crowded) 16.dp else 24.dp
    val gap = if (compact) 8.dp else 14.dp
    val side = if (compact) 36.dp else 40.dp
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val look = remember(names, tabs, maxWidth, density) {
        fun wide(text: String, style: TextStyle) =
            with(density) { measurer.measure(text, style, softWrap = false, maxLines = 1, density = density).size.width.toDp() }
        TabLook.entries.firstOrNull { look ->
            val all = tabs.indices.fold(between * (tabs.size - 1)) { sum, i ->
                sum + inside * 2 + wide(names[i], ShowtimeType.smallButton) + (if (look.icon) side + gap else 0.dp) +
                    if (look.count) gap + wide(tabs[i].videoCount.toString(), numbers) else 0.dp
            }
            !(crowded && look.icon) && all <= maxWidth
        } ?: TabLook.NAME
    }
    Row(Modifier.selectableGroup(), Arrangement.spacedBy(between)) {
        tabs.forEachIndexed { i, v ->
            val here = v.id == open.id
            val count = r.getQuantityString(R.plurals.videos, v.videoCount, v.videoCount)
            val ink = if (v.mounted) c.ink else if (c.isDay) c.dim else c.track
            Row(
                Modifier
                    .height(if (compact) 76.dp else 84.dp)
                    .pressToPick(
                        here, { onPick(v) }, 28.dp,
                        label = if (v.mounted) "${names[i]}, $count" else r.getString(R.string.library_tab_out, names[i]),
                        role = Role.Tab,
                    )
                    .background(if (here) c.s3 else c.s1, RoundedCornerShape(28.dp))
                    .padding(horizontal = inside),
                Arrangement.spacedBy(gap),
                Alignment.CenterVertically,
            ) {
                if (look.icon) {
                    Icon(
                        if (!v.mounted && v.kind.icon == R.drawable.ic_usb) R.drawable.ic_usb_off else v.kind.icon, side,
                        color = if (here && v.mounted) c.red else ink,
                    )
                }
                Words(names[i], ShowtimeType.smallButton, color = ink, maxLines = 1)
                if (look.count) Words(v.videoCount.toString(), numbers, color = if (here && v.mounted) ink else c.dim, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SortButton(sort: SortOrder, onClick: () -> Unit) = LeftToRight {
    val r = resources()
    val compact = Showtime.compact
    Row(
        Modifier
            .height(if (compact) 76.dp else 84.dp)
            .press(onClick, 28.dp, r.getString(R.string.library_sort_button, r.getString(sort.title())))
            .background(Showtime.colors.s1, RoundedCornerShape(28.dp))
            .padding(horizontal = if (compact) 20.dp else 26.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        Icon(R.drawable.ic_sort, 40.dp)
        // The small canvas has no room for the word beside three drives.
        if (!compact) Words(r.getString(sort.shortTitle()), ShowtimeType.smallButton, maxLines = 1)
    }
}

/** How many cards fit, and how large. Three by two on both canvases, more on a larger screen. */
internal data class ShelfFit(val columns: Int, val rows: Int, val card: Dp, val picture: Dp, val words: Dp, val gap: Dp) {
    val size get() = columns * rows
    val cardHeight get() = picture + words

    /** From the top of the first row to the foot of the last row's pictures. */
    val pageColumn get() = (cardHeight + gap) * rows - gap - words
}

internal fun fitShelf(width: Dp, height: Dp, compact: Boolean): ShelfFit {
    val gap = if (compact) 20.dp else 24.dp
    val least = if (compact) 240.dp else 314.dp
    // On the small canvas a long title takes two lines. There is room for them under both rows.
    val words = if (compact) 91.dp else 77.dp
    val columns = ((width + gap) / (least + gap)).toInt().coerceAtLeast(1)
    val card = ((width - gap * (columns - 1)) / columns).value.toInt().dp
    val picture = (card.value * 9 / 16 + 0.5f).toInt().dp
    val rows = ((height + gap) / (picture + words + gap)).toInt().coerceAtLeast(1)
    return ShelfFit(columns, rows, card, picture, words, gap)
}

@Composable
private fun Shelf(
    graph: AppGraph,
    volume: Volume,
    volumes: List<Volume>,
    films: List<Video>,
    sort: SortOrder,
    onLookAgain: () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val compact = Showtime.compact
    val access by graph.library.access.collectAsStateWithLifecycle()
    val between = if (compact) 20.dp else 24.dp
    val fit = remember(maxWidth, maxHeight, compact) { fitShelf(maxWidth - 80.dp - between, maxHeight, compact) }
    if (films.isEmpty()) {
        NothingHere(graph, volume, volumes, access, onLookAgain, Modifier.fillMaxWidth().height(fit.pageColumn.coerceAtMost(330.dp)))
        return@BoxWithConstraints
    }
    val items = remember(films, sort, access, volume.mounted) {
        shelf(films, sort, chooseMore = access == VideoAccess.SELECTED && volume.mounted)
    }
    // A drive that is out gives its first row to the words about it.
    val rows = if (volume.mounted) fit.rows else (fit.rows - 1).coerceAtLeast(1)
    var at by rememberSaveable(volume.id, sort) { mutableIntStateOf(0) }
    val page = Page(at, fit.columns * rows, items.size)
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(between)) {
        if (page.count > 1) {
            PageColumn(
                page, { at = it.current }, Modifier.height(fit.pageColumn),
                buttonHeight = minOf(177.dp, fit.picture, (fit.pageColumn - 72.dp) / 2),
            )
        }
        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(fit.gap)) {
            if (!volume.mounted) DriveOut(graph, volume, volumes, Modifier.height(fit.cardHeight))
            PageTurn(
                Turn("${volume.id} $sort", page.current, page.of(items)),
                Modifier.fillMaxWidth().height((fit.cardHeight + fit.gap) * rows),
            ) { turn ->
                LeftToRight {
                    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(fit.gap)) {
                        for (row in turn.items.chunked(fit.columns)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(fit.gap)) {
                                for (item in row) Item(graph, volume, item, fit)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Whether a card's title can stand in one line beside the arrow without getting too small. */
@Composable
private fun fitsOneLine(title: String, room: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(title, room, density) {
        val wide = measurer.measure(title, ShowtimeType.cardTitle.copy(fontSize = 26.sp), softWrap = false, maxLines = 1, density = density)
        with(density) { wide.size.width.toDp() } <= room
    }
}

@Composable
private fun Item(graph: AppGraph, volume: Volume, item: ShelfItem, fit: ShelfFit) {
    val words = wording()
    val compact = Showtime.compact
    val long = compact && item is ShelfItem.Film && !fitsOneLine(item.video.cardTitle, fit.card - 30.dp)
    when (item) {
        is ShelfItem.Film -> FilmCard(
            item.video.cardTitle, words.detail(item.video), rememberPoster(item.video, fit.card),
            onOpen = { graph.navigator.go(Destination.Film(item.video.id)) },
            onPlay = { graph.play(item.video) },
            playLabel = words.play(item.video),
            width = fit.card,
            pictureHeight = fit.picture,
            titleStyle = if (long) type(24, 26, 650) else if (compact) ShowtimeType.cardTitle else ShowtimeType.bigCardTitle,
            titleLines = if (long) 2 else 1,
            detailStyle = type(26, 31, tabular = true),
            titleGap = 8.dp,
            progress = item.video.progress,
            watched = item.video.watched,
            available = item.video.available,
            videoId = item.video.id,
            kind = item.video.volumeKind,
        )
        is ShelfItem.Folder -> FolderCard(item, volume, fit) { graph.navigator.go(Destination.Folder(volume.id, item.path)) }
        ShelfItem.ChooseMore -> ChooseMoreCard(fit, rememberVideoQuestion(graph))
    }
}

@Composable
private fun FolderCard(folder: ShelfItem.Folder, volume: Volume, fit: ShelfFit, onOpen: () -> Unit) {
    val r = resources()
    val compact = Showtime.compact
    val count = r.getQuantityString(R.plurals.videos, folder.videos.size, folder.videos.size)
    val large = ((fit.card - 4.dp) * 0.671f).value.toInt().dp
    val small = fit.card - 4.dp - large
    Column(Modifier.width(fit.card).press(onOpen, 20.dp, "${folder.name}, $count")) {
        Row(Modifier.size(fit.card, fit.picture).clip(RoundedCornerShape(20.dp)), Arrangement.spacedBy(4.dp)) {
            Small(folder.videos[0], Modifier.size(large, fit.picture), large, volume.mounted)
            Column(Modifier.size(small, fit.picture), Arrangement.spacedBy(4.dp)) {
                for (v in folder.videos.drop(1).take(2)) Small(v, Modifier.weight(1f).fillMaxWidth(), small, volume.mounted)
            }
        }
        Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(R.drawable.ic_folder, 48.dp, color = if (volume.mounted) Showtime.colors.red else Showtime.colors.off)
            Column(Modifier.weight(1f)) {
                Words(folder.name, if (compact) ShowtimeType.cardTitle else ShowtimeType.bigCardTitle, maxLines = 1, fitDownTo = 26.sp)
                Words(count, type(26, 31, tabular = true), color = Showtime.colors.dim, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Small(v: Video, modifier: Modifier, width: Dp, available: Boolean) =
    FilmPicture(rememberPoster(v, width), modifier, radius = 0.dp, available = available)

@Composable
private fun ChooseMoreCard(fit: ShelfFit, onClick: () -> Unit) {
    val c = Showtime.colors
    val r = resources()
    val compact = Showtime.compact
    Column(Modifier.width(fit.card).press(onClick, 20.dp)) {
        Box(
            Modifier.size(fit.card, fit.picture).background(c.s2, RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center,
        ) { Icon(R.drawable.ic_plus, 72.dp) }
        Spacer(Modifier.height(8.dp))
        Words(
            r.getString(R.string.library_choose_more), if (compact) ShowtimeType.cardTitle else ShowtimeType.bigCardTitle,
            maxLines = 1, fitDownTo = 24.sp,
        )
    }
}

@Composable
private fun DriveOut(graph: AppGraph, volume: Volume, volumes: List<Volume>, modifier: Modifier) {
    val r = resources()
    Notice(
        if (volume.kind.icon == R.drawable.ic_usb) R.drawable.ic_usb_off else volume.kind.icon,
        r.plugIn(volume.kind), r.getString(R.string.library_out_kept), modifier,
    ) {
        otherDrives(volumes).forEachIndexed { i, other ->
            ActionButton(
                r.useDrive(other, volumes, first = i == 0), { graph.navigator.replace(Destination.Library(other.id)) },
                icon = other.kind.icon, look = if (i == 0) ButtonLook.PRIMARY else ButtonLook.SECONDARY,
            )
        }
    }
}

/** A drive without films, and why. */
@Composable
private fun NothingHere(
    graph: AppGraph, volume: Volume, volumes: List<Volume>, access: VideoAccess, onLookAgain: () -> Unit, modifier: Modifier,
) {
    val r = resources()
    val scan by graph.library.scan.collectAsStateWithLifecycle()
    val ask = rememberVideoQuestion(graph)
    var elsewhere by rememberSaveable(volume.id) { mutableStateOf(false) }
    val pickFolder = rememberFolderPicker(graph, volume.id) { elsewhere = it == FolderAnswer.OTHER_DRIVE }
    val icon = volume.kind.icon
    when {
        scan is ScanState.Reading ->
            Notice(icon, r.getString(R.string.library_looking), r.getString(R.string.library_looking_why), modifier) {}
        access == VideoAccess.NONE -> Notice(
            icon, r.getString(R.string.library_not_allowed), r.getString(R.string.library_not_allowed_why), modifier,
        ) {
            ActionButton(r.getString(R.string.library_allow), { graph.navigator.go(Destination.Permission) }, icon = R.drawable.ic_tick)
        }
        access == VideoAccess.SELECTED -> Notice(
            icon, r.getString(R.string.library_none_chosen), r.getString(R.string.library_choose_more_why), modifier,
        ) { ActionButton(r.getString(R.string.library_choose_more), ask, icon = R.drawable.ic_plus) }
        // Nobody has looked there, and looking again would not help.
        !graph.library.canSee(volume.id) -> Notice(
            icon, r.getString(R.string.library_unseen),
            if (pickFolder != null) r.folderHelp(volume, volumes, elsewhere)
            else r.getString(R.string.library_unseen_text, r.the(volume, volumes)),
            modifier,
        ) {
            if (pickFolder != null) ActionButton(r.getString(R.string.library_choose_folder), pickFolder, icon = R.drawable.ic_folder)
        }
        else -> Notice(
            icon, r.getString(R.string.library_none_here),
            if (elsewhere) r.folderHelp(volume, volumes, true) else r.getString(R.string.library_none_here_why), modifier,
        ) {
            ActionButton(r.getString(R.string.library_look_again), onLookAgain, icon = R.drawable.ic_look_again)
            if (pickFolder != null) {
                ActionButton(
                    r.getString(R.string.library_choose_folder), pickFolder, icon = R.drawable.ic_folder, look = ButtonLook.SECONDARY,
                )
            }
        }
    }
}
