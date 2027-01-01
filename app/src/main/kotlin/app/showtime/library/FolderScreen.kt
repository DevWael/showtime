package app.showtime.library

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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.Page
import app.showtime.core.model.Video
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.PageColumn
import app.showtime.core.ui.Pickable
import app.showtime.core.ui.PickedTick
import app.showtime.core.ui.PlayMark
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.SmallButton
import app.showtime.core.ui.Words
import app.showtime.core.ui.clock
import app.showtime.core.ui.fadesWith
import app.showtime.core.ui.heading
import app.showtime.core.ui.press
import app.showtime.core.ui.rememberFilmSpot
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

@Composable
internal fun FolderScreen(graph: AppGraph, d: Destination.Folder) {
    val all = rememberFilms(graph, d.volumeId) ?: return
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val films = remember(all, settings.sort, d.name) { all.filter { it.folder == d.name }.sortedFor(settings.sort) }
    LaunchedEffect(films.isEmpty()) {
        // The last one was deleted, or the drive was read again without it.
        if (films.isEmpty() && graph.here == d) graph.navigator.back()
    }
    if (films.isEmpty()) return

    var pickedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val picked = films.find { it.id == pickedId } ?: films.first()
    val compact = Showtime.compact
    val pad = if (compact) Modifier.padding(start = 16.dp, top = 16.dp, end = 24.dp, bottom = 16.dp) else {
        Modifier.padding(start = 24.dp, top = 28.dp, end = 32.dp, bottom = 28.dp)
    }
    BoxWithConstraints(Modifier.fillMaxSize().then(pad)) {
        val gap = if (compact) 16.dp else 24.dp
        // Six rows of 97 on the large canvas with 16 between, five on the small one.
        val rows = ((maxHeight + 17.dp) / 113.dp).toInt().coerceAtLeast(1)
        val height = maxHeight
        var at by rememberSaveable(settings.sort) { mutableIntStateOf(0) }
        val page = Page(at, rows, films.size)
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(gap)) {
            Column(Modifier.width(if (compact) 420.dp else 508.dp).fillMaxHeight()) {
                val order = resources().getString(settings.sort.inSentence())
                Header(graph, d, films.size, order)
                Picked(graph, picked, films, if (compact) 420.dp else 508.dp, Modifier.weight(1f))
            }
            if (page.count > 1) {
                PageColumn(page, { at = it.current }, Modifier.height(height), buttonHeight = if (compact) 177.dp else 208.dp)
            }
            val between = if (rows > 1) (height - 97.dp * rows) / (rows - 1) else 0.dp
            PageTurn(Turn(settings.sort.name, page.current, page.of(films)), Modifier.weight(1f).fillMaxHeight()) { turn ->
                Column(Modifier.fillMaxSize().selectableGroup(),
                    if (turn.items.size == rows) Arrangement.SpaceBetween else Arrangement.spacedBy(between),
                ) {
                    for (film in turn.items) FilmRow(film, film.id == picked.id, compact) { pickedId = film.id }
                }
            }
        }
    }
}

@Composable
private fun Header(graph: AppGraph, d: Destination.Folder, count: Int, order: String) {
    val r = resources()
    val side = if (Showtime.compact) 84.dp else 96.dp
    Row(Modifier.fillMaxWidth().height(side), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        IconButton(R.drawable.ic_back, r.getString(R.string.back), graph.navigator::back, width = side, height = side)
        Column(Modifier.weight(1f)) {
            Words(folderName(d.name), heading(if (Showtime.compact) 34 else 40), Modifier.semantics { heading() }, maxLines = 1, fitDownTo = 28.sp)
            Words(
                r.getString(R.string.library_two_facts, r.getQuantityString(R.plurals.videos, count, count), order),
                type(26, 32), color = Showtime.colors.dim, maxLines = 1, fitDownTo = 24.sp,
            )
        }
    }
}

