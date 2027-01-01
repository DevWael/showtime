package app.showtime.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.model.Page
import app.showtime.core.model.Video
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.MenuItem
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.FilmCard
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.Icon
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.PageColumn
import app.showtime.core.ui.PlayMark
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.Words
import app.showtime.core.ui.clock
import app.showtime.core.ui.driverSide
import app.showtime.core.ui.heading
import app.showtime.core.ui.fadesWith
import app.showtime.core.ui.press
import app.showtime.core.ui.pressedWith
import app.showtime.core.ui.rememberFilmSpot
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import kotlinx.coroutines.launch

/** SearchStart, Search, SearchFilm and NoMatch in the design: one page that follows what is typed. */
@Composable
internal fun SearchPage(graph: AppGraph, d: Destination.Search) {
    val compact = Showtime.compact
    // What is typed lives here. New words from outside, such as spoken ones, take its place.
    var asked by rememberSaveable { mutableStateOf(d.query) }
    val field = rememberTextFieldState(d.query)
    val typed = field.text.toString()
    LaunchedEffect(d.query) {
        if (asked != d.query) field.setTextAndPlaceCursorAtEnd(d.query)
        asked = d.query
    }
    val searcher = remember(graph) { Searcher(graph.videos, graph.spokenLines) }
    val answer by remember(searcher) { searcher.answers(snapshotFlow { field.text.toString() }) }.collectAsState(null)
    val focus = LocalFocusManager.current

    /** Kept under "You looked for" once it led somewhere, not at every letter. */
    fun remember() {
        val words = typed.trim()
        if (words.isNotEmpty()) graph.scope.launch { graph.recentSearches.add(words) }
    }

    fun open(film: Video) {
        remember()
        graph.navigator.go(Destination.Film(film.id))
    }
    fun play(film: Video, at: Long? = null) {
        remember()
        graph.navigator.go(
            if (film.available) Destination.Player(film.id, at) else Destination.Unplugged(film.id, at ?: film.positionMs),
        )
    }

    Column(
        Modifier.fillMaxSize().padding(
            start = if (compact) 16.dp else 24.dp, top = if (compact) 16.dp else 28.dp, end = if (compact) 24.dp else 32.dp,
        ),
    ) {
        Bar(
            field,
            sayIt = if (!remember { graph.voice.available }) null else {
                {
                    focus.clearFocus()
                    // So that the same words, spoken again, are still news to this page.
                    graph.navigator.go(Destination.Search(typed))
                    graph.navigator.go(Destination.Listening)
                }
            },
            onDone = { remember(); focus.clearFocus() },
        )
        val shown = answer
        // Another kind of page comes under the finger. What is found looks after itself.
        LaunchedEffect(Query.of(typed) == null, shown?.nothing, shown?.closest?.id) { graph.tapGuard.viewChanged() }
        when {
            Query.of(typed) == null -> Start(graph, field::setTextAndPlaceCursorAtEnd, ::open, ::play)
            // The first answer is a moment away. An empty page is calmer than a flash of something else.
            shown == null -> Unit
            shown.nothing -> NoMatch(graph, shown, ::open, ::play)
            else -> Found(graph, shown, ::open, ::play)
        }
    }
}

