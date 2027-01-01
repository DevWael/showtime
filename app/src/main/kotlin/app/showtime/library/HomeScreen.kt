package app.showtime.library

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.FolderAnswer
import app.showtime.core.model.ScanState
import app.showtime.core.model.Video
import app.showtime.core.model.VideoAccess
import app.showtime.core.model.Volume
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.BoardArts
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.ButtonRow
import app.showtime.core.ui.Fading
import app.showtime.core.ui.FilmCard
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.FilmSpot
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LocalFilmFlight
import app.showtime.core.ui.PageBillboard
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.SignFrame
import app.showtime.core.ui.SinksAway
import app.showtime.core.ui.TextBlock
import app.showtime.core.ui.Words
import app.showtime.core.ui.blockTouch
import app.showtime.core.ui.clock
import app.showtime.core.ui.fadesWith
import app.showtime.core.ui.heading
import app.showtime.core.ui.heldInFlight
import app.showtime.core.ui.icon
import app.showtime.core.ui.missingFilter
import app.showtime.core.ui.rememberFilmSpot
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.title
import app.showtime.core.ui.type
import app.showtime.core.ui.wording

@Composable
internal fun HomeScreen(graph: AppGraph, module: LibraryModule) {
    val films = rememberFilms(graph) ?: return
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val scan by graph.library.scan.collectAsStateWithLifecycle()
    val access by graph.library.access.collectAsStateWithLifecycle()
    Interruptions(graph, module, hasFilms = films.isNotEmpty())

    val searching = access != VideoAccess.NONE && (scan is ScanState.Idle || scan is ScanState.Reading)
    LaunchedEffect(films.isEmpty(), searching, scan is ScanState.Reading, settings.welcomed) {
        if (!searching) module.showedReading = false
        if (films.isNotEmpty() || graph.here != Destination.Home) return@LaunchedEffect
        if (scan is ScanState.Reading) {
            if (!module.showedReading) {
                module.showedReading = true
                graph.navigator.go(Destination.Reading())
            }
        } else if (!searching && !settings.welcomed) graph.navigator.go(Destination.Welcome)
    }
    val home = heldInFlight(remember(films) { homeFilms(films) })
    when {
        home != null -> Fading(home, id = { now -> now.big.id to now.cards.map { it.id } }) { HomePage(graph, it) }
        // Otherwise another page is about to come.
        searching && module.showedReading -> StillLooking()
        settings.welcomed && !searching -> EmptyHome(graph, access)
    }
}

/** Questions that come up by themselves while someone is at Home or in the library, never over a film. */
@Composable
internal fun Interruptions(graph: AppGraph, module: LibraryModule, hasFilms: Boolean) {
    val scan by graph.library.scan.collectAsStateWithLifecycle()
    val access by graph.library.access.collectAsStateWithLifecycle()
    val stack by graph.navigator.stack.collectAsStateWithLifecycle()
    val here = stack.last().destination
    LaunchedEffect(scan, here) {
        val question = scan as? ScanState.NeedsFolder ?: return@LaunchedEffect
        if (here == Destination.Home || here is Destination.Library) graph.navigator.go(Destination.Reading(question.volume.id))
    }
    LaunchedEffect(access, hasFilms, here) {
        if (access != VideoAccess.NONE) {
            module.askedForLostAccess = false
        } else if (hasFilms && !module.askedForLostAccess && (here == Destination.Home || here is Destination.Library)) {
            module.askedForLostAccess = true
            graph.navigator.go(Destination.Permission)
        }
    }
}

/** After the welcome, when there is nothing left to see: the same words, with the menu beside them. */
@Composable
private fun EmptyHome(graph: AppGraph, access: VideoAccess) {
    val r = resources()
    val drives = rememberVolumes(graph).filter { it.mounted && it.kind != VolumeKind.TABLET }
    if (drives.isNotEmpty() && access != VideoAccess.NONE) return NothingOnDrives(graph, drives, access)
    PageBillboard(
        r.getString(R.string.library_welcome_title), r.getString(R.string.library_welcome_text), art = BoardArts.drivePlugged,
    ) {
        if (access == VideoAccess.NONE) {
            ActionButton(r.getString(R.string.library_allow), { graph.navigator.go(Destination.Permission) }, icon = R.drawable.ic_tick)
        } else {
            ActionButton(
                r.getString(R.string.library_look_again), { graph.navigator.go(Destination.Reading(BUILT_IN)) },
                icon = R.drawable.ic_look_again,
            )
        }
    }
}