@Composable
private fun Picked(graph: AppGraph, film: Video, films: List<Video>, width: Dp, modifier: Modifier) = Column(modifier) {
    val compact = Showtime.compact
    val r = resources()
    val words = wording()
    val scope = rememberCoroutineScope()
    val spot = rememberFilmSpot(film.id)
    Spacer(Modifier.height(if (compact) 16.dp else 28.dp))
    val pictureHeight = if (compact) 214.dp else 286.dp
    Box(
        Modifier.size(width, pictureHeight)
            .press({ spot.tapped(); graph.play(film) }, 28.dp, words.play(film), brighten = false),
    ) {
        FilmPicture(
            rememberPoster(film, width), Modifier.fillMaxSize(), radius = 28.dp, spot = spot,
            progress = film.progress, available = film.available,
        ) {
            app.showtime.core.ui.LeftToRight {
                Box(Modifier.fillMaxSize()) {
                    PlayMark(Modifier.align(Alignment.BottomStart).offset(12.dp, (-24).dp).fadesWith(spot), available = film.available, kind = film.volumeKind)
                }
            }
        }
    }
    Spacer(Modifier.height(if (compact) 14.dp else 24.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Words(film.title, type(32, 40, 700), maxLines = 1, fitDownTo = 26.sp)
            Words(lengthAndDay(film), type(26, 34, tabular = true), color = Showtime.colors.dim, maxLines = 1)
        }
        val open = { graph.navigator.go(Destination.Film(film.id)) }
        val label = r.getString(R.string.library_details_of, film.title)
        if (compact) {
            IconButton(R.drawable.ic_info, label, open, width = 76.dp, height = 76.dp, radius = 26.dp, iconSize = 40.dp)
        } else {
            SmallButton(r.getString(R.string.library_details), open, icon = R.drawable.ic_info, iconSize = 38.dp, gap = 10.dp, label = label)
        }
    }
    Spacer(Modifier.weight(1f))
    val playable = films.filter { it.available }
    if (playable.isEmpty()) {
        Words(r.plugIn(film.volumeKind), type(30, 38, 650), maxLines = 1)
        Spacer(Modifier.height(24.dp))
        return@Column
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        ActionButton(
            r.getString(R.string.library_play), { spot.tapped(); graph.play(film) },
            if (playable.size > 1) Modifier.width(if (compact) 180.dp else 208.dp) else Modifier.weight(1f), icon = R.drawable.ic_play,
        )
        if (playable.size > 1) {
            ActionButton(
                r.getString(R.string.library_play_all, playable.size),
                {
                    scope.launch {
                        val first = graph.queue.playAll(playable.map { it.id }) ?: return@launch
                        graph.navigator.go(Destination.Player(first))
                    }
                },
                Modifier.weight(1f),
                // The small canvas has room for the words or the icon.
                icon = if (compact) null else R.drawable.ic_up_next, look = ButtonLook.SECONDARY,
            )
        }
    }
}

/** "2:41, 14 Nov 2026". A camera film has its day in the name already. */
@Composable
private fun lengthAndDay(film: Video): String {
    val r = resources()
    val length = if (film.durationMs > 0) clock(film.durationMs) else null
    val day = if (film.addedAt <= 0 || film.fromCamera) null else {
        val locale = r.configuration.locales[0]
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
            .format(Instant.ofEpochMilli(film.addedAt).atZone(ZoneId.systemDefault()))
    }
    return if (length != null && day != null) r.getString(R.string.library_two_facts, length, day) else length ?: day.orEmpty()
}

@Composable
private fun FilmRow(film: Video, picked: Boolean, compact: Boolean, onPick: () -> Unit) = Pickable(
    picked, onPick, Modifier.fillMaxWidth().height(97.dp), radius = 26.dp,
) {
    val thumb = if (compact) 108.dp else 136.dp
    Spacer(Modifier.width(10.dp))
    FilmPicture(
        rememberPoster(film, thumb), Modifier.size(thumb, if (compact) 70.dp else 77.dp), radius = 16.dp,
        progress = film.progress, available = film.available,
    )
    Spacer(Modifier.width(14.dp))
    BoxWithConstraints(Modifier.weight(1f)) {
        val room = with(LocalDensity.current) { maxWidth.roundToPx() }
        val large = remember(compact) { if (compact) type(28, 36, 650) else type(31, 38, 650) }
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val oneLine = remember(film.title, room, large, density) {
            measurer.measure(film.title, large, maxLines = 1, softWrap = false, density = density).size.width <= room
        }
        Column {
            Words(
                film.title, if (oneLine) large else if (compact) type(26, 29, 650) else type(28, 30, 650),
                maxLines = if (oneLine) 1 else 2,
                align = if (Showtime.rightHand) TextAlign.Right else TextAlign.Left,
            )
            Words(
                wording().detail(film), if (oneLine) type(26, 31, tabular = true) else type(24, 28, tabular = true),
                color = if (picked) app.showtime.core.ui.LocalInk.current else Showtime.colors.dim, maxLines = 1,
            )
        }
    }
    if (picked) PickedTick(36.dp)
    Spacer(Modifier.width(10.dp))
}
