package app.showtime.player.panel

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.showtime.R
import app.showtime.core.nav.LocalAppGraph
import app.showtime.core.ui.LeftToRight
import app.showtime.core.ui.LocalReducedMotion
import app.showtime.core.ui.Motion
import app.showtime.core.ui.PanelFrame
import app.showtime.core.ui.Showtime
import app.showtime.core.ui.Words
import app.showtime.core.ui.heading
import app.showtime.core.ui.panelWidth
import app.showtime.core.ui.type
import app.showtime.core.ui.wording
import app.showtime.player.film.FilmState
import app.showtime.player.screen.ButtonSizes
import app.showtime.player.screen.Frames
import app.showtime.player.screen.Panel
import app.showtime.player.screen.PanelButton
import app.showtime.player.screen.PlayButtons
import app.showtime.player.screen.PlayerUi
import app.showtime.player.screen.SeekBar
import app.showtime.player.screen.SeekBarLook
import app.showtime.player.screen.TimeLeft
import app.showtime.player.screen.TimeNow
import app.showtime.player.screen.isSilent
import app.showtime.player.screen.panelsFor
import app.showtime.player.screen.rememberChapterIndex
import app.showtime.player.screen.tab
import app.showtime.player.screen.title

/** Where the small film goes: 656 by 275 beside a panel of 560. */
fun smallFilmBox(width: Float, panel: Dp, compact: Boolean, rightHand: Boolean): Rect {
    val side = if (compact) 16f else 32f
    val room = width - panel.value - 2 * side
    val left = if (rightHand) panel.value + side else side
    return Rect(left, if (compact) 16f else 24f, left + room, if (compact) 16f + 214f else 24f + 275f)
}

/** Under the small film: its name, the seek bar, the play buttons and a tab for each panel. [name] is how much of the name is there. */
@Composable
fun BesidePanel(ui: PlayerUi, film: FilmState, position: State<Long>, panel: Panel, play: FocusRequester, name: () -> Float, modifier: Modifier = Modifier) {
    val compact = Showtime.compact
    Column(
        modifier.fillMaxSize().padding(
            start = if (compact) 16.dp else 32.dp,
            end = panelWidth + if (compact) 16.dp else 32.dp,
            top = if (compact) 16.dp else 24.dp,
            bottom = if (compact) 16.dp else 24.dp,
        ),
        Arrangement.SpaceBetween,
    ) {
        // The film lies here, drawn by the screen itself. A tap on it has to fall through.
        Spacer(Modifier.height(if (compact) 214.dp else 275.dp))
        Row(Modifier.fillMaxWidth().height(42.dp).graphicsLayer { alpha = name() }, verticalAlignment = Alignment.CenterVertically) {
            Words(
                film.video?.title.orEmpty(), heading(if (compact) 30 else 34, 42, 750),
                Modifier.weight(1f).semantics { heading() }, maxLines = 1, fitDownTo = 26.sp,
            )
            ChapterNumber(ui, film, position)
        }
        Column {
            LeftToRight {
                Row(Modifier.height(76.dp), Arrangement.spacedBy(if (compact) 18.dp else 24.dp), Alignment.CenterVertically) {
                    TimeNow(ui, position, heading(if (compact) 26 else 28, 35, 700, tabular = true))
                    if (film.durationMs > 0) {
                        if (film.seekBar) {
                            SeekBar(ui, position, film.chapters, film.durationMs, SeekBarLook.BESIDE_PANEL, Modifier.weight(1f))
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                    TimeLeft(ui, film, position, type(if (compact) 26 else 28, 35, 500, tabular = true))
                }
            }
            Spacer(Modifier.height(if (compact) 4.dp else 8.dp))
            PlayButtons(
                ui, film, play,
                if (compact) {
                    ButtonSizes(196.dp, 88.dp, 104.dp, 80.dp, 12.dp, 30.dp, 28.dp, 60.dp, 58.dp, 68.dp)
                } else {
                    ButtonSizes(276.dp, 104.dp, 136.dp, 96.dp, 12.dp, 35.dp, 30.dp, 64.dp, 60.dp, 72.dp)
                },
            )
        }
        LeftToRight {
            val panels = panelsFor(!film.chapters.isEmpty)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(if (compact) 6.dp else 12.75.dp)) {
                val silent = isSilent()
                for (p in panels) Tab(p, panel, ui, silent, compact)
            }
        }
    }
}

@Composable
private fun RowScope.Tab(p: Panel, open: Panel, ui: PlayerUi, silent: Boolean, compact: Boolean) = PanelButton(
    p,
    { ui.open(p) },
    silent,
    // On the small screen each is as wide as its word needs.
    Modifier.weight(if (compact) p.share else 1f).height(if (compact) 80.dp else 96.dp),
    open = p == open.tab,
    textSize = if (compact) 24 else 25,
)

private val Panel.share
    get() = when (this) {
        Panel.CHAPTERS, Panel.SUBTITLES -> 1.14f
        Panel.PICTURE -> 0.92f
        Panel.SOUND, Panel.AUDIO_TRACK -> 0.82f
        Panel.UP_NEXT -> 0.98f
    }

@Composable
private fun ChapterNumber(ui: PlayerUi, film: FilmState, position: State<Long>) {
    val index by rememberChapterIndex(ui, film, position)
    val video = film.video ?: return
    Words(
        if (index < 0) wording().onVolume(video.volumeKind) else stringResource(R.string.player_chapter, index + 1),
        type(if (Showtime.compact) 26 else 28, 35, 550),
        Modifier.padding(start = 16.dp),
        color = Showtime.colors.dim,
        maxLines = 1,
    )
}

/** The panel itself. Another tab only changes what is inside: the heading at once, the rest fades in from 60%. */
@Composable
fun PanelBeside(
    ui: PlayerUi,
    film: FilmState,
    position: State<Long>,
    panel: Panel,
    chapterPictures: Frames,
    fitMatters: Boolean,
    modifier: Modifier = Modifier,
) {
    val seen = remember { Animatable(1f) }
    val reduced = LocalReducedMotion.current
    LaunchedEffect(panel) {
        if (ui.before == null || reduced) return@LaunchedEffect
        seen.snapTo(Motion.TAB_FROM)
        seen.animateTo(1f, Motion.tab.spec())
    }
    PanelFrame(
        stringResource(panel.title),
        ui::close,
        modifier,
        onBack = { ui.open(Panel.SOUND) }.takeIf { panel == Panel.AUDIO_TRACK },
    ) {
        Column(Modifier.fillMaxSize().graphicsLayer { alpha = seen.value }) {
            when (panel) {
                Panel.CHAPTERS -> ChaptersPanel(ui, film, position, chapterPictures)
                Panel.PICTURE -> PicturePanel(film, fitMatters)
                Panel.SUBTITLES -> SubtitlesPanel(ui, film)
                Panel.SOUND -> SoundPanel(ui, film)
                Panel.AUDIO_TRACK -> AudioTrackPanel(ui, film)
                Panel.UP_NEXT -> LocalAppGraph.current.modules.queue.UpNextPanel(Modifier.fillMaxSize())
            }
        }
    }
}