@Composable
private fun Bar(field: TextFieldState, sayIt: (() -> Unit)?, onDone: () -> Unit) {
    val compact = Showtime.compact
    val c = Showtime.colors
    val height = if (compact) 84.dp else 96.dp
    val focus = remember { FocusRequester() }
    val empty = field.text.isEmpty()
    val style = type(36, 45, 600)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        if (sayIt != null) {
            ActionButton(stringResource(R.string.search_say_it), sayIt, Modifier.width(if (compact) 200.dp else 220.dp), R.drawable.ic_mic, height = height, iconSize = 48.dp)
        }
        LeftToRight {
            val hint = stringResource(R.string.search_hint)
            BasicTextField(
                field,
                Modifier.weight(1f).height(height).focusRequester(focus).semantics { contentDescription = hint },
                inputTransformation = InputTransformation.maxLengthTrim(200),
                textStyle = style.merge(TextStyle(color = c.ink, textAlign = TextAlign.Left)),
                lineLimits = TextFieldLineLimits.SingleLine,
                cursorBrush = SolidColor(c.red),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search,
                ),
                onKeyboardAction = { onDone() },
                decorator = { inner ->
                    Row(
                        Modifier.fillMaxSize().background(c.s2, RoundedCornerShape(30.dp)).padding(horizontal = 28.dp),
                        Arrangement.spacedBy(20.dp),
                        Alignment.CenterVertically,
                    ) {
                        Icon(R.drawable.ic_search, 44.dp)
                        Box(Modifier.weight(1f), Alignment.CenterStart) {
                            if (empty) Words(stringResource(R.string.search_placeholder), style, color = c.hint, maxLines = 1, fitDownTo = 24.sp)
                            inner()
                        }
                    }
                },
            )
        }
        if (!empty) {
            IconButton(
                R.drawable.ic_close, stringResource(R.string.search_clear), { field.clearText(); focus.requestFocus() },
                width = if (compact) 84.dp else 96.dp, height = height,
            )
        }
    }
}

@Composable
private fun Section(text: String, above: Dp, below: Dp) {
    Spacer(Modifier.height(above))
    Words(text, ShowtimeType.section, Modifier.semantics { heading() }, maxLines = 1)
    Spacer(Modifier.height(below))
}

// SearchStart ------------------------------------------------------------------------------------------------------

@Composable
private fun Start(graph: AppGraph, onPick: (String) -> Unit, open: (Video) -> Unit, play: (Video, Long?) -> Unit) {
    val compact = Showtime.compact
    val above = if (compact) 18.dp else 30.dp
    val below = if (compact) 12.dp else 20.dp
    val recent by graph.recentSearches.recent.collectAsState(emptyList())
    LaunchedEffect(recent) { graph.tapGuard.viewChanged() }
    if (recent.isNotEmpty()) {
        Section(stringResource(R.string.search_looked_for), above, below)
        AsManyAsFit(if (compact) 12.dp else 20.dp) {
            for (words in recent) {
                Row(
                    Modifier
                        .height(if (compact) 84.dp else 104.dp)
                        .widthIn(max = 480.dp)
                        .press({ onPick(words) }, 36.dp)
                        .background(Showtime.colors.s2, RoundedCornerShape(36.dp))
                        .padding(start = 28.dp, end = 36.dp),
                    Arrangement.spacedBy(16.dp),
                    Alignment.CenterVertically,
                ) {
                    Icon(R.drawable.ic_history, 44.dp)
                    Words(words, type(if (compact) 30 else 34, 42, 650), Modifier.weight(1f, fill = false), maxLines = 1)
                }
            }
            Row(
                Modifier
                    .height(if (compact) 84.dp else 104.dp)
                    .press({ graph.scope.launch { graph.recentSearches.clear() } }, 36.dp)
                    .border(3.dp, Showtime.colors.s3, RoundedCornerShape(36.dp))
                    .padding(start = 24.dp, end = 30.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                Icon(R.drawable.ic_close, 44.dp)
                Words(stringResource(R.string.search_clear_list), type(30, 38, 650), maxLines = 1)
            }
        }
    }
    Newest(graph, above, below, open, play)
}

/** The newest three on the first drive that is in and has any: USB before SD card before the tablet. */
@Composable
private fun Newest(graph: AppGraph, above: Dp, below: Dp, open: (Video) -> Unit, play: (Video, Long?) -> Unit) {
    val films by produceState(emptyList<Video>(), graph) {
        graph.videos.observe().collect { all ->
            val ready = all.filter { it.available }
            val kind = ready.minOfOrNull { it.volumeKind }
            value = ready.filter { it.volumeKind == kind }.sortedByDescending { it.addedAt }.take(3)
        }
    }
    val kind = films.firstOrNull()?.volumeKind ?: return
    val compact = Showtime.compact
    val words = wording()
    Section(
        stringResource(
            when (kind) {
                VolumeKind.USB -> R.string.search_newest_usb
                VolumeKind.SD -> R.string.search_newest_sd
                VolumeKind.TABLET -> R.string.search_newest_tablet
            },
        ),
        above, below,
    )
    LeftToRight {
        Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 20.dp else 24.dp)) {
            val width = if (compact) 276.dp else 349.dp
            for (film in films) {
                FilmCard(
                    film.title, words.detail(film), rememberPoster(film, width), { open(film) }, { play(film, null) }, words.play(film),
                    width = width, pictureHeight = if (compact) 130.dp else 180.dp, titleStyle = ShowtimeType.bigCardTitle,
                    titleGap = 8.dp, progress = film.progress, watched = film.watched, videoId = film.id,
                )
            }
        }
    }
}

