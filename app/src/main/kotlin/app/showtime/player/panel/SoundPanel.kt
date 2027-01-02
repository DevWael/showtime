package app.showtime.player.panel

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.showtime.R
import app.showtime.core.model.AppSettings
import app.showtime.core.model.Seats
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.ui.CarFromAbove
import app.showtime.core.ui.CarPaint
import app.showtime.core.ui.IconButton
import app.showtime.core.ui.LevelRow
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.ListGroup
import app.showtime.core.ui.PickRow
import app.showtime.core.ui.PickTile
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.StepperRow
import app.showtime.core.ui.SwitchRow
import app.showtime.core.ui.ValueRow
import app.showtime.core.ui.Words
import app.showtime.core.ui.type
import app.showtime.player.film.FilmState
import app.showtime.player.screen.ChapterWindow
import app.showtime.player.screen.Panel
import app.showtime.player.screen.PlayerUi
import app.showtime.player.subtitles.named
import kotlinx.coroutines.launch

/** One control of the panel and how high it is. */
internal class SoundRow(val height: Int, val show: @Composable (Modifier) -> Unit)

/**
 * Puts the rows on pages when they do not fit on one: with seats to choose, this panel has more than a panel can hold.
 * Nothing in the app scrolls, and smaller buttons would be hard to hit. [foot] is the height of the page buttons.
 */
internal fun pagesOf(heights: List<Int>, room: Int, gap: Int, foot: Int): List<IntRange> {
    fun high(r: IntRange) = r.sumOf { heights[it] } + gap * (r.last - r.first)
    if (heights.isEmpty() || high(heights.indices) <= room) return listOf(heights.indices)
    val pages = ArrayList<IntRange>()
    var first = 0
    for (i in heights.indices) {
        if (i > first && high(first..i) > room - foot - gap) {
            pages += first until i
            first = i
        }
    }
    pages += first..heights.lastIndex
    return pages
}

@Composable
fun ColumnScope.SoundPanel(ui: PlayerUi, film: FilmState) {
    val graph = LocalAppGraph.current
    val scope = rememberCoroutineScope()
    val compact = Showtime.compact
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    fun change(f: (AppSettings) -> AppSettings) = scope.launch { graph.settings.update(f) }

    val rows = buildList {
        if (graph.seatAudio.supported) {
            add(SoundRow(if (compact) 212 else 236) { m -> SeatTiles(settings.seats, m) { s -> change { it.copy(seats = s) } } })
        }
        if (graph.volume.supported) add(SoundRow(if (compact) 120 else 130) { VolumeRow(ui, it) })
        if (film.sounds.size > 1) {
            add(
                SoundRow(if (compact) 76 else 80) {
                    val now = named(film.sounds).find { t -> t.track == film.sound }
                    // As on the cards: whatever ends in an arrow reads from left to right on either side of the car.
                    LeftToRight {
                        ValueRow(
                            stringResource(R.string.player_audio_track), now?.let { t -> trackName(t) }.orEmpty(),
                            { ui.open(Panel.AUDIO_TRACK) }, it, height = if (compact) 76.dp else 80.dp,
                        )
                    }
                },
            )
        }
        val switch = if (compact) 76 else 88
        if (film.soundEffects && graph.voiceEffects.clearerVoicesSupported) {
            add(
                SoundRow(switch) { m ->
                    SwitchRow(stringResource(R.string.player_clearer_voices), settings.clearerVoices, { on -> change { it.copy(clearerVoices = on) } }, m)
                },
            )
        }
        if (film.soundEffects && graph.voiceEffects.softenLoudSupported) {
            add(
                SoundRow(switch) { m ->
                    SwitchRow(stringResource(R.string.player_soften_loud), settings.softenLoudScenes, { on -> change { it.copy(softenLoudScenes = on) } }, m)
                },
            )
        }
        add(SoundRow(if (compact) 84 else 92) { m -> SpeedRow(settings.speed, m) { v -> change { it.copy(speed = v) } } })
    }
    val gap = if (compact) 8 else 12
    val pages = pagesOf(rows.map { it.height }, panelRoom, gap, foot = 80)
    var turned by remember { mutableIntStateOf(0) }
    val page = turned.coerceIn(pages.indices)

    Column(verticalArrangement = Arrangement.spacedBy(gap.dp)) {
        for (i in pages[page]) androidx.compose.runtime.key(i) { rows[i].show(Modifier.height(rows[i].height.dp)) }
    }
    if (pages.size > 1) {
        Spacer(Modifier.weight(1f))
        TurnRow(
            stringResource(R.string.player_page_of, page + 1, pages.size),
            { turned = page - 1 }.takeIf { page > 0 },
            { turned = page + 1 }.takeIf { page < pages.lastIndex },
        )
    }
}

