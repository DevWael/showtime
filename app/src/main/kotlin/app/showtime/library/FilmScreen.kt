package app.showtime.library

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.Video
import app.showtime.core.model.VolumeKind
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.ui.ActionButton
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.FilmPicture
import app.showtime.core.ui.Icon
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.PlayMark
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.SmallButton
import app.showtime.core.ui.Words
import app.showtime.core.ui.fadesWith
import app.showtime.core.ui.heading
import app.showtime.core.ui.press
import app.showtime.core.ui.rememberFilmSpot
import app.showtime.core.ui.rememberPoster
import app.showtime.core.ui.title
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun FilmScreen(graph: AppGraph, d: Destination.Film) {
    val found = rememberFilm(graph, d.id)
    LaunchedEffect(found) { if (found?.isEmpty() == true && graph.here == d) graph.navigator.back() }
    val film = found?.firstOrNull() ?: return

    val queue by graph.queue.entries.collectAsStateWithLifecycle()
    var addedId by rememberSaveable { mutableStateOf<Long?>(null) }
    val place = addedId?.let { id -> queue.indexOfFirst { it.entryId == id } }?.takeIf { it >= 0 }

    val compact = Showtime.compact
    val pad = if (compact) Modifier.padding(start = 16.dp, top = 16.dp, end = 24.dp, bottom = 16.dp) else {
        Modifier.padding(start = 24.dp, top = 28.dp, end = 32.dp, bottom = 28.dp)
    }
    Column(Modifier.fillMaxSize().then(pad)) {
        Header(graph, film, place)
        Spacer(Modifier.height(if (compact) 16.dp else 28.dp))
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val high = if (compact) maxHeight.coerceAtMost(315.dp) else maxHeight
            // 711 by 400 as drawn. A taller screen gives a larger picture, with room kept for the words.
            val wide = minOf(high * 16 / 9, maxWidth - if (compact) 308.dp else 385.dp)
            val picture = androidx.compose.ui.unit.DpSize(wide.value.toInt().dp, (wide.value * 9 / 16 + .5f).toInt().dp)
            Row(Modifier.fillMaxSize(), Arrangement.spacedBy(if (compact) 24.dp else 36.dp)) {
                Picture(graph, film, Modifier.size(picture.width, picture.height), picture.width)
                Facts(graph, film, Modifier.weight(1f).height(picture.height))
            }
        }
        Spacer(Modifier.height(if (compact) 16.dp else 28.dp))
        Buttons(graph, film, addedId = addedId.takeIf { place != null }, onAdded = { addedId = it })
    }
}

@Composable
private fun Header(graph: AppGraph, film: Video, place: Int?) {
    val compact = Showtime.compact
    val r = resources()
    val side = if (compact) 84.dp else 96.dp
    Row(Modifier.fillMaxWidth().height(side), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
        IconButton(R.drawable.ic_back, r.getString(R.string.back), graph.navigator::back, width = side, height = side)
        BoxWithConstraints(Modifier.weight(1f)) {
            val room = with(LocalDensity.current) { maxWidth.roundToPx() }
            Column(Modifier.fillMaxWidth()) {
                if (place == null) {
                    FittedTitle(film.title, room, compact)
                } else {
                    Words(film.title, heading(if (compact) 36 else 40), Modifier.semantics { heading() }, maxLines = 1, fitDownTo = 28.sp)
                    // Nothing may cover the picture, so the good news stands under the name.
                    Words(
                        placeWords(place), type(28, 34, 650), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, maxLines = 1,
                    )
                }
            }
        }
        if (film.available) {
            SmallButton(
                r.getString(R.string.library_delete), { graph.navigator.go(Destination.Delete(film.id)) },
                icon = R.drawable.ic_delete, look = ButtonLook.OUTLINED,
            )
        }
    }
}

@Composable
private fun FittedTitle(title: String, room: Int, compact: Boolean) {
    val one = remember(compact) { listOf(if (compact) 38 else 44, 36, 32).map { heading(it) } }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = LocalDensity.current
    val fits = remember(title, room, density) {
        measurer.measure(title, one.last(), maxLines = 1, softWrap = false, density = density).size.width <= room
    }
    if (fits) FittedWords(title, one, 1, room, Modifier.semantics { heading() })
    else FittedWords(title, remember { listOf(36, 32, 28).map { heading(it) } }, 2, room, Modifier.semantics { heading() })
}

@Composable
private fun placeWords(index: Int): String {
    val r = resources()
    val names = r.getStringArray(R.array.library_places)
    return when {
        index == 0 -> r.getString(R.string.library_plays_next)
        index <= names.size -> r.getString(R.string.library_plays_at, names[index - 1])
        else -> r.getString(R.string.library_plays_number, index + 1)
    }
}