/** One row. The last child always has its place; of the others, those that still fit before it. */
@Composable
private fun AsManyAsFit(gap: Dp, content: @Composable () -> Unit) = Layout(content, Modifier.fillMaxWidth()) { children, room ->
    val space = gap.roundToPx()
    val loose = room.copy(minWidth = 0, minHeight = 0)
    val last = children.last().measure(loose)
    var left = room.maxWidth - last.width
    val fitting = buildList {
        for (child in children.dropLast(1)) {
            val placed = child.measure(loose)
            if (placed.width + space > left) break
            left -= placed.width + space
            add(placed)
        }
        add(last)
    }
    layout(room.maxWidth, fitting.maxOf { it.height }) {
        var x = 0
        for (placed in fitting) {
            placed.placeRelative(x, 0)
            x += placed.width + space
        }
    }
}

// What was found ---------------------------------------------------------------------------------------------------

@Composable
private fun Found(graph: AppGraph, answer: Answer, open: (Video) -> Unit, play: (Video, Long?) -> Unit) {
    val compact = Showtime.compact
    val all = answer.films + answer.lines
    val both = answer.films.isNotEmpty() && answer.lines.isNotEmpty()
    // A second heading takes the room of a row.
    val size = if (both) 2 else 3
    // Another search starts at the top again.
    var index by rememberSaveable(answer.typed) { mutableIntStateOf(0) }
    // The first one on the page the viewer turned to. When more is found meanwhile, the page with that one stays open.
    var first by remember(answer.typed) { mutableStateOf<Any?>(null) }
    val page = Page(first?.let { key -> all.indexOfFirst { it.key == key } }?.takeIf { it >= 0 }?.div(size) ?: index, size, all.size)
    LaunchedEffect(page.current) { index = page.current }
    // Other rows come under the finger when more is found, but not when the page is turned: that is a tap on an arrow,
    // and the arrows stay where they are.
    val turned = remember { booleanArrayOf(false) }
    LaunchedEffect(page.of(all).map { it.key }) {
        if (!turned[0]) graph.tapGuard.viewChanged()
        turned[0] = false
    }
    fun turn(to: Page) {
        turned[0] = true
        index = to.index
        first = if (to.index == 0) null else all.getOrNull(to.index * size)?.key
    }
    val row = if (compact) 128.dp else 148.dp
    val gap = if (compact) 12.dp else 16.dp
    val above = if (compact) 12.dp else 26.dp
    val below = if (compact) 10.dp else 20.dp

    @Composable
    fun rows() {
        val here = page.of(all)
        val films = here.filterIsInstance<TitleHit>()
        val lines = here.filterIsInstance<LineHit>()
        Column {
            if (films.isNotEmpty()) {
                if (both) Section(pluralStringResource(R.plurals.films, answer.films.size, answer.films.size), above, below)
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    films.forEach { hit -> FilmRow(graph, hit, row, { open(hit.video) }, { play(hit.video, null) }) }
                }
            }
            if (lines.isNotEmpty()) {
                if (both) Section(lineCount(answer), if (films.isEmpty()) above else above + 4.dp, below)
                Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    lines.forEach { hit -> LineRow(graph, hit, row) { play(hit.video, hit.line.startMs) } }
                }
            }
        }
    }

    if (!both) {
        Section(
            if (answer.films.isEmpty()) lineCount(answer) else pluralStringResource(R.plurals.films, answer.films.size, answer.films.size),
            above, below,
        )
    }
    if (page.count == 1) {
        rows()
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 16.dp else 24.dp)) {
        val top = if (both) above else 0.dp
        val height = if (both) (row + below + 40.dp) * 2 + above + 4.dp else row * 3 + gap * 2
        PageColumn(page, ::turn, Modifier.padding(top = top).height(height), buttonHeight = if (compact) 150.dp else 184.dp)
        Box(Modifier.weight(1f)) { rows() }
    }
}