@Composable
private fun SeatTiles(seats: Seats, modifier: Modifier, onPick: (Seats) -> Unit) = Column(
    // The heading stands a little closer to the panel's own than other rows do.
    if (Showtime.compact) modifier else modifier.offset(y = (-6).dp).wrapContentHeight(Alignment.Top, unbounded = true),
) {
    val compact = Showtime.compact
    Section(stringResource(R.string.player_play_sound_for))
    Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        // On the small screen the words need its room.
        if (!compact) CarFromAbove(seats, Showtime.rightHand, CarPaint.onPanel(), width = 84.dp)
        LeftToRight {
            Column(Modifier.weight(1f).selectableGroup(), Arrangement.spacedBy(12.dp)) {
                for (pair in listOf(Seats.EVERYONE to Seats.DRIVER, Seats.FRONT to Seats.BACK)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (s in pair.toList()) {
                            PickTile(stringResource(s.words), s == seats, { onPick(s) }, Modifier.weight(1f).height(if (compact) 80.dp else 92.dp))
                        }
                    }
                }
            }
        }
    }
}

private val Seats.words
    get() = when (this) {
        Seats.EVERYONE -> R.string.player_everyone
        Seats.DRIVER -> R.string.player_driver
        Seats.FRONT -> R.string.player_front_seats
        Seats.BACK -> R.string.player_back_seats
    }

@Composable
private fun VolumeRow(ui: PlayerUi, modifier: Modifier) = Column(modifier) {
    val volume = LocalAppGraph.current.volume
    val compact = Showtime.compact
    val level by volume.level.collectAsStateWithLifecycle()
    val muted by volume.muted.collectAsStateWithLifecycle()
    val now = if (muted) 0 else level
    Section(stringResource(R.string.player_volume))
    Spacer(Modifier.height(if (compact) 6.dp else 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        val side = if (compact) 80.dp else 88.dp
        IconButton(
            if (now == 0) R.drawable.ic_sound_off else R.drawable.ic_sound,
            stringResource(if (now == 0) R.string.player_unmute else R.string.player_mute),
            ui::switchSound, width = side, height = side, radius = 28.dp, iconSize = 46.dp,
        )
        LevelRow(now, volume::set, stringResource(R.string.player_volume), Modifier.weight(1f).height(side))
    }
}

/** "1", "1.25". */
internal fun speedWords(speed: Float) = speed.toString().removeSuffix(".0")

@Composable
private fun SpeedRow(speed: Float, modifier: Modifier, onPick: (Float) -> Unit) {
    val at = AppSettings.SPEEDS.indices.minBy { kotlin.math.abs(AppSettings.SPEEDS[it] - speed) }
    fun to(i: Int): (() -> Unit)? = AppSettings.SPEEDS.getOrNull(i)?.let { { onPick(it) } }
    StepperRow(
        stringResource(R.string.player_speed),
        stringResource(R.string.player_speed_value, speedWords(AppSettings.SPEEDS[at])),
        to(at - 1), to(at + 1),
        stringResource(R.string.player_slower), stringResource(R.string.player_faster),
        modifier,
    )
}

/** A page inside Sound. */
@Composable
fun ColumnScope.AudioTrackPanel(ui: PlayerUi, film: FilmState) {
    val compact = Showtime.compact
    val tracks = remember(film.sounds) { named(film.sounds) }
    val row = if (compact) 84 else 100
    val words = 60
    fun fits(room: Int) = (room - 12 + 4) / (row + 4)
    val all = fits(panelRoom - words)
    val rows = if (tracks.size <= all) tracks.size else fits(panelRoom - words - 92)
    val picked = tracks.indexOfFirst { it.track == film.sound }
    var window by remember(tracks, rows) { mutableStateOf(ChapterWindow(0, rows, tracks.size).showing(picked)) }
    Spacer(Modifier.height(4.dp))
    ListGroup {
        for (i in window.first until window.last) {
            PickRow(trackName(tracks[i]), i == picked, { ui.control.pickSound(tracks[i].track) }, height = row.dp)
        }
    }
    Words(
        stringResource(R.string.player_tracks_inside), type(28, 36),
        Modifier.fillMaxWidth().padding(top = if (compact) 12.dp else 24.dp),
        color = Showtime.colors.dim, maxLines = 1,
    )
    if (rows < tracks.size) {
        Spacer(Modifier.weight(1f))
        TurnRow(
            stringResource(R.string.player_rows_of, window.first + 1, window.last, tracks.size),
            { window = window.earlier() }.takeIf { window.hasEarlier },
            { window = window.later() }.takeIf { window.hasLater },
        )
    }
}
