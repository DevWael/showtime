package app.showtime.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.showtime.R
import app.showtime.core.model.AppSettings
import app.showtime.core.model.Page
import app.showtime.core.model.Seats
import app.showtime.core.nav.AppGraph
import app.showtime.core.nav.Destination
import app.showtime.core.nav.SettingsPage
import app.showtime.core.ui.ButtonLook
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LevelRow
import app.showtime.core.ui.ListGroup
import app.showtime.core.ui.PageRow
import app.showtime.core.ui.PickRow
import app.showtime.core.ui.PickTile
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.SwitchRow
import app.showtime.core.ui.ValueRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.type
import java.util.Locale
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** What the unit cannot do is left out, and the rest moves up. */
@Composable
internal fun SoundPage(graph: AppGraph, settings: AppSettings, set: Change) = Column {
    val compact = Showtime.compact
    if (graph.volume.supported) {
        PageTitle(stringResource(R.string.settings_volume), if (compact) type(32, 56, 600) else null)
        Spacer(Modifier.height(if (compact) 0.dp else 8.dp))
        val level by graph.volume.level.collectAsState()
        val muted by graph.volume.muted.collectAsState()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                if (muted) R.drawable.ic_sound_off else R.drawable.ic_sound,
                stringResource(if (muted) R.string.settings_unmute else R.string.settings_mute),
                { graph.volume.setMuted(!muted) },
                width = 88.dp,
                height = 88.dp,
                radius = 28.dp,
                iconSize = 46.dp,
                look = if (muted) ButtonLook.LIGHT else ButtonLook.SECONDARY,
            )
            LevelRow(if (muted) 0 else level, graph.volume::set, stringResource(R.string.settings_volume), Modifier.weight(1f))
        }
    }
    if (graph.seatAudio.supported) {
        if (graph.volume.supported) {
            Words(
                stringResource(R.string.settings_seats), type(32, 40, 600), Modifier.padding(top = if (compact) 4.dp else 24.dp).semantics { heading() },
                maxLines = 1,
            )
            Spacer(Modifier.height(rowGap))
        } else {
            PageTitle(stringResource(R.string.settings_seats))
            Spacer(Modifier.height(8.dp))
        }
        LeftToRight {
            Row(Modifier.selectableGroup(), Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
                for ((seats, text) in listOf(
                    Seats.EVERYONE to R.string.settings_everyone, Seats.DRIVER to R.string.settings_driver,
                    Seats.FRONT to R.string.settings_front, Seats.BACK to R.string.settings_back,
                )) {
                    val picked = settings.seats == seats
                    // The picked one needs room for its tick. On the small canvas each gets what its word needs.
                    val share = when {
                        !compact -> if (picked) 204f else 180f
                        seats == Seats.DRIVER -> 108f
                        seats == Seats.EVERYONE -> 152f
                        else -> 172f
                    }
                    PickTile(stringResource(text), picked, {
                        set { it.copy(seats = seats) }
                        graph.seatAudio.playFor(seats)
                    }, Modifier.weight(share))
                }
            }
        }
    }
    if (!graph.volume.supported && !graph.seatAudio.supported) PageTitle(stringResource(R.string.settings_sound))
    Spacer(Modifier.height(if (compact) 8.dp else 14.dp))
    if (graph.voiceEffects.clearerVoicesSupported) {
        SwitchRow(stringResource(R.string.settings_clearer), settings.clearerVoices, { on -> set { it.copy(clearerVoices = on) } })
        Spacer(Modifier.height(rowGap))
    }
    if (graph.voiceEffects.softenLoudSupported) {
        SwitchRow(stringResource(R.string.settings_soften), settings.softenLoudScenes, { on -> set { it.copy(softenLoudScenes = on) } })
        Spacer(Modifier.height(rowGap))
    }
    ValueRow(
        stringResource(R.string.settings_language),
        settings.audioLanguage?.let(Languages::nameOf) ?: stringResource(R.string.settings_language_own_short),
        { graph.navigator.go(Destination.Settings(SettingsPage.SOUND_LANGUAGE)) },
    )
}

internal object Languages {
    private val drawn = listOf("en", "it", "es", "fr", "de")

    /** Null is the film's own. With the unit's language and the one chosen, when they are not among the usual ones. */
    fun offered(chosen: String?, unit: String): List<String?> =
        listOf(null) + (listOfNotNull(chosen, unit.takeIf { it.length in 2..3 && it != "und" }).filter { it !in drawn } + drawn).distinct()

    /** Each language in its own words: "English", "Italiano". */
    fun nameOf(tag: String): String {
        val locale = Locale.forLanguageTag(tag)
        return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }.ifEmpty { tag }
    }
}

@Composable
internal fun LanguagePage(graph: AppGraph, settings: AppSettings, set: Change) = Column {
    val compact = Showtime.compact
    Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            R.drawable.ic_back,
            stringResource(R.string.settings_back_to_sound),
            { graph.navigator.go(Destination.Settings(SettingsPage.SOUND)) },
            width = 84.dp,
            height = 84.dp,
        )
        Words(stringResource(R.string.settings_language), type(32, 40, 600), Modifier.semantics { heading() }, maxLines = 1)
    }
    Spacer(Modifier.height(rowGap))
    // The list as it was when the page opened, so that nothing moves when one is picked.
    val all = rememberSaveable { ArrayList(Languages.offered(settings.audioLanguage, Locale.getDefault().language).map { it.orEmpty() }) }
    val fits = if (compact) 5 else 6
    val size = if (all.size <= fits) fits else fits - 1
    // It opens where the chosen one is. After that only the arrows turn the page.
    var index by rememberSaveable { mutableIntStateOf(all.indexOf(settings.audioLanguage.orEmpty()).coerceAtLeast(0) / size) }
    val page = Page(index, size, all.size)
    ListGroup {
        for (tag in page.of(all)) {
            PickRow(
                if (tag.isEmpty()) stringResource(R.string.settings_language_own) else Languages.nameOf(tag),
                settings.audioLanguage.orEmpty() == tag,
                { set { it.copy(audioLanguage = tag.ifEmpty { null }) } },
                height = if (compact) 80.dp else 88.dp,
            )
        }
    }
    if (page.count > 1) {
        Spacer(Modifier.height(rowGap))
        PageRow(page, { index = it.index })
    }
}