@Composable
private fun lineCount(answer: Answer) =
    if (answer.more) stringResource(R.string.search_many_lines) else pluralStringResource(R.plurals.search_lines, answer.lines.size, answer.lines.size)

/** The same for the same hit in a later answer. */
private val Any.key: Any
    get() = when (this) {
        is TitleHit -> video.id
        is LineHit -> video.id to line.startMs
        else -> this
    }

private val shape = RoundedCornerShape(32.dp)

/** A spoken line. All of it plays the film from there. */
@Composable
private fun LineRow(graph: AppGraph, hit: LineHit, height: Dp, onPlay: () -> Unit) {
    val film = hit.video
    val at = clock(hit.line.startMs)
    val spot = rememberFilmSpot(film.id)
    val width = if (Showtime.compact) 228.dp else 264.dp
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .pressedWith(spot)
            .press(
                { spot.tapped(); onPlay() }, 32.dp,
                if (film.available) stringResource(R.string.search_play_from, film.title, at, hit.line.text) else wording().play(film),
            )
            .clip(shape)
            .background(Showtime.colors.s2),
        Arrangement.spacedBy(if (Showtime.compact) 20.dp else 28.dp),
        Alignment.CenterVertically,
    ) {
        FilmPicture(rememberFrame(graph, film, hit.line.startMs, width), Modifier.size(width, height), 0.dp, available = film.available, spot = spot) {
            PlayMark(Modifier.fadesWith(spot).align(AbsoluteAlignment.BottomLeft).absoluteOffset(12.dp, (-12).dp), available = film.available, kind = film.volumeKind)
        }
        Column(Modifier.weight(1f).padding(end = 28.dp), Arrangement.spacedBy(6.dp)) {
            Marked(hit.line.text, hit.marks, type(if (Showtime.compact) 28 else 32, if (Showtime.compact) 35 else 40, 600), 2)
            Words(
                if (film.available) "${film.title}, $at" else "${film.title}, ${wording().detail(film)}",
                ShowtimeType.bigDetail, color = Showtime.colors.dim, maxLines = 1,
            )
        }
    }
}

/** A film: its picture plays it, the rest opens its page. */
@Composable
private fun FilmRow(graph: AppGraph, hit: TitleHit, height: Dp, onOpen: () -> Unit, onPlay: () -> Unit) {
    val film = hit.video
    val words = wording()
    val spot = rememberFilmSpot(film.id)
    val width = if (Showtime.compact) 228.dp else 264.dp
    Box(Modifier.fillMaxWidth().height(height)) {
        Row(
            Modifier.fillMaxSize().press(onOpen, 32.dp).clip(shape).background(Showtime.colors.s2),
            Arrangement.spacedBy(if (Showtime.compact) 20.dp else 28.dp),
            Alignment.CenterVertically,
        ) {
            FilmPicture(rememberPoster(film, width), Modifier.size(width, height), 0.dp, film.progress, film.available, spot = spot)
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                Marked(film.title, hit.marks, if (Showtime.compact) heading(36, 44) else heading(44, 52), 1)
                Words(
                    if (film.available) words.lengthAndLeft(film) else words.detail(film), ShowtimeType.bigDetail,
                    color = Showtime.colors.dim, maxLines = 1,
                )
            }
            Icon(R.drawable.ic_chevron, 52.dp, Modifier.padding(end = 24.dp))
        }
        Box(Modifier.size(width, height).press({ spot.tapped(); onPlay() }, 32.dp, words.play(film), brighten = false)) {
            val up = if (film.progress > 0f) 24.dp else 12.dp
            PlayMark(Modifier.fadesWith(spot).align(AbsoluteAlignment.BottomLeft).absoluteOffset(12.dp, -up), available = film.available, kind = film.volumeKind)
        }
    }
}