/** The same with a drive in: "plug one in" would be the wrong advice. */
@Composable
private fun NothingOnDrives(graph: AppGraph, drives: List<Volume>, access: VideoAccess) {
    val r = resources()
    val chosenOnly = access == VideoAccess.SELECTED
    // A drive this unit does not list goes first. Nobody has looked there, and only its folder helps.
    val unseen = drives.find { !chosenOnly && !graph.library.canSee(it.id) }
    val one = unseen ?: drives.singleOrNull()
    val ask = rememberVideoQuestion(graph)
    var elsewhere by rememberSaveable(one?.id) { mutableStateOf(false) }
    val pick = rememberFolderPicker(graph, unseen?.id) { answer ->
        elsewhere = answer == FolderAnswer.OTHER_DRIVE
        if (answer == FolderAnswer.SAVED && graph.here == Destination.Home) graph.navigator.go(Destination.Reading(unseen?.id))
    }
    val files = one?.let { graph.library.filesSeen(it.id) }
    val (title, text) = r.emptyWords(one, drives, files, chosenOnly, unseen != null, pick != null, elsewhere)
    PageBillboard(if (one != null) title else r.getString(R.string.library_empty_title_drives), text, art = BoardArts.driveEmpty) {
        when {
            chosenOnly -> ActionButton(r.getString(R.string.library_choose_more), ask, icon = R.drawable.ic_plus)
            pick != null -> ActionButton(r.getString(R.string.library_choose_folder), pick, icon = R.drawable.ic_folder)
            unseen == null -> ActionButton(
                r.getString(R.string.library_look_again), { graph.navigator.go(Destination.Reading(one?.id)) },
                icon = R.drawable.ic_look_again,
            )
        }
    }
}

/** Back from the search before it found anything. It goes on, and films show up here as they are found. */
@Composable
private fun StillLooking() {
    val r = resources()
    PageBillboard(
        r.getString(R.string.library_still_looking), r.getString(R.string.library_looking_why), art = BoardArts.drivePlugged,
    ) {}
}

