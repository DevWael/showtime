package app.showtime.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.model.AppSettings
import app.showtime.core.model.Video
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.SettingsPage
import app.showtime.core.ui.Icon
import app.showtime.core.ui.Motion
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.ShowtimeType
import app.showtime.core.ui.Words
import app.showtime.core.ui.pressToPick
import app.showtime.core.ui.type
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private enum class Place(val page: SettingsPage, @StringRes val title: Int, @DrawableRes val icon: Int) {
    CAR(SettingsPage.CAR, R.string.settings_car, R.drawable.ic_car),
    PICTURE(SettingsPage.PICTURE, R.string.settings_picture, R.drawable.ic_picture),
    SOUND(SettingsPage.SOUND, R.string.settings_sound, R.drawable.ic_sound),
    SUBTITLES(SettingsPage.SUBTITLES, R.string.settings_subtitles, R.drawable.ic_subtitles),
    STORAGE(SettingsPage.STORAGE, R.string.settings_storage, R.drawable.ic_storage),
}

/** The list of places stays; only the page beside it changes. */
@Composable
internal fun SettingsFrame(graph: AppGraph, page: SettingsPage) {
    val compact = Showtime.compact
    val settings by graph.settings.settings.collectAsState()
    fun set(f: (AppSettings) -> AppSettings) {
        graph.scope.launch { graph.settings.update(f) }
    }
    val lit = if (page == SettingsPage.SOUND_LANGUAGE) SettingsPage.SOUND else page
    Row(
        Modifier.fillMaxSize().then(
            if (compact) Modifier.padding(start = 12.dp, top = 8.dp, end = 16.dp) else Modifier.padding(start = 24.dp, top = 28.dp, end = 32.dp),
        ),
        Arrangement.spacedBy(if (compact) 16.dp else 32.dp),
    ) {
        Column(Modifier.width(if (compact) 236.dp else 284.dp).selectableGroup(), Arrangement.spacedBy(8.dp)) {
            Words(stringResource(R.string.menu_settings), ShowtimeType.settingsTitle, Modifier.semantics { heading() }, maxLines = 1)
            for (place in Place.entries) {
                val here = place.page == lit
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .pressToPick(here, { graph.navigator.go(Destination.Settings(place.page)) }, 28.dp, role = Role.Tab)
                        .background(if (here) Showtime.colors.s3 else Color.Transparent, RoundedCornerShape(28.dp))
                        .padding(horizontal = if (compact) 16.dp else 24.dp),
                    Arrangement.spacedBy(if (compact) 12.dp else 18.dp),
                    Alignment.CenterVertically,
                ) {
                    Icon(place.icon, 42.dp, color = if (here) Showtime.colors.red else Showtime.colors.ink)
                    Words(stringResource(place.title), ShowtimeType.row, maxLines = 1)
                }
            }
        }
        Crossfade(page, Modifier.weight(1f).fillMaxHeight(), Motion.page.spec(), label = "settings page") { shown ->
            when (shown) {
                SettingsPage.CAR -> CarPage(settings, ::set)
                SettingsPage.PICTURE -> PicturePage(graph, settings, ::set)
                SettingsPage.SOUND -> SoundPage(graph, settings, ::set)
                SettingsPage.SOUND_LANGUAGE -> LanguagePage(graph, settings, ::set)
                SettingsPage.SUBTITLES -> SubtitlesPage(graph, settings, ::set)
                SettingsPage.STORAGE -> StoragePage(graph)
            }
        }
    }
}

internal typealias Change = ((AppSettings) -> AppSettings) -> Unit

/** The first heading of a page stands level with "Settings". */
@Composable
internal fun PageTitle(text: String, style: TextStyle? = null) = Words(
    text,
    style ?: type(32, if (Showtime.compact) 64 else 84, 600),
    Modifier.semantics { heading() },
    maxLines = 1,
)

internal val rowGap @Composable get() = if (Showtime.compact) 8.dp else 12.dp

/** A film of the viewer's own for the examples: the one watched last, or else the newest. */
@Composable
internal fun exampleFilm(graph: AppGraph): Video? = produceState<Video?>(null, graph) {
    graph.videos.observe().map { films ->
        val ready = films.filter { it.available }
        ready.filter { it.lastPlayedAt != null }.maxByOrNull { it.lastPlayedAt ?: 0 } ?: ready.firstOrNull()
    }.collect { value = it }
}.value