/** The found words are redder, with a line under them, so that colour is not the only thing that tells. */
@Composable
private fun Marked(text: String, marks: List<IntRange>, style: TextStyle, maxLines: Int) {
    val found = Showtime.colors.found
    val marked = remember(text, marks, found) {
        AnnotatedString.Builder(text).apply {
            for (m in marks) if (m.last < text.length) addStyle(SpanStyle(color = found), m.first, m.last + 1)
        }.toAnnotatedString()
    }
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    androidx.compose.foundation.text.BasicText(
        marked,
        Modifier.drawBehind {
            val r = laid ?: return@drawBehind
            if (r.layoutInput.text != marked) return@drawBehind
            for (m in marks) for (line in 0 until r.lineCount) {
                val from = maxOf(m.first, r.getLineStart(line))
                val to = minOf(m.last + 1, r.getLineEnd(line, visibleEnd = true))
                if (from >= to) continue
                val box = r.getPathForRange(from, to).getBounds()
                drawRect(found, Offset(box.left, r.getLineBaseline(line) + 7.dp.toPx()), Size(box.width, 4.dp.toPx()))
            }
        },
        style = style.merge(TextStyle(color = app.showtime.core.ui.LocalInk.current, textAlign = driverSide)),
        onTextLayout = { laid = it },
        overflow = TextOverflow.Ellipsis,
        maxLines = maxLines,
    )
}

/** The film at that moment. Its poster stands in until then, or for good when there is no such picture. */
@Composable
private fun rememberFrame(graph: AppGraph, film: Video, atMs: Long, width: Dp): Painter? {
    val px = with(LocalDensity.current) { width.roundToPx() }
    val poster = rememberPoster(film, width)
    val frame = key(film.id, film.uri, atMs, px) {
        produceState<Painter?>(null) {
            // Nothing to read from a drive that is out.
            if (film.available) value = graph.thumbnails.frame(film, atMs, px)?.let { BitmapPainter(it.asImageBitmap()) }
        }.value
    }
    return frame ?: poster
}

// NoMatch ----------------------------------------------------------------------------------------------------------

@Composable
private fun NoMatch(graph: AppGraph, answer: Answer, open: (Video) -> Unit, play: (Video, Long?) -> Unit) {
    val compact = Showtime.compact
    val near = answer.closest
    Column(Modifier.fillMaxWidth().fillMaxHeight().padding(bottom = if (compact) 8.dp else 28.dp), Arrangement.Center) {
        Words(
            stringResource(R.string.search_nothing, answer.typed.trim()), heading(if (compact) 44 else 52),
            Modifier.semantics { heading() }, maxLines = 1, fitDownTo = 32.sp,
        )
        Spacer(Modifier.height(if (compact) 8.dp else 14.dp))
        Words(
            stringResource(if (near != null) R.string.search_closest else R.string.search_try_another), type(32, 42),
            color = Showtime.colors.dim, maxLines = 2,
        )
        Spacer(Modifier.height(if (compact) 18.dp else 28.dp))
        if (near != null) {
            FilmRow(graph, TitleHit(near, emptyList()), if (compact) 160.dp else 200.dp, { open(near) }, { play(near, null) })
            Spacer(Modifier.height(if (compact) 18.dp else 28.dp))
        }
        ActionButton(
            stringResource(R.string.search_browse), { graph.navigator.goTo(MenuItem.LIBRARY) },
            if (near != null) Modifier.fillMaxWidth() else Modifier, R.drawable.ic_library, ButtonLook.SECONDARY,
        )
    }
}