@Composable
private fun Picture(graph: AppGraph, film: Video, modifier: Modifier, width: androidx.compose.ui.unit.Dp) {
    val spot = rememberFilmSpot(film.id)
    val tap = { spot.tapped(); graph.play(film) }
    Box(modifier.press(tap, 28.dp, wording().play(film), brighten = false)) {
        FilmPicture(
            rememberPoster(film, width), Modifier.fillMaxSize(), radius = 28.dp, spot = spot,
            progress = film.progress, available = film.available,
        ) {
            LeftToRight {
                Box(Modifier.fillMaxSize()) {
                    PlayMark(Modifier.align(Alignment.BottomStart).offset(12.dp, (-24).dp).fadesWith(spot), available = film.available, kind = film.volumeKind)
                }
            }
        }
    }
}

/** The marks for "not known", "not on the list" and "no words in it". None of them is a language. */
private val NO_LANGUAGE = setOf("", "und", "mis", "zxx")

/** One without a language is only spoken of when there is no other, as in [Video.subtitleLanguages]. Empty: no subtitles. */
internal fun Resources.subtitleWords(tags: List<String>): String {
    val locale = configuration.locales[0]
    val names = tags.map { it.trim() }.filter { Locale.forLanguageTag(it).language.lowercase() !in NO_LANGUAGE }.map { tag ->
        Locale.forLanguageTag(tag).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
    }.distinct()
    return if (names.isEmpty() && tags.isNotEmpty()) getString(R.string.library_subtitles_unknown) else names.joinToString(", ")
}

@Composable
private fun Facts(graph: AppGraph, film: Video, modifier: Modifier) {
    val r = resources()
    val volumes = rememberVolumes(graph)
    val volume = volumes.find { it.id == film.volumeId }
    val languages = remember(film.subtitleLanguages, r) { r.subtitleWords(film.subtitleLanguages) }
    val facts = buildList {
        val length = if (film.durationMs > 0) wording().lengthAndLeft(film) else r.getString(R.string.library_length_unknown)
        add(R.string.library_length to length)
        if (languages.isNotEmpty()) add(R.string.library_subtitles to languages)
        add(R.string.library_stored_on to if (volume != null) r.nameOf(volume, volumes) else r.getString(film.volumeKind.title))
        add(R.string.library_file to film.fileName)
    }
    Column(modifier, Arrangement.SpaceBetween) {
        for ((name, value) in facts) {
            Column(Modifier.fillMaxWidth()) {
                Words(r.getString(name), type(26, 32), color = Showtime.colors.dim, maxLines = 1)
                Words(value, type(if (Showtime.compact) 28 else 32, if (Showtime.compact) 35 else 40, 650, tabular = true), maxLines = 1, fitDownTo = 24.sp)
            }
        }
    }
}

@Composable
private fun Buttons(graph: AppGraph, film: Video, addedId: Long?, onAdded: (Long?) -> Unit) {
    val r = resources()
    val compact = Showtime.compact
    val scope = rememberCoroutineScope()
    val high = if (compact) 96.dp else 112.dp
    val added = addedId != null
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        if (film.available) {
            ActionButton(
                r.getString(if (film.inProgress) R.string.library_resume else R.string.library_play), { graph.play(film) },
                Modifier.weight(396f), icon = R.drawable.ic_play, height = high,
            )
            if (film.inProgress) {
                val over = r.getString(R.string.library_start_over)
                val start = { graph.play(film, 0) }
                if (compact && added) {
                    IconButton(R.drawable.ic_start_over, over, start, height = high, iconSize = 40.dp)
                } else {
                    ActionButton(
                        over, start, if (added || compact) Modifier else Modifier.weight(318f),
                        icon = R.drawable.ic_start_over, look = ButtonLook.SECONDARY, height = high,
                    )
                }
            }
        } else {
            Row(Modifier.weight(746f).height(high), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Icon(if (film.volumeKind == VolumeKind.SD) R.drawable.ic_sd_card else R.drawable.ic_usb_off, 48.dp, color = Showtime.colors.dim)
                Words(r.plugIn(film.volumeKind), type(30, 38, 650), maxLines = 2)
            }
        }
        if (!added) {
            ActionButton(
                r.getString(R.string.library_add),
                {
                    scope.launch {
                        val added = graph.queue.add(film.id)
                        // Deleted a moment ago. This page closes by itself then.
                        if (added.gone) return@launch
                        onAdded(added.entryId)
                        // Two other buttons come where the finger is.
                        graph.tapGuard.viewChanged()
                    }
                },
                if (compact && film.inProgress) Modifier else Modifier.weight(350f),
                icon = R.drawable.ic_add_to_up_next, look = ButtonLook.SECONDARY, height = high,
            )
        } else {
            ActionButton(
                r.getString(R.string.library_undo),
                {
                    scope.launch {
                        graph.queue.remove(addedId)
                        onAdded(null)
                        graph.tapGuard.viewChanged()
                    }
                },
                icon = R.drawable.ic_undo, look = ButtonLook.SECONDARY, height = high,
            )
            ActionButton(
                r.getString(R.string.library_see_up_next), { graph.navigator.go(Destination.Queue) },
                look = ButtonLook.LIGHT, height = high,
            )
        }
    }
}
