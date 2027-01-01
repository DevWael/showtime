package app.showtime.player.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.AppSettings
import app.showtime.core.model.SubtitleSize
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.ui.ListGroup
import app.showtime.core.ui.PickRow
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.StepperRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.type
import app.showtime.player.film.FilmState
import app.showtime.player.screen.ChapterWindow
import app.showtime.player.screen.PlayerUi
import app.showtime.player.subtitles.NamedTrack
import app.showtime.player.subtitles.named
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.launch

@Composable
fun trackName(t: NamedTrack) = t.name ?: stringResource(R.string.player_track, t.number)

/** "0.5", "1", "1.5". */
internal fun seconds(ms: Long): String {
    val tenths = abs(ms) / 100
    return if (tenths % 10 == 0L) "${tenths / 10}" else String.format(Locale.ROOT, "%d.%d", tenths / 10, tenths % 10)
}

@Composable
fun timingWords(offsetMs: Long): String = when {
    offsetMs > 0 -> stringResource(R.string.player_s_later, seconds(offsetMs))
    offsetMs < 0 -> stringResource(R.string.player_s_sooner, seconds(offsetMs))
    else -> stringResource(R.string.player_on_time)
}

@Composable
fun ColumnScope.SubtitlesPanel(ui: PlayerUi, film: FilmState) {
    val compact = Showtime.compact
    if (film.subtitles.isEmpty()) {
        Words(stringResource(R.string.player_no_subtitles), type(30, 40), Modifier.padding(top = 8.dp), color = Showtime.colors.dim)
        return
    }
    // Size and timing do nothing while there is no text, so they are only there with it.
    val on = film.subtitle != null
    val stepper = if (compact) 80 else 92
    val under = if (on) 2 * stepper + (if (compact) 20 else 24) else 0
    val row = if (compact) 76 else 84
    val tracks = remember(film.subtitles) { named(film.subtitles) }
    val total = tracks.size + 1
    fun fits(room: Int) = (room - 12 + 4) / (row + 4)
    val all = fits(panelRoom - under)
    val rows = if (total <= all) total else fits(panelRoom - under - 92).coerceAtLeast(2)
    val picked = tracks.indexOfFirst { it.track == film.subtitle } + 1
    var window by remember(total, rows) { mutableStateOf(ChapterWindow(0, rows, total).showing(picked)) }

    ListGroup {
        for (i in window.first until window.last) {
            if (i == 0) {
                PickRow(stringResource(R.string.player_off), !on, { ui.control.pickSubtitle(null) }, height = row.dp)
            } else {
                val t = tracks[i - 1]
                PickRow(trackName(t), i == picked && on, { ui.control.pickSubtitle(t.track) }, height = row.dp)
            }
        }
    }
    if (rows < total) {
        Spacer(Modifier.height(12.dp))
        TurnRow(
            stringResource(R.string.player_rows_of, window.first + 1, window.last, total),
            { window = window.earlier() }.takeIf { window.hasEarlier },
            { window = window.later() }.takeIf { window.hasLater },
        )
    }
    if (!on) return
    Spacer(Modifier.weight(1f))
    Column(verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp)) {
        TextSize(Modifier.height(stepper.dp))
        Timing(ui, film.subtitleOffsetMs, Modifier.height(stepper.dp))
    }
}

@Composable
private fun TextSize(modifier: Modifier) {
    val graph = LocalAppGraph.current
    val scope = rememberCoroutineScope()
    val size = graph.settings.settings.collectAsStateWithLifecycle().value.subtitleSize
    fun to(step: Int): (() -> Unit)? {
        val next = SubtitleSize.entries.getOrNull(size.ordinal + step) ?: return null
        return { scope.launch { graph.settings.update { it.copy(subtitleSize = next) } } }
    }
    StepperRow(
        stringResource(R.string.player_text_size),
        stringResource(
            when (size) {
                SubtitleSize.SMALL -> R.string.player_size_small
                SubtitleSize.MEDIUM -> R.string.player_size_medium
                SubtitleSize.LARGE -> R.string.player_size_large
                SubtitleSize.VERY_LARGE -> R.string.player_size_very_large
            },
        ),
        to(-1), to(1),
        stringResource(R.string.player_smaller), stringResource(R.string.player_larger),
        modifier,
        valueWidth = if (Showtime.compact) 126.dp else 150.dp,
    )
}

@Composable
private fun Timing(ui: PlayerUi, offsetMs: Long, modifier: Modifier) {
    fun to(ms: Long): (() -> Unit)? = if (abs(ms) > AppSettings.SUBTITLE_LIMIT_MS) null else ({ ui.control.moveSubtitles(ms) })
    StepperRow(
        stringResource(R.string.player_timing),
        timingWords(offsetMs),
        to(offsetMs - AppSettings.SUBTITLE_STEP_MS),
        to(offsetMs + AppSettings.SUBTITLE_STEP_MS),
        stringResource(R.string.player_sooner_label), stringResource(R.string.player_later_label),
        modifier,
        lessWord = stringResource(R.string.player_sooner), moreWord = stringResource(R.string.player_later_lines),
        valueWidth = if (Showtime.compact) 126.dp else 156.dp,
    )
}