@Composable
private fun HomePage(graph: AppGraph, home: HomeFilms) {
    val compact = Showtime.compact
    val words = wording()
    val volumes = rememberVolumes(graph)
    val pad = if (compact) Modifier.padding(start = 16.dp, top = 12.dp, end = 24.dp, bottom = 14.dp) else {
        Modifier.padding(start = 24.dp, top = 16.dp, end = 32.dp, bottom = 28.dp)
    }
    BoxWithConstraints(Modifier.fillMaxSize().then(pad)) {
        // Four cards, three on the small canvas, more on a wide screen.
        val gap = if (compact) 20 else 24
        val least = if (compact) 276 else 256
        val n = ((maxWidth.value + gap) / (least + gap)).toInt().coerceAtLeast(1)
        val cardWidth = ((maxWidth.value - gap * (n - 1)) / n).toInt().dp
        val width = maxWidth
        Column(Modifier.fillMaxSize()) {
            val spot = rememberFilmSpot(home.big.id)
            val flight = LocalFilmFlight.current
            // When another film grows out of its card, this one makes way with the rest.
            val sign = Modifier.graphicsLayer { alpha = if (spot.flying) 1f else 1f - flight.pageFade.value }
            SignFrame(sign.fillMaxWidth().weight(1f), { spot.frame }) { BigFilm(graph, home.big, spot, volumes, width) }
            Spacer(Modifier.height(if (compact) 14.dp else 16.dp))
            SinksAway(Modifier.height(if (compact) 200.dp else 208.dp)) {
                LeftToRight {
                    Row(horizontalArrangement = Arrangement.spacedBy(gap.dp)) {
                        for (film in home.cards.take(n)) {
                            FilmCard(
                                film.cardTitle, words.detail(film), rememberPoster(film, cardWidth),
                                onOpen = { graph.navigator.go(Destination.Film(film.id)) },
                                onPlay = { graph.play(film) },
                                playLabel = words.play(film),
                                width = cardWidth,
                                pictureHeight = if (compact) 122.dp else 130.dp,
                                titleStyle = if (compact) type(32, 36, 650) else ShowtimeType.cardTitle,
                                progress = film.progress,
                                watched = film.watched,
                                available = film.available,
                                videoId = film.id,
                                kind = film.volumeKind,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BigFilm(graph: AppGraph, film: Video, spot: FilmSpot, volumes: List<Volume>, width: androidx.compose.ui.unit.Dp) {
    val picture = rememberPlace(graph, film, width)
    val compact = Showtime.compact
    val right = Showtime.rightHand
    FilmPicture(
        // On the small canvas the picture makes way for the words, as drawn: see below.
        picture.takeIf { !compact },
        radius = 6.dp,
        spot = spot,
        progress = film.progress,
        available = film.available,
        missingBrightness = 0.55f,
    ) {
        SideEffect {
            spot.picture = picture
            spot.aside = if (!compact) 0.dp else if (right) -ASIDE else ASIDE
            spot.over = { drawShade(spot.shade, right, compact) }
        }
        if (compact && picture != null) AsidePicture(picture, film.available, spot)
        Box(Modifier.fillMaxSize().drawBehind { drawShade(spot.shade, right, compact) })
        val r = resources()
        // They take taps only while they can be seen.
        val gone by remember(spot) { derivedStateOf { spot.words == 0f } }
        BoxWithConstraints(Modifier.fillMaxSize().blockTouch(gone).fadesWith(spot)) {
            val room = with(LocalDensity.current) { (maxWidth * if (compact) 0.72f else 0.66f).roundToPx() }
            TextBlock(Modifier.align(Alignment.BottomStart).padding(32.dp)) {
                FittedWords(
                    twoLines(film.title),
                    remember(compact) { (if (compact) listOf(54, 44, 36) else listOf(66, 54, 44, 36)).map { heading(it) } },
                    maxLines = 2, roomPx = room,
                    // Read out as one name, not as two lines.
                    Modifier.semantics { heading(); contentDescription = film.title },
                    color = Color.White,
                )
                Spacer(Modifier.height(12.dp))
                Words(bigLine(film), type(30, 36, 550, tabular = true), color = Color.White, maxLines = 1)
                val others = if (film.available) emptyList() else otherDrives(volumes)
                if (film.available || others.isNotEmpty()) {
                    Spacer(Modifier.height(22.dp))
                    ButtonRow {
                        if (film.available) {
                            PlayButtons(graph, film, volumes) { spot.tapped() }
                        } else {
                            others.forEachIndexed { i, drive ->
                                ActionButton(
                                    r.useDrive(drive, volumes, first = i == 0),
                                    { graph.navigator.go(Destination.Library(drive.id)) }, icon = drive.kind.icon,
                                    look = if (i == 0) ButtonLook.PRIMARY else ButtonLook.ON_PICTURE,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.PlayButtons(
    graph: AppGraph,
    film: Video,
    volumes: List<Volume>,
    onPlay: () -> Unit,
) {
    val r = resources()
    if (film.inProgress) {
        ActionButton(
            r.getString(R.string.library_resume), { onPlay(); graph.play(film) }, Modifier.width(236.dp), icon = R.drawable.ic_play,
        )
        ActionButton(
            r.getString(R.string.library_start_over), { onPlay(); graph.play(film, 0) },
            icon = R.drawable.ic_start_over, look = ButtonLook.ON_PICTURE,
        )
    } else {
        ActionButton(
            r.getString(R.string.library_play), { onPlay(); graph.play(film) }, Modifier.width(208.dp), icon = R.drawable.ic_play,
        )
        val count = volumes.find { it.id == film.volumeId }?.videoCount ?: 0
        if (count > 0) {
            ActionButton(
                r.getQuantityString(R.plurals.library_all_videos, count, count),
                { graph.navigator.go(Destination.Library(film.volumeId)) },
                icon = R.drawable.ic_library, look = ButtonLook.ON_PICTURE,
            )
        }
    }
}

@Composable
private fun bigLine(film: Video): String {
    val r = resources()
    val sd = film.volumeKind == VolumeKind.SD
    return when {
        !film.available && film.inProgress ->
            r.getString(if (sd) R.string.library_out_carry_on_sd else R.string.library_out_carry_on_usb)
        !film.available -> r.getString(if (sd) R.string.library_out_watch_sd else R.string.library_out_watch_usb)
        film.inProgress || film.watched -> wording().detail(film)
        else -> {
            val new = r.getString(
                when (film.volumeKind) {
                    VolumeKind.USB -> R.string.library_new_usb
                    VolumeKind.SD -> R.string.library_new_sd
                    VolumeKind.TABLET -> R.string.library_new_tablet
                },
            )
            if (film.durationMs > 0) r.getString(R.string.library_two_facts, clock(film.durationMs), new)
            else new.replaceFirstChar { it.uppercase() }
        }
    }
}

/** The picture 56 away from the driver's side, growing out of the dark. */
@Composable
private fun AsidePicture(picture: Painter, available: Boolean, spot: FilmSpot) {
    val dark = Color(0xFF0B0B0C)
    val right = Showtime.rightHand
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (spot.away) 0f else 1f }.background(dark)) {
        Image(
            picture, contentDescription = null,
            Modifier.fillMaxSize().offset(x = ASIDE).drawWithContent {
                drawContent()
                val fade = listOf(dark, dark.copy(alpha = 0f))
                drawRect(
                    if (right) Brush.horizontalGradient(fade.reversed(), size.width * .7f, size.width)
                    else Brush.horizontalGradient(fade, 0f, size.width * .3f),
                )
            },
            contentScale = ContentScale.Crop,
            colorFilter = if (available) null else missingFilter(0.55f),
        )
    }
}

private val ASIDE = 56.dp

/** Dark at the driver's side, so the words can be read on any picture. [amount] of it, from 0 to 1. */
private fun DrawScope.drawShade(amount: Float, rightHand: Boolean, compact: Boolean) {
    if (amount == 0f) return
    fun dark(alpha: Float) = Color(0xFF08080A).copy(alpha = alpha)
    val width = size.width * if (compact) .84f else .76f
    val left = if (rightHand) size.width - width else 0f
    val brush = if (rightHand) {
        Brush.horizontalGradient(0f to dark(0f), .36f to dark(.72f), 1f to dark(.86f), startX = left, endX = left + width)
    } else {
        Brush.horizontalGradient(0f to dark(.86f), .64f to dark(.72f), 1f to dark(0f), startX = 0f, endX = width)
    }
    drawRect(brush, Offset(left, 0f), Size(width, size.height), alpha = amount)
}
